package com.furina.norootclone.sandbox;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.res.Resources;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.CloneInstance;

import java.io.File;

/** 免 root / 免 ADB 分身启动总控：在宿主进程内完成沙箱初始化，再启动占坑 Activity。 */
public final class SandboxCore {
    public static final String EXTRA_INSTANCE_ID = "nrc.instance_id";
    public static final String EXTRA_TARGET_CLASS = "nrc.target_class";

    private static final String TAG = "SandboxCore";
    private static CloneInstance currentInstance;
    private static Context hostContext;
    private static ClassLoader targetClassLoader;
    private static Resources targetResources;
    private static PackageInfo targetPackageInfo;
    private static Application virtualApplication;

    private SandboxCore() {}

    public static void launch(Activity host, CloneInstance instance) {
        LogCollector.i(TAG, "启动分身: " + instance.label + " (" + instance.id + ")");
        // APK 解析、Dex 注入与 dexopt 较重，放到后台线程避免点击后主线程触发输入 ANR
        new Thread(() -> {
            try {
                launchOnWorker(host, instance);
            } catch (Throwable t) {
                LogCollector.e(TAG, "启动分身异常", t);
            }
        }, "nrc-launch").start();
    }

    private static void launchOnWorker(Activity host, CloneInstance instance) {
        currentInstance = instance;
        hostContext = host.getApplicationContext();
        virtualApplication = null;

        File hostFiles = host.getFilesDir();
        File dexOptDir = new File(hostFiles, "clones/" + instance.id + "/dex_opt");
        if (!dexOptDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dexOptDir.mkdirs();
        }

        // 1. 隐藏 API 豁免（Android 8 不需要；Android 9/10 纯 Java 反射即可）
        HiddenApi.unseal();

        // 2. 解析目标 APK 包信息
        for (String apk : instance.apkPaths) {
            // 兼容旧版本已创建的可写 APK 副本
            //noinspection ResultOfMethodCallIgnored
            new File(apk).setReadOnly();
        }
        targetPackageInfo = DexInjector.parsePackageInfo(host, instance.apkPaths[0]);

        // 3. 注入目标 APK 的 Dex 与资源
        targetClassLoader = DexInjector.inject(host, instance.apkPaths, dexOptDir.getAbsolutePath());

        // 4. 安装占坑 Instrumentation
        SandboxInstrumentation.install(host);

        // 5. 通过 Manifest 中声明的 StubActivity 拉起真实入口
        Intent stub = new Intent(host, StubActivity.class);
        stub.putExtra(EXTRA_INSTANCE_ID, instance.id);
        stub.putExtra(EXTRA_TARGET_CLASS, instance.launchActivity);
        stub.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        host.runOnUiThread(() -> {
            SandboxInstrumentation.setPendingTargetClass(instance.launchActivity);
            host.startActivity(stub);
        });
        LogCollector.i(TAG, "已发出占坑启动请求: " + instance.targetPackage
                + "/" + instance.launchActivity);
    }

    public static SandboxContext createSandboxContext(Context base) {
        CloneInstance instance = currentInstance;
        if (instance == null) return null;
        ApplicationInfo appInfo = DexInjector.parseApplicationInfo(targetPackageInfo, getBaseApk());
        return new SandboxContext(
                base,
                instance.targetPackage,
                appInfo,
                targetResources,
                targetClassLoader,
                instance.getVirtualDataDir(base.getFilesDir()),
                instance.getVirtualExternalDir(base.getExternalFilesDir(null)));
    }

    /** 创建目标 APK 自带的 Application（若声明了自定义 Application），失败则沿用宿主 Application。 */
    public static void attachVirtualApplication(SandboxContext context) {
        if (virtualApplication != null || context == null) return;
        ApplicationInfo appInfo = context.getApplicationInfo();
        String className = appInfo == null ? null : appInfo.className;
        try {
            String targetName = (className != null && !className.isEmpty())
                    ? className : "android.app.Application";
            ClassLoader cl = targetClassLoader != null
                    ? targetClassLoader : context.getClassLoader();
            Application app = new Instrumentation().newApplication(cl, targetName, context);
            new Instrumentation().callApplicationOnCreate(app);
            virtualApplication = app;
            LogCollector.i(TAG, "目标 Application 已创建: " + targetName);
        } catch (Throwable t) {
            LogCollector.w(TAG, "沿用宿主 Application: " + t.getMessage());
        }
    }

    public static CloneInstance getCurrentInstance() {
        return currentInstance;
    }

    public static Context getHostContext() {
        return hostContext;
    }

    public static ClassLoader getTargetClassLoader() {
        return targetClassLoader;
    }

    public static Application getVirtualApplication() {
        return virtualApplication;
    }

    public static void setTargetResources(Resources res) {
        targetResources = res;
    }

    public static void setTargetClassLoader(ClassLoader cl) {
        targetClassLoader = cl;
    }

    public static String getBaseApk() {
        return currentInstance != null && currentInstance.apkPaths != null
                && currentInstance.apkPaths.length > 0 ? currentInstance.apkPaths[0] : null;
    }

    public static String[] getSplitApks() {
        if (currentInstance == null || currentInstance.apkPaths == null
                || currentInstance.apkPaths.length <= 1) return null;
        String[] splits = new String[currentInstance.apkPaths.length - 1];
        System.arraycopy(currentInstance.apkPaths, 1, splits, 0, splits.length);
        return splits;
    }
}
