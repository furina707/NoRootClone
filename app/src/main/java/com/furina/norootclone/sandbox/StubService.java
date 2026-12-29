package com.furina.norootclone.sandbox;

import android.app.Service;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.IBinder;

import com.furina.norootclone.manager.LogCollector;

/** 槽位 Service 桩：实例化并代理目标 APK 中对应 Service 的生命周期。 */
public class StubService extends Service {
    private static final String TAG = "StubService";
    private Service target;

    @Override
    public void onCreate() {
        super.onCreate();
        String component = getIntent() == null ? null
                : getIntent().getStringExtra(ComponentRouter.EXTRA_TARGET_COMPONENT);
        if (component == null || !component.contains("/")) return;
        String className = component.substring(component.indexOf('/') + 1);
        try {
            ClassLoader cl = SandboxCore.getTargetClassLoader();
            if (cl == null) return;
            java.lang.reflect.Constructor<?> ctor = cl.loadClass(className).getDeclaredConstructor();
            ctor.setAccessible(true);
            target = (Service) ctor.newInstance();
            SandboxContext ctx = SandboxCore.createSandboxContext(this);
            Reflect.setField(target, ContextWrapper.class, "mBase", ctx);
            Reflect.setField(target, android.app.Service.class, "mApplication",
                    SandboxCore.getVirtualApplication());
            Reflect.call(target, "attachBaseContext", new Class<?>[]{Context.class}, ctx);
            Reflect.call(target, "onCreate", new Class<?>[0]);
            LogCollector.i(TAG, "已代理 Service: " + className);
        } catch (Throwable t) {
            LogCollector.e(TAG, "代理 Service 失败: " + className, t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (target != null) {
            try {
                Object r = Reflect.call(target, "onStartCommand",
                        new Class<?>[]{Intent.class, int.class, int.class}, intent, flags, startId);
                if (r instanceof Integer) return (Integer) r;
            } catch (Throwable t) {
                LogCollector.e(TAG, "代理 onStartCommand 失败", t);
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        if (target != null) {
            try {
                return (IBinder) Reflect.call(target, "onBind",
                        new Class<?>[]{Intent.class}, intent);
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
                        new Class<?>[]{Intent.class}, intent);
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
