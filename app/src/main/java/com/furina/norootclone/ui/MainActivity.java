package com.furina.norootclone.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.furina.norootclone.R;
import com.furina.norootclone.manager.CloneManager;
import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.manager.MultiUserManager;
import com.furina.norootclone.model.CloneInstance;
import com.furina.norootclone.sandbox.SandboxCore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 宿主主界面：Android 11+ 优先系统多用户（Shizuku），低版本自动回退纯 Java 沙箱。 */
public class MainActivity extends Activity {
    private static final String TAG = "MainActivity";
    public static final String ACTION_LAUNCH_USER_CLONE = "com.furina.norootclone.LAUNCH_USER_CLONE";
    public static final String EXTRA_USER_ID = "nrc.user_id";
    public static final String EXTRA_USER_PKG = "nrc.user_pkg";

    private final List<CloneInstance> instances = new ArrayList<>();
    private InstanceAdapter adapter;
    private TextView emptyHint;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean userMode = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        emptyHint = findViewById(R.id.tv_empty);
        ListView list = findViewById(R.id.lv_instances);
        adapter = new InstanceAdapter();
        list.setAdapter(adapter);

        findViewById(R.id.btn_add).setOnClickListener(v -> showAppPicker());
        findViewById(R.id.btn_logs).setOnClickListener(v -> showLogs());

        userMode = MultiUserManager.isReady();
        LogCollector.i(TAG, "运行模式=" + (userMode ? "Shizuku 系统多用户" : "纯 Java 进程内沙箱"));

        instances.addAll(CloneManager.load(this));
        refresh();

