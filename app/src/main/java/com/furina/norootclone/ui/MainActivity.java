package com.furina.norootclone.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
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
import com.furina.norootclone.model.CloneInstance;
import com.furina.norootclone.sandbox.SandboxCore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 宿主主界面：免 root / 免 ADB 的分身实例管理。 */
public class MainActivity extends Activity {
    private static final String TAG = "MainActivity";

    private final List<CloneInstance> instances = new ArrayList<>();
    private InstanceAdapter adapter;
    private TextView emptyHint;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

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

        instances.addAll(CloneManager.load(this));
        refresh();

        // 支持 adb/桌面快捷方式直接启动指定实例：--es launch_id <实例ID>
        launchFromIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        launchFromIntent(intent);
    }

    private void launchFromIntent(Intent intent) {
        if (intent == null) return;
        String launchId = intent.getStringExtra("launch_id");
        if (launchId == null) return;
        for (CloneInstance c : instances) {
            if (launchId.equals(c.id)) {
                launch(c);
                return;
            }
        }
        showError("找不到分身实例", new IllegalStateException("实例 ID: " + launchId));
    }

    private void refresh() {
        emptyHint.setVisibility(instances.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
        updateShortcuts();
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
        Toast.makeText(this, "正在复制 " + target.packageName + " ...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                CloneInstance instance = CloneManager.create(this, target);
                mainHandler.post(() -> {
                    instances.add(instance);
                    CloneManager.save(this, instances);
                    refresh();
                    Toast.makeText(this, "已创建分身: " + instance.label, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                LogCollector.e(TAG, "创建分身失败", e);
                mainHandler.post(() -> showError("创建分身失败", e));
            }
        }).start();
    }

    private void launch(CloneInstance instance) {
        try {
            SandboxCore.launch(this, instance);
        } catch (Throwable t) {
            LogCollector.e(TAG, "启动分身异常", t);
            showError("启动分身失败", t);
        }
    }

    private void showInstanceInfo(CloneInstance instance) {
        String info = "实例 ID: " + instance.id
                + "\n目标包名: " + instance.targetPackage
                + "\n入口 Activity: " + instance.launchActivity
                + "\n独立数据目录: " + instance.getVirtualDataDir(getFilesDir()).getAbsolutePath()
                + "\nAPK 数量: " + (instance.apkPaths == null ? 0 : instance.apkPaths.length);
        new AlertDialog.Builder(this)
                .setTitle(instance.label)
                .setMessage(info)
                .setNeutralButton("添加到桌面", (d, w) -> pinShortcut(instance))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    /** 在桌面创建固定快捷方式，点击后直接启动对应分身（Android 8+ 免 root/免 ADB）。 */
    private void pinShortcut(CloneInstance instance) {
        if (android.os.Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, "需要 Android 8.0 及以上", Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.pm.ShortcutManager sm = getSystemService(
                android.content.pm.ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            Toast.makeText(this, "当前桌面不支持固定快捷方式", Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.pm.ShortcutInfo info = buildShortcut(instance);
        sm.requestPinShortcut(info, null);
        Toast.makeText(this, "已请求在桌面创建 [" + instance.label + "] 分身图标",
                Toast.LENGTH_SHORT).show();
    }

    /** 长按宿主应用图标时展示所有分身入口（动态快捷方式）。 */
    private void updateShortcuts() {
        if (android.os.Build.VERSION.SDK_INT < 25) return;
        android.content.pm.ShortcutManager sm = getSystemService(
                android.content.pm.ShortcutManager.class);
        if (sm == null) return;
        try {
            List<android.content.pm.ShortcutInfo> list = new ArrayList<>();
            int max = sm.getMaxShortcutCountPerActivity();
            for (CloneInstance c : instances) {
                if (list.size() >= max) break;
                list.add(buildShortcut(c));
            }
            sm.setDynamicShortcuts(list);
        } catch (Throwable t) {
            LogCollector.w(TAG, "更新动态快捷方式失败: " + t.getMessage());
        }
    }

    private android.content.pm.ShortcutInfo buildShortcut(CloneInstance instance) {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setAction("com.furina.norootclone.LAUNCH_CLONE");
        intent.putExtra("launch_id", instance.id);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        android.graphics.drawable.Icon icon;
        try {
            android.graphics.drawable.Drawable d = getPackageManager()
                    .getApplicationInfo(instance.targetPackage, 0).loadIcon(getPackageManager());
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                    d.getIntrinsicWidth(), d.getIntrinsicHeight(),
                    android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
            d.setBounds(0, 0, bmp.getWidth(), bmp.getHeight());
            d.draw(canvas);
            icon = android.graphics.drawable.Icon.createWithBitmap(bmp);
        } catch (Throwable t) {
            icon = android.graphics.drawable.Icon.createWithResource(
                    this, android.R.drawable.sym_def_app_icon);
        }
        return new android.content.pm.ShortcutInfo.Builder(this, "clone_" + instance.id)
                .setShortLabel(instance.label)
                .setLongLabel(instance.label + " (分身)")
                .setIcon(icon)
                .setIntent(intent)
                .build();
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
            h.label.setText(item.label + " · #" + item.id);
            h.pkg.setText(item.targetPackage + "\n数据目录: "
                    + item.getVirtualDataDir(getFilesDir()).getAbsolutePath());
            h.launch.setOnClickListener(w -> launch(item));
            h.info.setOnClickListener(w -> showInstanceInfo(item));
            h.delete.setOnClickListener(w -> new AlertDialog.Builder(MainActivity.this)
                    .setTitle("删除分身")
                    .setMessage("确定删除 [" + item.label + "] 及其隔离数据吗？")
                    .setPositiveButton(R.string.delete, (d, which) -> {
                        CloneManager.delete(MainActivity.this, item);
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
