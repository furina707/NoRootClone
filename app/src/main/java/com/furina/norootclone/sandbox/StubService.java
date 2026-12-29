package com.furina.norootclone.sandbox;

import android.app.Service;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.IBinder;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.CloneInstance;

/** 槽位 Service 桩：实例化并代理目标 APK 中对应 Service 的生命周期。 */
public class StubService extends Service {
    private static final String TAG = "StubService";
    private Service target;
    private String targetClass;

    private Intent restoreIntent(Intent src) {
        if (src == null || targetClass == null) return src;
        CloneInstance inst = SandboxCore.getCurrentInstance();
        if (inst == null) return src;
        Intent clean = new Intent(src);
        clean.setComponent(new android.content.ComponentName(inst.targetPackage, targetClass));
        clean.removeExtra(ComponentRouter.EXTRA_TARGET_COMPONENT);
        clean.removeExtra(ComponentRouter.EXTRA_INSTANCE_ID);
        clean.removeExtra(ComponentRouter.EXTRA_SLOT);
        clean.removeExtra(SandboxCore.EXTRA_TARGET_CLASS);
        return clean;
    }

    private void ensureTarget(Intent intent) {
        if (target != null) return;
        if (intent == null) return;
        String component = intent.getStringExtra(ComponentRouter.EXTRA_TARGET_COMPONENT);
        if (component == null || !component.contains("/")) return;
        CloneInstance inst = SandboxCore.getCurrentInstance();
        if (inst == null || !component.startsWith(inst.targetPackage + "/")) return;
        targetClass = component.substring(component.indexOf('/') + 1);
        try {
            ClassLoader cl = SandboxCore.getTargetClassLoader();
            if (cl == null) return;
            java.lang.reflect.Constructor<?> ctor = cl.loadClass(targetClass).getDeclaredConstructor();
            ctor.setAccessible(true);
            target = (Service) ctor.newInstance();
            SandboxContext ctx = SandboxCore.createSandboxContext(getBaseContext());
            if (ctx == null) return;
            SandboxCore.attachVirtualApplication(ctx);
            Reflect.setField(target, ContextWrapper.class, "mBase", ctx);
            Reflect.setField(target, Service.class, "mApplication",
                    SandboxCore.getVirtualApplication() != null
                            ? SandboxCore.getVirtualApplication() : getApplication());
            Reflect.call(target, "onCreate", new Class<?>[0]);
            LogCollector.i(TAG, "已代理 Service: " + targetClass);
        } catch (Throwable t) {
            LogCollector.e(TAG, "代理 Service 失败: " + targetClass, t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureTarget(intent);
        if (target != null) {
            try {
                Object r = Reflect.call(target, "onStartCommand",
                        new Class<?>[]{Intent.class, int.class, int.class},
                        restoreIntent(intent), flags, startId);
                if (r instanceof Integer) return (Integer) r;
            } catch (Throwable t) {
                LogCollector.e(TAG, "代理 onStartCommand 失败", t);
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        ensureTarget(intent);
        if (target != null) {
            try {
                return (IBinder) Reflect.call(target, "onBind",
                        new Class<?>[]{Intent.class}, restoreIntent(intent));
            } catch (Throwable t) {
                LogCollector.e(TAG, "代理 onBind 失败", t);
            }
        }
        return null;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (target != null) {
            try {
                Object r = Reflect.call(target, "onUnbind",
                        new Class<?>[]{Intent.class}, restoreIntent(intent));
                if (r instanceof Boolean) return (Boolean) r;
            } catch (Throwable ignored) {
            }
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (target != null) {
            try {
                Reflect.call(target, "onDestroy", new Class<?>[0]);
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }
}