        if (ACTION_LAUNCH_USER_CLONE.equals(getIntent().getAction())) {
            int uid = getIntent().getIntExtra(EXTRA_USER_ID, -1);
            String pkg = getIntent().getStringExtra(EXTRA_USER_PKG);
            if (uid >= 0 && pkg != null) {
                launchUserClone(uid, pkg);
            }
        } else if (MultiUserManager.isSupported() && MultiUserManager.isInstalled()
                && !MultiUserManager.isGranted()) {
            showShizukuGrantDialog();
        }
    }

    private void refresh() {
        emptyHint.setVisibility(instances.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void showShizukuGrantDialog() {
        new AlertDialog.Builder(this)
                .setTitle("启用免 ADB 系统分身")
                .setMessage("检测到 Shizuku。授权后可在 Android 11+ 上用系统多用户运行闲鱼等重型应用，无需 root 和电脑。未授权则继续使用进程内沙箱。")
                .setPositiveButton("授权 Shizuku", (d, w) -> MultiUserManager.requestPermission(
                        (requestCode, grantResult) -> {
                            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                                userMode = true;
                                Toast.makeText(this, "已启用系统多用户模式", Toast.LENGTH_SHORT).show();
                            }
                        }))
                .setNegativeButton("使用沙箱模式", null)
                .show();
    }

    private void showAppPicker() {
        List<ApplicationInfo> apps = CloneManager.installedApps(this);
        apps.sort(Comparator.comparing(a -> String.valueOf(a.loadLabel(getPackageManager()))));
        String[] labels = new String[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            labels[i] = apps.get(i).loadLabel(getPackageManager())
                    + "  (" + apps.get(i).packageName + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.select_app)
                .setItems(labels, (dialog, which) -> createCloneInBackground(apps.get(which)))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void createCloneInBackground(ApplicationInfo target) {
        Toast.makeText(this, "正在创建 " + target.packageName + " 分身...", Toast.LENGTH_SHORT).show();
        final boolean useUser = userMode;
        new Thread(() -> {
            try {
                CloneInstance instance;
                if (useUser) {
                    instance = createUserClone(target);
                } else {
                    instance = CloneManager.create(this, target);
                }
                mainHandler.post(() -> {
                    instances.add(instance);
                    CloneManager.save(this, instances);
                    refresh();
                    if (useUser) {
                        MultiUserManager.pinShortcut(this, instance.userId,
                                instance.targetPackage, instance.label);
                    }
                    Toast.makeText(this, "已创建分身: " + instance.label, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                LogCollector.e(TAG, "创建分身失败", e);
                mainHandler.post(() -> showError("创建分身失败", e));
            }
        }).start();
    }

    private CloneInstance createUserClone(ApplicationInfo target) {
        int profileId = ensureManagedProfile();
        if (profileId < 0) {
            throw new IllegalStateException("无法创建系统分身空间，请检查 Shizuku 授权或设备多用户限制");
        }
        MultiUserManager.Result res = MultiUserManager.installExisting(target.packageName, profileId);
        LogCollector.i(TAG, "install-existing: " + res.out + " " + res.err);
        if (!res.ok() && !res.out.contains("installed") && !res.out.contains("already")) {
            throw new IllegalStateException("安装到分身空间失败: " + res.out + " " + res.err);
        }
        CloneInstance c = new CloneInstance();
        c.id = "u" + profileId + "_" + java.util.UUID.randomUUID().toString().substring(0, 6);
        c.label = target.loadLabel(getPackageManager()).toString();
        c.targetPackage = target.packageName;
        c.launchActivity = CloneManager.resolveLaunchActivity(this, target.packageName);
        c.mode = CloneInstance.MODE_USER;
        c.userId = profileId;
        c.apkPaths = new String[0];
        return c;
    }

    private static int cachedProfileId = -1;

    private int ensureManagedProfile() {
        if (cachedProfileId >= 0) return cachedProfileId;
        List<MultiUserManager.UserProfile> profiles = MultiUserManager.listProfiles();
        if (!profiles.isEmpty()) {
            cachedProfileId = profiles.get(0).id;
            return cachedProfileId;
        }
        cachedProfileId = MultiUserManager.createProfile("Space");
        return cachedProfileId;
    }

    private void launch(CloneInstance instance) {
        if (CloneInstance.MODE_USER.equals(instance.mode) && instance.userId >= 0) {
            launchUserClone(instance.userId, instance.targetPackage);
            return;
        }
        try {
            SandboxCore.launch(this, instance);
        } catch (Throwable t) {
            LogCollector.e(TAG, "启动分身异常", t);
            showError("启动分身失败", t);
        }
    }

    private void launchUserClone(int userId, String pkg) {
        if (!MultiUserManager.isReady()) {
            showError("需要 Shizuku 授权", new IllegalStateException("系统多用户模式需要 Shizuku 授权"));
            return;
        }
        new Thread(() -> {
            MultiUserManager.Result r = MultiUserManager.launch(userId, pkg);
            LogCollector.i(TAG, "am start --user " + userId + ": " + r.out + " " + r.err);
            if (!r.ok()) {
                mainHandler.post(() -> showError("启动失败", new IllegalStateException(r.out + " " + r.err)));
            }
        }).start();
    }

    private void showInstanceInfo(CloneInstance instance) {
        String info = "实例 ID: " + instance.id
                + "\n模式: " + (CloneInstance.MODE_USER.equals(instance.mode)
                ? "系统多用户 (Shizuku, user " + instance.userId + ")" : "纯 Java 进程内沙箱")
                + "\n目标包名: " + instance.targetPackage
                + "\n入口 Activity: " + instance.launchActivity
                + (CloneInstance.MODE_USER.equals(instance.mode) ? ""
                : "\n独立数据目录: " + instance.getVirtualDataDir(getFilesDir()).getAbsolutePath());
        new AlertDialog.Builder(this)
                .setTitle(instance.label)
                .setMessage(info)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void showLogs() {
        ScrollView scroll = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(LogCollector.dump());
        tv.setTextSize(12);
        tv.setPadding(16, 16, 16, 16);
        scroll.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("诊断日志")
                .setView(scroll)
                .setPositiveButton("清空", (d, w) -> LogCollector.clear())
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showError(String title, Throwable t) {
        String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg + "\n\n可点击「日志」查看详细诊断信息。")
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private class InstanceAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return instances.size();
        }

        @Override
        public Object getItem(int position) {
            return instances.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            ViewHolder h;
            if (v == null) {
                v = LayoutInflater.from(MainActivity.this)
                        .inflate(R.layout.item_instance, parent, false);
                h = new ViewHolder(v);
                v.setTag(h);
            } else {
                h = (ViewHolder) v.getTag();
            }
            CloneInstance item = instances.get(position);
            boolean isUser = CloneInstance.MODE_USER.equals(item.mode);
            String modeTag = isUser ? " [系统空间]" : " [沙箱]";
            h.label.setText(item.label + " · #" + item.id + modeTag);
            h.pkg.setText(item.targetPackage + (isUser
                    ? "\n用户 ID: " + item.userId
                    : "\n数据目录: " + item.getVirtualDataDir(getFilesDir()).getAbsolutePath()));
            h.launch.setOnClickListener(w -> launch(item));
            h.info.setOnClickListener(w -> showInstanceInfo(item));
            h.delete.setOnClickListener(w -> new AlertDialog.Builder(MainActivity.this)
                    .setTitle("删除分身")
                    .setMessage("确定删除 [" + item.label + "] 及其隔离数据吗？")
                    .setPositiveButton(R.string.delete, (d, which) -> {
                        if (isUser) {
                            MultiUserManager.uninstall(item.targetPackage, item.userId);
                        } else {
                            CloneManager.delete(MainActivity.this, item);
                        }
                        instances.remove(item);
                        CloneManager.save(MainActivity.this, instances);
                        refresh();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show());
            return v;
        }
    }

    private static class ViewHolder {
        final TextView label;
        final TextView pkg;
        final Button launch;
        final Button info;
        final Button delete;

        ViewHolder(View v) {
            label = v.findViewById(R.id.tv_label);
            pkg = v.findViewById(R.id.tv_package);
            launch = v.findViewById(R.id.btn_launch);
            info = v.findViewById(R.id.btn_info);
            delete = v.findViewById(R.id.btn_delete);
        }
    }
}
