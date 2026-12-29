package com.furina.norootclone.sandbox;

import com.furina.norootclone.manager.LogCollector;

import java.lang.reflect.Method;

/** 通过 JNI GetMethodID 豁免 Android 9+ 的隐藏 API 限制（无需 root）。 */
public final class HiddenApi {
    private static final String TAG = "HiddenApi";
    private static boolean loaded = false;

    static {
        try {
            System.loadLibrary("vcore");
            loaded = true;
        } catch (Throwable t) {
            LogCollector.w(TAG, "无法加载 libvcore.so，回退到 Java 反射: " + t.getMessage());
        }
    }

    private HiddenApi() {}

    public static void unseal() {
        if (android.os.Build.VERSION.SDK_INT < 28) return; // Android 8 无隐藏 API 反射限制
        if (loaded) {
            try {
                unsealNative();
                LogCollector.i(TAG, "Hidden API 已通过 JNI 豁免");
                return;
            } catch (Throwable t) {
                LogCollector.w(TAG, "JNI 豁免失败，尝试 Java 反射: " + t.getMessage());
            }
        }
        try {
            Class<?> vmRuntime = Class.forName("dalvik.system.VMRuntime");
            Method getRuntime = vmRuntime.getDeclaredMethod("getRuntime");
            Object runtime = getRuntime.invoke(null);
            Method setExemptions = vmRuntime.getDeclaredMethod(
                    "setHiddenApiExemptions", String[].class);
            setExemptions.invoke(runtime, (Object) new String[]{"L"});
            LogCollector.i(TAG, "Hidden API 已通过反射豁免");
        } catch (Throwable t) {
            LogCollector.e(TAG, "Hidden API 豁免失败，部分功能可能受限", t);
        }
    }

    private static native void unsealNative();
}
