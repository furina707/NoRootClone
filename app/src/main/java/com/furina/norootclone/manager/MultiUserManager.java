package com.furina.norootclone.manager;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Icon;
import androidx.core.graphics.drawable.IconCompat;
import android.os.Build;

import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;

import com.furina.norootclone.R;
import com.furina.norootclone.ui.MainActivity;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

/**
 * Android 11+ 免 ADB 的系统多用户分身通道。
 * 通过 Shizuku 以 shell 身份执行 pm / am，不需要 root，也不插电脑。
 * 适用于闲鱼等重型多进程 App：系统级隔离、原生性能、无 ANR。
 */
public final class MultiUserManager {
    private static final String TAG = "MultiUserManager";
    public static final int REQ_PERMISSION = 1001;
    public static final String PROFILE_PREFIX = "NRC-";

    private MultiUserManager() {}

    public static final class Result {
        public final int code;
        public final String out;
        public final String err;

        Result(int code, String out, String err) {
            this.code = code;
            this.out = out == null ? "" : out.trim();
            this.err = err == null ? "" : err.trim();
        }

        public boolean ok() {
            return code == 0;
        }
    }

    public static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R; // Android 11+ 支持无线调试启动 Shizuku
    }

    public static boolean isInstalled() {
        try {
            return Shizuku.getVersion() >= 10;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isGranted() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isReady() {
        return isSupported() && isInstalled() && isGranted();
    }

    public static void requestPermission(Shizuku.OnRequestPermissionResultListener listener) {
        try {
            Shizuku.addRequestPermissionResultListener(listener);
            Shizuku.requestPermission(REQ_PERMISSION);
        } catch (Throwable t) {
            LogCollector.e(TAG, "请求 Shizuku 授权失败", t);
        }
    }

    public static Result exec(String command) {
        final StringBuilder out = new StringBuilder();
        final StringBuilder err = new StringBuilder();
        try {
            java.lang.reflect.Method m = Shizuku.class.getDeclaredMethod(
                    "newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            ShizukuRemoteProcess proc = (ShizukuRemoteProcess) m.invoke(null,
                    new String[]{"sh", "-c", command}, null, null);
            Thread tOut = new Thread(() -> readAll(proc.getInputStream(), out));
            Thread tErr = new Thread(() -> readAll(proc.getErrorStream(), err));
            tOut.start();
            tErr.start();
            int code = proc.waitFor();
            tOut.join(5000);
            tErr.join(5000);
            return new Result(code, out.toString(), err.toString());
        } catch (Throwable t) {
            return new Result(-1, "", t.toString());
        }
    }

    private static void readAll(java.io.InputStream in, StringBuilder sb) {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        } catch (Throwable ignored) {
        }
    }

    /** 解析 pm list users 中由本应用创建的 NRC- 前缀用户。 */
    public static List<UserProfile> listProfiles() {
        List<UserProfile> result = new ArrayList<>();
        Result r = exec("pm list users");
        Pattern p = Pattern.compile("UserInfo\\{(\\d+):([^:}]+):");
        for (String line : r.out.split("\\n")) {
            Matcher m = p.matcher(line);
            if (m.find()) {
                int id = Integer.parseInt(m.group(1));
                String name = m.group(2);
                if (id != 0 && name.startsWith(PROFILE_PREFIX)) {
                    result.add(new UserProfile(id, name.substring(PROFILE_PREFIX.length())));
                }
            }
        }
        return result;
    }

    public static final class UserProfile {
        public final int id;
        public final String label;

        UserProfile(int id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    /** 创建托管工作资料；若设备不支持则退化为普通第二用户。 */
    public static int createProfile(String label) {
        String safe = label.replaceAll("[^\\w\\u4e00-\\u9fa5-]", "_");
        String name = PROFILE_PREFIX + safe;
        Result r = exec("pm create-user --profileOf 0 --managed \"" + name + "\"");
        Integer id = parseCreatedUserId(r.out);
        if (id == null) {
            r = exec("pm create-user \"" + name + "\"");
            id = parseCreatedUserId(r.out);
            if (id != null) {
                exec("am start-user " + id);
            }
        }
        if (id == null) {
            LogCollector.w(TAG, "创建用户失败: " + r.out + " / " + r.err);
            return -1;
        }
        LogCollector.i(TAG, "已创建系统分身空间: " + id + " (" + name + ")");
        return id;
    }

    private static Integer parseCreatedUserId(String text) {
        Matcher m = Pattern.compile("(?:Success created user:\\s*|UserInfo\\{)(\\d+)").matcher(text);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    public static Result installExisting(String pkg, int userId) {
        return exec("pm install-existing --user " + userId + " " + pkg);
    }

    public static Result launch(int userId, String pkg) {
        return exec("am start --user " + userId
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + pkg);
    }

    public static Result uninstall(String pkg, int userId) {
        return exec("pm uninstall --user " + userId + " " + pkg);
    }

    public static Result removeProfile(int userId) {
        if (userId == 0) return new Result(-1, "", "禁止删除主用户");
        return exec("pm remove-user " + userId);
    }

    public static boolean pinShortcut(Context ctx, int userId, String pkg, String label) {
        try {
            Intent intent = new Intent(ctx, MainActivity.class);
            intent.setAction(MainActivity.ACTION_LAUNCH_USER_CLONE);
            intent.putExtra(MainActivity.EXTRA_USER_ID, userId);
            intent.putExtra(MainActivity.EXTRA_USER_PKG, pkg);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

            ShortcutInfoCompat shortcut = new ShortcutInfoCompat.Builder(ctx, "nrc_" + userId + "_" + pkg)
                    .setShortLabel(label)
                    .setLongLabel(label + " (分身)")
                    .setIcon(IconCompat.createWithResource(ctx, android.R.drawable.sym_def_app_icon))
                    .setIntent(intent)
                    .build();
            return ShortcutManagerCompat.requestPinShortcut(ctx, shortcut, null);
        } catch (Throwable t) {
            LogCollector.e(TAG, "固定桌面快捷方式失败", t);
            return false;
        }
    }
}
