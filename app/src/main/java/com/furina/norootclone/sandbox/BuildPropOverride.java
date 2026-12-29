package com.furina.norootclone.sandbox;

import android.os.Build;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.FingerprintProfile;

import java.lang.reflect.Field;

/** 在本进程内覆盖 Build 静态硬件字段（不影响系统与其他应用）。 */
public final class BuildPropOverride {
    private static final String TAG = "BuildPropOverride";

    private BuildPropOverride() {}

    public static void apply(FingerprintProfile p) {
        set(Build.class, "BRAND", p.brand);
        set(Build.class, "MANUFACTURER", p.manufacturer);
        set(Build.class, "MODEL", p.model);
        set(Build.class, "DEVICE", p.device);
        set(Build.class, "PRODUCT", p.device);
        set(Build.class, "HARDWARE", p.device);
        set(Build.class, "FINGERPRINT", p.brand + "/" + p.device + "/" + p.device
                + ":" + Build.VERSION.RELEASE + "/" + Build.VERSION.INCREMENTAL
                + ":user/release-keys");
        set(Build.class, "ID", Build.ID);
        LogCollector.i(TAG, "已覆写 Build: " + p.brand + " " + p.model);
    }

    private static void set(Class<?> clazz, String name, String value) {
        if (value == null || value.isEmpty()) return;
        try {
            Field f = clazz.getDeclaredField(name);
            f.setAccessible(true);
            f.set(null, value);
        } catch (Throwable t) {
            LogCollector.w(TAG, "无法覆写 " + name + ": " + t.getMessage());
        }
    }
}
