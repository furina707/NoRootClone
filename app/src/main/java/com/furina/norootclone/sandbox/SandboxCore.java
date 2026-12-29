package com.furina.norootclone.sandbox;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.res.Resources;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.CloneInstance;

import java.io.File;

/** 免 root / 免 ADB 多进程虚拟化引擎总控。 */
public final class SandboxCore {
    public static final String EXTRA_INSTANCE_ID = "nrc.instance_id";
    public static final String EXTRA_TARGET_CLASS = "nrc.target_class";

    private static final String TAG = "SandboxCore";
    private static volatile CloneInstance currentInstance;
    private static volatile Context hostContext;
    private static volatile ClassLoader targetClassLoader;
    private static volatile Resources targetResources;
    private static volatile PackageInfo targetPackageInfo;
    private static volatile Application virtualApplication;

    private SandboxCore() {}

    /** 宿主进程：首次启动分身入口（默认落入槽位 :p0）。 */
    public static void launch(Activity host, CloneInstance instance) {
        LogCollector.i(TAG, "启动分身: " + instance.label + " (" + instance.id + ")");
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
        targetClassLoader = null;
        targetResources = null;
        targetPackageInfo = null;

        prepareEnvironment(host, instance);

        // 按入口 Activity 实际声明的进程映射槽位，与 ComponentRouter.routeActivity 保持一致
        int slot = ComponentRouter.slotForProcess(targetPackageInfo,
                ComponentRouter.resolveTargetProcess(targetPackageInfo, instance.launchActivity));
        SlotRuntime.bindSlot(slot, instance);

        // 通过 Manifest 中声明的 StubActivity_p0_x 拉起真实入口
        ComponentName stubComponent = ComponentRouter.routeActivity(host, instance,
                targetPackageInfo,
                new ComponentName(instance.targetPackage, instance.launchActivity));
        Intent stub = new Intent().setComponent(stubComponent);
        stub.putExtra(EXTRA_INSTANCE_ID, instance.id);
        stub.putExtra(EXTRA_TARGET_CLASS, instance.launchActivity);
        stub.putExtra(ComponentRouter.EXTRA_TARGET_COMPONENT, instance.targetPackage
                + "/" + instance.launchActivity);
        stub.putExtra(ComponentRouter.EXTRA_SLOT, slot);
        stub.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        host.runOnUiThread(() -> {
            SandboxInstrumentation.setPendingTargetClass(instance.launchActivity);
            host.startActivity(stub);
        });
        LogCollector.i(TAG, "已发出占坑启动请求(slot :p" + slot + "): "
                + instance.targetPackage + "/" + instance.launchActivity);
    }

    /** 槽位子进程 :pN 启动时调用：装配与宿主进程一致的目标 APK 运行环境。 */
    public static void attachSlotContext(Application app, CloneInstance instance, int slot) {
        currentInstance = instance;
        hostContext = app.getApplicationContext();
        virtualApplication = null;
        targetClassLoader = null;
        targetResources = null;
        targetPackageInfo = null;
        prepareEnvironment(app, instance);
        SandboxInstrumentation.install(app);
        Context base = app.getBaseContext();
        if (base != null) {
            SandboxContext ctx = createSandboxContext(base);
            if (ctx != null) attachVirtualApplication(ctx);
        }
        LogCollector.i(TAG, "槽位环境装配完成 :p" + slot + " -> " + instance.targetPackage);
    }

    /** 公共环境准备：隐藏 API、VFS 路径重定向、只读 APK、Dex/资源注入、PackageInfo 解析。 */
    public static void prepareEnvironment(Context host, CloneInstance instance) {
        HiddenApi.unseal();

        File hostFiles = host.getFilesDir();
        File virtualData = instance.getVirtualDataDir(hostFiles);
        File virtualExternal = instance.getVirtualExternalDir(host.getExternalFilesDir(null));
        VfsRedirect.install(instance.targetPackage,
                virtualData.getAbsolutePath(), virtualExternal.getAbsolutePath());

        File dexOptDir = new File(hostFiles, "clones/" + instance.id + "/dex_opt");
        if (!dexOptDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dexOptDir.mkdirs();
        }
        File libDir = NativeLibExtractor.extract(hostFiles, instance);

        for (String apk : instance.apkPaths) {
            // Android 14+ 禁止加载可写 Dex；同时兼容旧版本的可写副本
            //noinspection ResultOfMethodCallIgnored
            new File(apk).setReadOnly();
        }
        targetPackageInfo = DexInjector.parsePackageInfo(host, instance.apkPaths[0]);
        targetClassLoader = DexInjector.inject(host, instance.targetPackage, instance.apkPaths,
                dexOptDir.getAbsolutePath(), libDir.getAbsolutePath());
    }

    public static SandboxContext createSandboxContext(Context base) {
        CloneInstance instance = currentInstance;
        if (instance == null) return null;
        ApplicationInfo appInfo = null;
        try {
            appInfo = base.getPackageManager().getApplicationInfo(instance.targetPackage, 0);
        } catch (Throwable ignored) {
        }
        if (appInfo == null) {
            appInfo = DexInjector.parseApplicationInfo(targetPackageInfo, getBaseApk());
        }
        if (appInfo != null) {
            appInfo = new ApplicationInfo(appInfo);
            appInfo.dataDir = instance.getVirtualDataDir(base.getFilesDir()).getAbsolutePath();
        }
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
            Instrumentation inst = SandboxInstrumentation.activeHook();
            if (inst == null) inst = new Instrumentation();
            java.lang.reflect.Constructor<?> ctor = cl.loadClass(targetName).getDeclaredConstructor();
            ctor.setAccessible(true);
            Application app = (Application) ctor.newInstance();
            // 显式设置 ContextWrapper.mBase，保证即使 attach 反射被隐藏 API 拦截，
            // getSharedPreferences/getFilesDir 等也能正确落到 SandboxContext
            Reflect.setField(app, android.content.ContextWrapper.class, "mBase", context);
            try {
                java.lang.reflect.Method attach = Application.class
                        .getDeclaredMethod("attach", Context.class);
                attach.setAccessible(true);
                attach.invoke(app, context);
            } catch (Throwable ignored) {
                // mBase 已显式注入，继续
            }
            virtualApplication = app;
            LogCollector.i(TAG, "目标 Application 已创建: " + targetName);
            try {
                inst.callApplicationOnCreate(app);
                LogCollector.i(TAG, "目标 Application.onCreate 已完成: " + targetName);
            } catch (Throwable t) {
                LogCollector.w(TAG, "目标 Application.onCreate 异常(继续运行): " + t.getMessage());
            }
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

    public static PackageInfo getTargetPackageInfo() {
        return targetPackageInfo;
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

    public static Resources getTargetResources() {
        return targetResources;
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
