package com.furina.norootclone.manager;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.Intent;

import com.furina.norootclone.model.CloneInstance;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 负责实例持久化、已安装应用枚举以及目标 APK 复制到宿主私有空间。 */
public final class CloneManager {
    private static final String TAG = "CloneManager";
    private static final String INSTANCES_FILE = "instances.json";

    private CloneManager() {}

    public static List<CloneInstance> load(Context ctx) {
        List<CloneInstance> result = new ArrayList<>();
        File file = new File(ctx.getFilesDir(), INSTANCES_FILE);
        if (!file.exists()) return result;
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buf = new byte[(int) file.length()];
            int n = fis.read(buf);
            if (n <= 0) return result;
            JSONArray arr = new JSONArray(new String(buf, 0, n, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                result.add(CloneInstance.fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception e) {
            LogCollector.e(TAG, "加载实例列表失败", e);
        }
        return result;
    }

    public static void save(Context ctx, List<CloneInstance> instances) {
        File file = new File(ctx.getFilesDir(), INSTANCES_FILE);
        JSONArray arr = new JSONArray();
        for (CloneInstance c : instances) arr.put(c.toJson());
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            LogCollector.e(TAG, "保存实例列表失败", e);
        }
    }

    public static List<ApplicationInfo> installedApps(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        List<ApplicationInfo> apps = new ArrayList<>();
        for (ApplicationInfo info : pm.getInstalledApplications(PackageManager.GET_META_DATA)) {
            if (info.sourceDir == null) continue;
            if (!new File(info.sourceDir).exists()) continue;
            // 排除宿主自身与所有系统应用（含系统应用更新），只保留用户安装的第三方应用
            if (info.packageName.equals(ctx.getPackageName())) continue;
            if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0) continue;
            if ((info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) continue;
            if (info.uid < 10000) continue;
            apps.add(info);
        }
        return apps;
    }

    public static String resolveLaunchActivity(Context ctx, String packageName) {
        Intent intent = ctx.getPackageManager().getLaunchIntentForPackage(packageName);
        if (intent != null && intent.getComponent() != null) {
            return intent.getComponent().getClassName();
        }
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(
                    packageName, PackageManager.GET_ACTIVITIES);
            if (pi.activities != null) {
                for (android.content.pm.ActivityInfo a : pi.activities) {
                    if (a.name != null && (a.name.toLowerCase().contains("main")
                            || a.name.toLowerCase().contains("launch"))) {
                        return a.name;
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        return null;
    }

    public static CloneInstance create(Context ctx, ApplicationInfo target) {
        String launch = resolveLaunchActivity(ctx, target.packageName);
        if (launch == null) {
            throw new IllegalStateException("该应用没有可启动的 Activity: " + target.packageName);
        }

        String id = UUID.randomUUID().toString().substring(0, 8);
        File cloneDir = new File(ctx.getFilesDir(), "clones/" + id);
        File apkDir = new File(cloneDir, "apk");
        if (!apkDir.mkdirs() && !apkDir.isDirectory()) {
            throw new IllegalStateException("无法创建分身目录: " + apkDir);
        }

        List<String> copied = new ArrayList<>();
        copyFile(new File(target.sourceDir), new File(apkDir, "base.apk"), copied);
        if (target.splitSourceDirs != null) {
            for (int i = 0; i < target.splitSourceDirs.length; i++) {
                copyFile(new File(target.splitSourceDirs[i]),
                        new File(apkDir, "split_" + i + ".apk"), copied);
            }
        }

        CloneInstance instance = new CloneInstance();
        instance.id = id;
        instance.label = loadLabel(ctx, target);
        instance.targetPackage = target.packageName;
        instance.launchActivity = launch;
        instance.apkDir = apkDir.getAbsolutePath();
        instance.apkPaths = copied.toArray(new String[0]);
        return instance;
    }

    private static String loadLabel(Context ctx, ApplicationInfo info) {
        CharSequence label = info.loadLabel(ctx.getPackageManager());
        return label == null ? info.packageName : label.toString();
    }

    private static void copyFile(File src, File dst, List<String> copied) {
        if (!src.exists()) return;
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            copied.add(dst.getAbsolutePath());
        } catch (IOException e) {
            LogCollector.e(TAG, "复制 APK 失败: " + src, e);
        }
        // Android 14+ 禁止加载可写的 Dex/APK 文件，复制完成后必须设为只读
        //noinspection ResultOfMethodCallIgnored
        dst.setReadOnly();
    }

    public static void delete(Context ctx, CloneInstance instance) {
        if (instance.apkDir != null) {
            deleteRecursive(new File(instance.apkDir).getParentFile());
        }
        deleteRecursive(instance.getVirtualDataDir(ctx.getFilesDir()));
        deleteRecursive(instance.getVirtualExternalDir(ctx.getExternalFilesDir(null)));
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
