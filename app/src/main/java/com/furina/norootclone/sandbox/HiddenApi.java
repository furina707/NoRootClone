package com.furina.norootclone.sandbox;

import com.furina.norootclone.manager.LogCollector;

import java.lang.reflect.Method;

/**
 * 纯 Java 隐藏 API 豁免（Android 9 / 10 可用，无需 JNI、无需 root）。
 * Android 8 及更早版本本身没有隐藏 API 反射限制，此调用会安静跳过。
 */
public final class HiddenApi {
    private static final String TAG = "HiddenApi";

    private HiddenApi() {}

    public static void unseal() {
        try {
            Class<?> vmRuntime = Class.forName("dalvik.system.VMRuntime");
            Method getRuntime = vmRuntime.getDeclaredMethod("getRuntime");
            Object runtime = getRuntime.invoke(null);
            Method setExemptions = vmRuntime.getDeclaredMethod(
                    "setHiddenApiExemptions", String[].class);
            setExemptions.invoke(runtime, (Object) new String[]{"L"});
            LogCollector.i(TAG, "隐藏 API 豁免已启用");
        } catch (Throwable t) {
            LogCollector.i(TAG, "无需或无法豁免隐藏 API: " + t.getMessage());
        }
    }
}
