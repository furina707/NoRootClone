package com.furina.norootclone.sandbox;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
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
    private final Instrumentation original;

    public SandboxInstrumentation(Instrumentation original) {
        this.original = original;
    }

    @SuppressWarnings("unchecked")
    public static void install(Activity currentActivity) {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method currentThread = at.getDeclaredMethod("currentThread");
            currentThread.setAccessible(true);
            Object thread = currentThread.invoke(null);

            Field instField = at.getDeclaredField("mInstrumentation");
            instField.setAccessible(true);
            Instrumentation current = (Instrumentation) instField.get(thread);
            if (current instanceof SandboxInstrumentation) return;

            SandboxInstrumentation hook = new SandboxInstrumentation(current);

            Field sCurrent = at.getDeclaredField("sCurrentInstrumentation");
            sCurrent.setAccessible(true);
            sCurrent.set(null, hook);
            instField.set(thread, hook);

            Field activityInst = Activity.class.getDeclaredField("mInstrumentation");
            activityInst.setAccessible(true);
            activityInst.set(currentActivity, hook);

            LogCollector.i(TAG, "Instrumentation 钩子已安装");
        } catch (Throwable t) {
            LogCollector.e(TAG, "安装 Instrumentation 钩子失败", t);
        }
    }

    @Override
    public Activity newActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        String targetClass = intent == null ? null
                : intent.getStringExtra(SandboxCore.EXTRA_TARGET_CLASS);
        if (targetClass != null && StubActivity.class.getName().equals(className)) {
            ClassLoader targetCl = SandboxCore.getTargetClassLoader();
            LogCollector.i(TAG, "占坑还原: " + className + " -> " + targetClass);
            return super.newActivity(targetCl != null ? targetCl : cl, targetClass, intent);
        }
        return super.newActivity(cl, className, intent);
    }

    @Override
    public Activity newActivity(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        return super.newActivity(cl, className);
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

        // 让目标应用看到的 Intent 组件是它自己，而不是占坑 Activity
        intent.setComponent(new ComponentName(instance.targetPackage, targetClass));
        activity.setIntent(intent);

        SandboxContext sandboxContext = SandboxCore.createSandboxContext(activity);
        setBaseContext(activity, sandboxContext);
        SandboxCore.attachVirtualApplication(sandboxContext);
        setApplication(activity);

        try {
            Field f = Activity.class.getDeclaredField("mInstrumentation");
            f.setAccessible(true);
            f.set(activity, this);
        } catch (Throwable ignored) {
        }
        LogCollector.i(TAG, "已注入隔离 Context: " + instance.targetPackage);
    }

    private static void setBaseContext(Activity activity, Context context) {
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
