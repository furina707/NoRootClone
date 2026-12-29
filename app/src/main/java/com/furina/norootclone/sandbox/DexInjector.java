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
        if (apkPaths == null || apkPaths.length == 0) {
            throw new IllegalArgumentException("没有可注入的 APK");
        }
        File optDir = new File(nativeDir, "dex_opt");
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
                classPath.toString(), optDir.getAbsolutePath(), nativeDir, hostCl);

        try {
            Field pathListField = BaseDexClassLoader.class.getDeclaredField("pathList");
            pathListField.setAccessible(true);
            Object hostPathList = pathListField.get(hostCl);
            Object targetPathList = pathListField.get(targetCl);
            if (hostPathList != null && targetPathList != null) {
                Field dexElements = hostPathList.getClass().getDeclaredField("dexElements");
                dexElements.setAccessible(true);
                Object[] hostArr = (Object[]) dexElements.get(hostPathList);
                Object[] targetArr = (Object[]) dexElements.get(targetPathList);
                Object[] merged = (Object[]) Array.newInstance(
                        hostArr.getClass().getComponentType(),
                        hostArr.length + targetArr.length);
                System.arraycopy(targetArr, 0, merged, 0, targetArr.length);
                System.arraycopy(hostArr, 0, merged, targetArr.length, hostArr.length);
                dexElements.set(hostPathList, merged);
                LogCollector.i(TAG, "已合并 Dex Elements: " + targetArr.length
                        + " 个目标 + " + hostArr.length + " 个宿主");
            }
        } catch (Throwable t) {
            LogCollector.e(TAG, "合并 Dex 失败，尝试使用独立 ClassLoader", t);
        }

        // 挂载目标资源路径
        try {
            AssetManager assets = AssetManager.class.newInstance();
            Method addAssetPath = AssetManager.class.getDeclaredMethod(
                    "addAssetPath", String.class);
            addAssetPath.setAccessible(true);
            for (String path : apkPaths) {
                addAssetPath.invoke(assets, path);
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
        return ai;
    }
}
