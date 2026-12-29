package com.furina.norootclone.sandbox;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.res.Resources;

import com.furina.norootclone.manager.CloneManager;
import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.CloneInstance;

import java.io.File;

/** 免 root 分身启动总控：在宿主进程内完成所有沙箱初始化，再启动占坑 Activity。 */
public final class SandboxCore {
    public static final String EXTRA_INSTANCE_ID = "nrc.instance_id";
    public static final String EXTRA_TARGET_CLASS = "nrc.target_class";

    private static final String TAG = "SandboxCore";
    private static CloneInstance currentInstance;
    private static ClassLoader targetClassLoader;
    private static Resources targetResources;
    private static PackageInfo targetPackageInfo;
    private static Application virtualApplication;

    private SandboxCore() {}

    public static void launch(Activity host, CloneInstance instance) {
        LogCollector.i(TAG, "启动分身: " + instance.label + " (" + instance.id + ")");
        currentInstance = instance;
        virtualApplication = null;

        File hostFiles = host.getFilesDir();
        File virtualData = instance.getVirtualDataDir(hostFiles);
        File virtualExternal = instance.getVirtualExternalDir(host.getExternalFilesDir(null));
        File nativeDir = new File(hostFiles, "clones/" + instance.id + "/lib");
        if (!nativeDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            nativeDir.mkdirs();
        }

        // 1. 进程内 libc 路径重定向 + 隐藏 API 豁免
        VfsRedirect.install(instance.targetPackage,
                virtualData.getAbsolutePath(),
                virtualExternal.getAbsolutePath());
        HiddenApi.unseal();

        // 2. 指纹覆写与 Binder 服务代理
        if (instance.profile != null) {
            BuildPropOverride.apply(instance.profile);
        }
        targetPackageInfo = DexInjector.parsePackageInfo(host, instance.apkPaths[0]);
        ApplicationInfo targetAppInfo = DexInjector.parseApplicationInfo(
                targetPackageInfo, instance.apkPaths[0]);
        ServiceManagerProxy.install(instance.targetPackage,
                instance.profile, targetPackageInfo, virtualData.getAbsolutePath());

        // 3. 加载目标 APK 的 Dex 与资源
        targetClassLoader = DexInjector.inject(host, instance.apkPaths, nativeDir.getAbsolutePath());

        // 4. 安装占坑 Instrumentation
        SandboxInstrumentation.install(host);

        // 5. 通过 Manifest 中声明的 StubActivity 拉起真实入口
        Intent stub = new Intent(host, StubActivity.class);
        stub.putExtra(EXTRA_INSTANCE_ID, instance.id);
        stub.putExtra(EXTRA_TARGET_CLASS, instance.launchActivity);
        stub.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        host.startActivity(stub);
        LogCollector.i(TAG, "已发出占坑启动请求: " + instance.targetPackage
                + "/" + instance.launchActivity);
    }

    public static SandboxContext createSandboxContext(Context base) {
        CloneInstance instance = currentInstance;
        if (instance == null) return null;
        ApplicationInfo appInfo = targetPackageInfo == null ? null
                : DexInjector.parseApplicationInfo(targetPackageInfo, getBaseApk());
        return new SandboxContext(
                base,
                instance.targetPackage,
                appInfo,
                targetResources,
                targetClassLoader,
                instance.getVirtualDataDir(base.getFilesDir()),
                instance.getVirtualExternalDir(base.getExternalFilesDir(null)));
    }

    /** 创建并启动目标 APK 自带的 Application（若声明了自定义 Application）。 */
    public static void attachVirtualApplication(SandboxContext context) {
        if (virtualApplication != null || context == null) return;
        CloneInstance instance = currentInstance;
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
            LogCollector.w(TAG, "创建目标 Application 失败，沿用宿主 Application: " + t.getMessage());
        }
    }

    public static CloneInstance getCurrentInstance() {
        return currentInstance;
    }

    public static ClassLoader getTargetClassLoader() {
        return targetClassLoader;
    }

    public static Application getVirtualApplication() {
        return virtualApplication;
    }

    public static void setTargetClassLoader(ClassLoader cl) {
        targetClassLoader = cl;
    }

    public static void setTargetResources(Resources res) {
        targetResources = res;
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
