package com.furina.norootclone.sandbox;

import com.furina.norootclone.manager.LogCollector;

/** 进程内 libc 路径重定向（ELF GOT Hook），让目标 APK 的原始路径落在隔离目录。 */
public final class VfsRedirect {
    private static final String TAG = "VfsRedirect";
    private static boolean installed = false;

    private VfsRedirect() {}

    public static void install(String targetPackage, String virtualDataDir, String virtualExternalDir) {
        try {
            System.loadLibrary("vcore");
            int hooked = installNative(targetPackage, virtualDataDir, virtualExternalDir);
            installed = hooked > 0;
            LogCollector.i(TAG, "VFS 重定向已安装，hook 数量=" + hooked
                    + " -> " + virtualDataDir);
        } catch (Throwable t) {
            LogCollector.e(TAG, "VFS 重定向安装失败，仅使用 Context 级隔离", t);
        }
    }

    public static boolean isInstalled() {
        return installed;
    }

    private static native int installNative(String targetPackage,
                                             String virtualDataDir,
                                             String virtualExternalDir);
}
