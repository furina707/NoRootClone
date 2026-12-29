package com.furina.norootclone.sandbox;

import android.os.Build;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.CloneInstance;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 从目标 APK 解包当前 ABI 的 .so 到分身私有 lib 目录，供 DexClassLoader/System.loadLibrary 使用。 */
public final class NativeLibExtractor {
    private static final String TAG = "NativeLibExtractor";

    private NativeLibExtractor() {}

    public static File extract(File hostFilesDir, CloneInstance instance) {
        File baseLib = new File(hostFilesDir, "clones/" + instance.id + "/lib");
        String abi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        File abiDir = new File(baseLib, abi);
        if (!abiDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            abiDir.mkdirs();
        }
        String prefix = "lib/" + abi + "/";
        try (ZipFile zip = new ZipFile(instance.apkPaths[0])) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            int count = 0;
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                if (!name.startsWith(prefix) || !name.endsWith(".so") || e.isDirectory()) continue;
                String fileName = name.substring(prefix.length());
                if (fileName.contains("/")) continue;
                File out = new File(abiDir, fileName);
                if (out.exists() && out.length() == e.getSize()) {
                    count++;
                    continue;
                }
                try (InputStream in = zip.getInputStream(e);
                     FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                }
                //noinspection ResultOfMethodCallIgnored
                out.setReadOnly();
                count++;
            }
            LogCollector.i(TAG, "已解包 " + count + " 个 " + abi + " native 库 -> " + abiDir);
            return count > 0 ? abiDir : baseLib;
        } catch (Throwable t) {
            LogCollector.e(TAG, "解包 native 库失败", t);
            return baseLib;
        }
    }
}
