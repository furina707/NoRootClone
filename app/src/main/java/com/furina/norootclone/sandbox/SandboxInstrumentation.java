package com.furina.norootclone.sandbox;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.Bundle;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.CloneInstance;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * 占坑还原：系统只校验 Manifest 中声明的 StubActivity，
 * 实例化阶段替换为目标 APK 中的真实 Activity，并注入隔离 Context。
 */
public class SandboxInstrumentation extends Instrumentation {
    private static final String TAG = "SandboxInstrumentation";
    private static final ThreadLocal<String> PENDING_TARGET = new ThreadLocal<>();
    private static SandboxInstrumentation activeHook;

    private final Instrumentation original;

    public SandboxInstrumentation(Instrumentation original) {
        this.original = original;
    }

    public static void setPendingTargetClass(String className) {
        PENDING_TARGET.set(className);
    }

    @SuppressWarnings("unchecked")
    public static void install(Activity currentActivity) {
        install(currentActivity.getBaseContext(), currentActivity);
    }

    /** 槽位子进程入口（无 Activity）：仅替换 ActivityThread 的 Instrumentation。 */
    public static void install(Context context) {
        Context base = context;
        if (context instanceof android.content.ContextWrapper) {
            Object b = Reflect.getField(context, android.content.ContextWrapper.class, "mBase");
            if (b instanceof Context) base = (Context) b;
        }
        install(base, null);
    }

