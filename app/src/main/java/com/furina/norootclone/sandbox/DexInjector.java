package com.furina.norootclone.sandbox;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import dalvik.system.BaseDexClassLoader;
import dalvik.system.DexClassLoader;

import com.furina.norootclone.manager.LogCollector;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** 将目标 APK 的 Dex 与资源合并进宿主 ClassLoader / AssetManager，无需安装目标 APK。 */
public final class DexInjector {
    private static final String TAG = "DexInjector";

    private DexInjector() {}

    public static ClassLoader inject(Context host, String[] apkPaths, String nativeDir) {
        return inject(host, apkPaths, new File(nativeDir, "dex_opt").getAbsolutePath(), nativeDir);
    }

    public static ClassLoader inject(Context host, String targetPackage, String[] apkPaths,
                                     String optDirPath, String nativeDir) {
        // 优先使用系统为目标已安装 APK 装配的 Resources（含 overlay/配置/动态资源），
        // 避免手工 new AssetManager().addAssetPath() 丢失复杂资源条目
        try {
            android.content.res.Resources real = host.getPackageManager()
                    .getResourcesForApplication(targetPackage);
            if (real != null) {
                SandboxCore.setTargetResources(real);
                LogCollector.i(TAG, "已使用系统装配Resources: " + targetPackage);
            }
        } catch (Throwable t) {
            LogCollector.w(TAG, "无法获取系统Resources，回退手工装配: " + t.getMessage());
        }
        return inject(host, apkPaths, optDirPath, nativeDir);
    }

    public static ClassLoader inject(Context host, String[] apkPaths,
                                     String optDirPath, String nativeDir) {
        if (apkPaths == null || apkPaths.length == 0) {
            throw new IllegalArgumentException("没有可注入的 APK");
        }
        File optDir = new File(optDirPath);
        if (!optDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            optDir.mkdirs();
        }

        StringBuilder classPath = new StringBuilder();
        for (int i = 0; i < apkPaths.length; i++) {
            if (i > 0) classPath.append(File.pathSeparator);
            classPath.append(apkPaths[i]);
        }

        ClassLoader hostCl = host.getClassLoader();
        DexClassLoader targetCl = new DexClassLoader(
                classPath.toString(), optDirPath, nativeDir, hostCl);

        // 使用独立 DexClassLoader 加载目标 APK：不向宿主 PathClassLoader 前插目标 dex，
        // 避免目标 APK 中的同名类覆盖宿主引擎类，也避免多实例反复启动导致类残留与串数据。
        LogCollector.i(TAG, "已创建独立目标 ClassLoader: " + apkPaths.length + " 个 APK");

        // 挂载目标资源路径
        if (SandboxCore.getTargetResources() == null) try {
            AssetManager assets = AssetManager.class.newInstance();
            Method addAssetPath = AssetManager.class.getDeclaredMethod(
                    "addAssetPath", String.class);
            addAssetPath.setAccessible(true);
            // 手工创建的 AssetManager 不含系统框架资源，必须先挂载 framework-res.apk，
            // 否则目标 APK 中引用系统属性/样式的 Drawable 会 Resources$NotFoundException
            addAssetPath.invoke(assets, "/system/framework/framework-res.apk");
            for (String path : apkPaths) {
                Object cookie = addAssetPath.invoke(assets, path);
                LogCollector.i(TAG, "addAssetPath=" + path + " cookie=" + cookie);
            }
            Configuration config = host.getResources().getConfiguration();
            Resources targetResources = new Resources(
                    assets, host.getResources().getDisplayMetrics(), config);
            SandboxCore.setTargetResources(targetResources);
            LogCollector.i(TAG, "已加载目标 APK 资源: " + apkPaths.length + " 个");
        } catch (Throwable t) {
            LogCollector.e(TAG, "加载目标资源失败", t);
        }

        SandboxCore.setTargetClassLoader(targetCl);
        return targetCl;
    }

    public static PackageInfo parsePackageInfo(Context host, String baseApk) {
        PackageManager pm = host.getPackageManager();
        try {
            return pm.getPackageArchiveInfo(baseApk,
                    PackageManager.GET_ACTIVITIES
                            | PackageManager.GET_SERVICES
                            | PackageManager.GET_RECEIVERS
                            | PackageManager.GET_PROVIDERS
                            | PackageManager.GET_META_DATA);
        } catch (Throwable t) {
            LogCollector.w(TAG, "解析目标 APK 失败: " + t.getMessage());
            return null;
        }
    }

    public static ApplicationInfo parseApplicationInfo(PackageInfo pi, String baseApk) {
        if (pi == null || pi.applicationInfo == null) return null;
        ApplicationInfo ai = pi.applicationInfo;
        ai.sourceDir = baseApk;
        ai.publicSourceDir = baseApk;
        File apkFile = new File(baseApk);
        // clones/<id>/apk/base.apk -> clones/<id>/lib/<abi>
        File libDir = new File(apkFile.getParentFile().getParentFile(), "lib");
        if (libDir.isDirectory()) {
            File[] abis = libDir.listFiles(File::isDirectory);
            if (abis != null && abis.length > 0) libDir = abis[0];
        }
        ai.nativeLibraryDir = libDir.getAbsolutePath();
        return ai;
    }
}
