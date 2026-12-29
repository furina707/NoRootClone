package com.furina.norootclone.sandbox;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.furina.norootclone.manager.LogCollector;

/** 槽位 Receiver 桩：代理动态注册的 BroadcastReceiver。 */
public class StubReceiver extends BroadcastReceiver {
    private static final String TAG = "StubReceiver";
    private BroadcastReceiver target;

    public StubReceiver() {}

    public StubReceiver(BroadcastReceiver target) {
        this.target = target;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            SlotRuntime.ensureSlotInit(context);
            if (target == null) {
                String className = intent == null ? null
                        : intent.getStringExtra(ComponentRouter.EXTRA_TARGET_COMPONENT);
                if (className != null && className.contains("/")) {
                    className = className.substring(className.indexOf('/') + 1);
                }
                if (className == null) return;
                ClassLoader cl = SandboxCore.getTargetClassLoader();
                if (cl == null) return;
                java.lang.reflect.Constructor<?> ctor = cl.loadClass(className).getDeclaredConstructor();
                ctor.setAccessible(true);
                target = (BroadcastReceiver) ctor.newInstance();
            }
            Context base = context instanceof android.content.ContextWrapper
                    ? ((android.content.ContextWrapper) context).getBaseContext() : context;
            if (base == null) base = context;
            SandboxContext sandbox = SandboxCore.createSandboxContext(base);
            if (sandbox == null) return;
            SandboxCore.attachVirtualApplication(sandbox);
            Intent clean = new Intent(intent);
            clean.removeExtra(ComponentRouter.EXTRA_TARGET_COMPONENT);
            clean.removeExtra(ComponentRouter.EXTRA_INSTANCE_ID);
            clean.removeExtra(ComponentRouter.EXTRA_SLOT);
            target.onReceive(sandbox, clean);
        } catch (Throwable t) {
            LogCollector.e(TAG, "代理 Receiver 失败", t);
        }
    }
}