    @SuppressWarnings("unchecked")
    private static void install(Context base, Activity currentActivity) {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = null;

            // Android 11+ 隐藏 API 限制会屏蔽 ActivityThread.currentThread()，
            // 直接从当前 Activity 的 ContextImpl.mMainThread 字段取实例更可靠
            try {
                if (base != null) {
                    Field f = base.getClass().getDeclaredField("mMainThread");
                    f.setAccessible(true);
                    thread = f.get(base);
                }
            } catch (Throwable ignored) {
            }
            if (thread == null) {
                Method currentThread = at.getDeclaredMethod("currentThread");
                currentThread.setAccessible(true);
                thread = currentThread.invoke(null);
            }
            if (thread == null) throw new IllegalStateException("无法获取 ActivityThread 实例");

            Field instField = at.getDeclaredField("mInstrumentation");
            instField.setAccessible(true);
            Instrumentation current = (Instrumentation) instField.get(thread);
            if (current instanceof SandboxInstrumentation) return;

            SandboxInstrumentation hook = new SandboxInstrumentation(current);

            try {
                Field sCurrent = at.getDeclaredField("sCurrentInstrumentation");
                sCurrent.setAccessible(true);
                sCurrent.set(null, hook);
            } catch (Throwable ignored) {
                // 部分 Android 版本屏蔽该静态字段，设置实例字段即可生效
            }
            // 绑定 mThread，避免系统报 "Uninitialized ActivityThread"
            Reflect.setField(hook, Instrumentation.class, "mThread", thread);
            instField.set(thread, hook);
            activeHook = hook;

            try {
                Field activityInst = Activity.class.getDeclaredField("mInstrumentation");
                activityInst.setAccessible(true);
                if (currentActivity != null) activityInst.set(currentActivity, hook);
            } catch (Throwable ignored) {
            }

            LogCollector.i(TAG, "Instrumentation 钩子已安装");
        } catch (Throwable t) {
            LogCollector.e(TAG, "安装 Instrumentation 钩子失败", t);
        }
    }

    public static Instrumentation activeHook() {
        return activeHook;
    }

    @Override
    public Activity newActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        String targetClass = intent == null ? null
                : intent.getStringExtra(SandboxCore.EXTRA_TARGET_CLASS);
        try {
            if (targetClass != null && isStubActivity(className)) {
                ClassLoader targetCl = SandboxCore.getTargetClassLoader();
                PENDING_TARGET.remove();
                LogCollector.i(TAG, "占坑还原: " + className + " -> " + targetClass);
                ClassLoader loader = targetCl != null ? targetCl : cl;
                java.lang.reflect.Constructor<?> ctor = loader.loadClass(targetClass)
                        .getDeclaredConstructor();
                ctor.setAccessible(true);
                return (Activity) ctor.newInstance();
            }
            java.lang.reflect.Constructor<?> ctor = cl.loadClass(className).getDeclaredConstructor();
            ctor.setAccessible(true);
            return (Activity) ctor.newInstance();
        } catch (NoSuchMethodException | java.lang.reflect.InvocationTargetException e) {
            throw new RuntimeException(e);
        }
    }

    public static boolean isStubActivity(String className) {
        return className != null
                && (className.equals(StubActivity.class.getName())
                || className.startsWith("com.furina.norootclone.sandbox.StubActivity_p"));
    }

    /** Android 8 (API 26/27) 兼容入口：SDK 34 中已无此重载，故不加 @Override。 */
    public Activity newActivity(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException,
            NoSuchMethodException, java.lang.reflect.InvocationTargetException {
        String targetClass = PENDING_TARGET.get();
        PENDING_TARGET.remove();
        if (targetClass != null && isStubActivity(className)) {
            ClassLoader targetCl = SandboxCore.getTargetClassLoader();
            LogCollector.i(TAG, "占坑还原(API 26/27): " + className + " -> " + targetClass);
            return (Activity) (targetCl != null ? targetCl : cl).loadClass(targetClass)
                    .getDeclaredConstructor().newInstance();
        }
        return (Activity) cl.loadClass(className).getDeclaredConstructor().newInstance();
    }

    /**
     * 全量启动路由：平台 Instrumentation.execStartActivity 返回值为 ActivityResult（非 int），
     * 返回类型必须一致才能构成运行时覆写。
     */
    public Instrumentation.ActivityResult execStartActivity(Context who, IBinder contextThread,
            IBinder token, Activity target, Intent intent, int requestCode) {
        routeIntent(intent);
        return invokeOriginalExec(who, contextThread, token, target, intent, requestCode, false, null);
    }

    /** Android 8–14 的 7 参重载（Activity.startActivityForResult 实际调用）。 */
    public Instrumentation.ActivityResult execStartActivity(Context who, IBinder contextThread,
            IBinder token, Activity target, Intent intent, int requestCode, Bundle options) {
        routeIntent(intent);
        return invokeOriginalExec(who, contextThread, token, target, intent, requestCode, true, options);
    }

    private void routeIntent(Intent intent) {
        CloneInstance instance = SandboxCore.getCurrentInstance();
        Context host = SandboxCore.getHostContext();
        if (intent == null || instance == null || host == null) return;
        android.content.ComponentName cn = intent.getComponent();
        String pkg = cn != null ? cn.getPackageName() : intent.getPackage();
        if (!instance.targetPackage.equals(pkg)) return;
        String className = cn != null ? cn.getClassName() : null;
        if (className == null || isStubActivity(className)) return;
        intent.putExtra(SandboxCore.EXTRA_TARGET_CLASS, className);
        intent.putExtra(SandboxCore.EXTRA_INSTANCE_ID, instance.id);
        intent.putExtra(ComponentRouter.EXTRA_TARGET_COMPONENT, pkg + "/" + className);
        ComponentName stub = ComponentRouter.routeActivity(
                host, instance, SandboxCore.getTargetPackageInfo(), new ComponentName(pkg, className));
        intent.setComponent(stub);
        intent.setPackage(null);
        LogCollector.i(TAG, "占坑路由: " + pkg + "/" + className + " -> " + stub.getClassName());
    }

    private static String whoPackage() {
        Context ctx = SandboxCore.getHostContext();
        return ctx == null ? "com.furina.norootclone" : ctx.getPackageName();
    }

    private Instrumentation.ActivityResult invokeOriginalExec(Context who, IBinder contextThread,
            IBinder token, Activity target, Intent intent, int requestCode,
            boolean withOptions, Bundle options) {
        try {
            Class<?>[] types = !withOptions
                    ? new Class<?>[]{Context.class, IBinder.class, IBinder.class,
                    Activity.class, Intent.class, int.class}
                    : new Class<?>[]{Context.class, IBinder.class, IBinder.class,
                    Activity.class, Intent.class, int.class, Bundle.class};
            Object[] args = !withOptions
                    ? new Object[]{who, contextThread, token, target, intent, requestCode}
                    : new Object[]{who, contextThread, token, target, intent, requestCode, options};
            java.lang.reflect.Method m = Instrumentation.class.getDeclaredMethod("execStartActivity", types);
            return (Instrumentation.ActivityResult) m.invoke(original, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new RuntimeException(cause);
        } catch (Throwable t) {
            LogCollector.e(TAG, "调用原始 execStartActivity 失败", t);
            return null;
        }
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle) {
        prepare(activity);
        super.callActivityOnCreate(activity, icicle);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle,
                                     android.os.PersistableBundle persistentState) {
        prepare(activity);
        super.callActivityOnCreate(activity, icicle, persistentState);
    }

    private void prepare(Activity activity) {
        Intent intent = activity.getIntent();
        if (intent == null) return;
        String targetClass = intent.getStringExtra(SandboxCore.EXTRA_TARGET_CLASS);
        if (targetClass == null) return;

        CloneInstance instance = SandboxCore.getCurrentInstance();
        if (instance == null) return;

        // 目标应用看到的 Intent 组件应是它自己，而不是占坑 Activity
        intent.setComponent(new ComponentName(instance.targetPackage, targetClass));
        activity.setIntent(intent);

        // 关键：SandboxContext 必须包装原始 ContextImpl，而不是 Activity 本身，
        // 否则 activity.mBase -> SandboxContext.mBase -> activity 形成循环引用，
        // 任何 super 委派（getSystemService/startActivity 等）都会栈溢出。
        Context originalBase = activity.getBaseContext();
        if (originalBase == null) return;
        SandboxContext sandboxContext = SandboxCore.createSandboxContext(
                originalBase);
        if (sandboxContext == null) return;
        setBaseContext(activity, sandboxContext);
        SandboxCore.attachVirtualApplication(sandboxContext);
        setApplication(activity);

        // Activity 继承 ContextThemeWrapper，会缓存 mResources/mTheme 而不走 mBase，
        // 必须同步替换为目标 APK 的资源表，否则目标资源 ID 会 Resources$NotFoundException
        android.content.res.Resources targetRes = SandboxCore.getTargetResources();
        if (targetRes != null) {
            Reflect.setField(activity, android.view.ContextThemeWrapper.class,
                    "mResources", targetRes);
            Reflect.setField(activity, android.view.ContextThemeWrapper.class, "mTheme", null);
        }
        // 按目标 APK 声明的 theme 重建主题（如 Theme.AppCompat），避免使用宿主桩主题
        android.content.pm.PackageInfo pi = SandboxCore.getTargetPackageInfo();
        if (pi != null) {
            int themeRes = 0;
            if (pi.activities != null) {
                for (android.content.pm.ActivityInfo ai : pi.activities) {
                    if (targetClass.equals(ai.name)) {
                        themeRes = ai.getThemeResource();
                        break;
                    }
                }
            }
            if (themeRes == 0 && pi.applicationInfo != null) {
                themeRes = pi.applicationInfo.theme;
            }
            // 目标 APK Manifest 未显式声明 theme 时，读取系统已安装应用的解析结果
            if (themeRes == 0) {
                try {
                    Context host = SandboxCore.getHostContext();
                    android.content.pm.ApplicationInfo installed = host.getPackageManager()
                            .getApplicationInfo(instance.targetPackage, 0);
                    themeRes = installed.theme;
                } catch (Throwable ignored) {
                }
            }
            if (themeRes != 0) {
                try {
                    activity.setTheme(themeRes);
                    LogCollector.i(TAG, "已应用目标主题: 0x" + Integer.toHexString(themeRes));
                } catch (Throwable t) {
                    LogCollector.w(TAG, "应用目标主题失败: " + t.getMessage());
                }
            }
            // 目标 Activity 若为 AppCompatActivity，需要 AppCompat 主题（含 windowActionBar 等属性）
            if (targetRes != null) {
                boolean hasCompat = false;
                int attr = targetRes.getIdentifier("windowActionBar", "attr", instance.targetPackage);
                if (attr != 0) {
                    android.content.res.TypedArray ta = activity.getTheme()
                            .obtainStyledAttributes(new int[]{attr});
                    hasCompat = ta.hasValue(0);
                    ta.recycle();
                }
                if (!hasCompat) {
                    int fallback = targetRes.getIdentifier(
                            "Theme.AppCompat.DayNight.NoActionBar", "style", instance.targetPackage);
                    if (fallback == 0) fallback = targetRes.getIdentifier(
                            "Theme.AppCompat.Light.NoActionBar", "style", instance.targetPackage);
                    if (fallback == 0) fallback = targetRes.getIdentifier(
                            "Theme.AppCompat", "style", instance.targetPackage);
                    if (fallback != 0) {
                        activity.setTheme(fallback);
                        LogCollector.i(TAG, "已套用 AppCompat 兜底主题: 0x"
                                + Integer.toHexString(fallback));
                    }
                }
            }
        }

        try {
            Field f = Activity.class.getDeclaredField("mInstrumentation");
            f.setAccessible(true);
            f.set(activity, this);
        } catch (Throwable ignored) {
        }
        LogCollector.i(TAG, "已注入隔离 Context: " + instance.targetPackage);
    }

    private static void setBaseContext(Activity activity, Context context) {
        if (context == null) return;
        try {
            Class<?> c = activity.getClass();
            while (c != null && c != Context.class) {
                try {
                    Field f = c.getDeclaredField("mBase");
                    f.setAccessible(true);
                    f.set(activity, context);
                    return;
                } catch (NoSuchFieldException ignored) {
                    c = c.getSuperclass();
                }
            }
            LogCollector.w(TAG, "未找到 ContextWrapper.mBase 字段");
        } catch (Throwable t) {
            LogCollector.e(TAG, "替换 Activity mBase 失败", t);
        }
    }

    private static void setApplication(Activity activity) {
        Application app = SandboxCore.getVirtualApplication();
        if (app == null) return;
        try {
            Field f = Activity.class.getDeclaredField("mApplication");
            f.setAccessible(true);
            f.set(activity, app);
        } catch (Throwable ignored) {
        }
    }
}
