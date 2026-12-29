package com.furina.norootclone.sandbox;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;

import com.furina.norootclone.manager.CloneManager;
import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.CloneInstance;

import java.io.File;

/**
 * 进程槽运行时：宿主进程在启动目标组件前绑定槽位实例，
 * 槽位子进程启动时从 SharedPreferences 恢复实例并执行 Dex/资源/VFS/Hook 初始化。
 */
public final class SlotRuntime {
    private static final String TAG = "SlotRuntime";
    private static final String PREFS = "nrc_slots";
    private static boolean initialized = false;

    private SlotRuntime() {}

    public static int currentSlot(Context ctx) {
        String name = "";
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            name = Application.getProcessName();
        } else {
            try {
                byte[] data = readFile("/proc/self/cmdline");
                // /proc/self/cmdline 以 NUL 结尾，必须按第一个 \0 截断
                int nul = 0;
                while (nul < data.length && data[nul] != 0) nul++;
                name = new String(data, 0, nul, "UTF-8");
            } catch (Throwable ignored) {
            }
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile(":p([0-3])$").matcher(name);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static byte[] readFile(String path) throws Exception {
        try (java.io.FileInputStream in = new java.io.FileInputStream(path);
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[512];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** 宿主进程调用：同步持久化槽位绑定，确保新进程冷启动即可读取。 */
    public static void bindSlot(int slot, CloneInstance instance) {
        Context ctx = SandboxCore.getHostContext();
        if (ctx == null || instance == null) return;
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String existing = prefs.getString("id_" + slot, null);
        if (existing != null && !existing.equals(instance.id)) {
            throw new IllegalStateException("槽位 :p" + slot + " 正被另一分身 (" + existing
                    + ") 占用，请先关闭该分身后再启动");
        }
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        ed.putString("id_" + slot, instance.id);
        ed.putString("pkg_" + slot, instance.targetPackage);
        ed.putInt("slot_" + slot, slot);
        // 必须同步提交，随后 AMS 才会 fork 槽位进程
        ed.commit();
        LogCollector.i(TAG, "已绑定槽位 :p" + slot + " -> " + instance.label);
    }

    public static CloneInstance loadSlot(int slot, Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String id = prefs.getString("id_" + slot, null);
        if (id == null) return null;
        for (CloneInstance inst : CloneManager.load(ctx)) {
            if (id.equals(inst.id)) return inst;
        }
        return null;
    }

    /** 槽位子进程入口：在 Application.onCreate 最早期完成沙箱环境装配。 */
    public static void initSlotProcess(Application app, int slot) {
        if (initialized) return;
        CloneInstance inst = loadSlot(slot, app);
        if (inst == null) {
            LogCollector.w(TAG, "槽位 :p" + slot + " 无绑定实例，跳过初始化");
            return;
        }
        initialized = true;
        LogCollector.i(TAG, "初始化槽位进程 :p" + slot + " pid=" + Process.myPid()
                + " -> " + inst.label + "/" + inst.targetPackage);
        SandboxCore.attachSlotContext(app, inst, slot);
    }

    /** ContentProvider 早于 Application.onCreate 创建，需在 Provider.onCreate 中提前装配。 */
    public static void ensureSlotInit(Context ctx) {
        if (initialized || ctx == null) return;
        int slot = currentSlot(ctx);
        if (slot >= 0 && ctx.getApplicationContext() instanceof Application) {
            initSlotProcess((Application) ctx.getApplicationContext(), slot);
        }
    }

    public static String getPendingProviderClass(String stubClassName) {
        android.content.pm.PackageInfo pi = SandboxCore.getTargetPackageInfo();
        if (pi == null || pi.providers == null) return null;
        int slot = -1;
        String marker = "StubProvider_p";
        int idx = stubClassName == null ? -1 : stubClassName.indexOf(marker);
        if (idx >= 0) {
            try {
                slot = Integer.parseInt(stubClassName.substring(idx + marker.length()));
            } catch (NumberFormatException ignored) {
            }
        }
        for (android.content.pm.ProviderInfo p : pi.providers) {
            if (slot < 0 || ComponentRouter.slotForProcess(pi, p.processName) == slot) {
                return p.name;
            }
        }
        return null;
    }

    public static android.content.pm.ProviderInfo buildProviderInfo(Context ctx, String className) {
        android.content.pm.PackageInfo pi = SandboxCore.getTargetPackageInfo();
        if (pi != null && pi.providers != null) {
            for (android.content.pm.ProviderInfo p : pi.providers) {
                if (className.equals(p.name)) return p;
            }
        }
        return new android.content.pm.ProviderInfo();
    }
}
