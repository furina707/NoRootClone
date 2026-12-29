package com.furina.norootclone.sandbox;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabase.CursorFactory;
import android.os.Environment;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.CloneInstance;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 将目标应用所有 Context 级文件路径重定向到分身私有目录，
 * 使 SharedPreferences / 数据库 / 文件与主应用及其他分身完全隔离。
 */
public class SandboxContext extends ContextWrapper {
    private static final String TAG = "SandboxContext";
    private static final Map<String, Map<BroadcastReceiver, IntentFilter>> LOCAL_RECEIVERS =
            new LinkedHashMap<>();

    private final String targetPackage;
    private final ApplicationInfo targetAppInfo;
    private final Resources targetResources;
    private final ClassLoader targetClassLoader;
    private final File virtualDataDir;
    private final File virtualExternalDir;

    public SandboxContext(Context base,
                          String targetPackage,
                          ApplicationInfo targetAppInfo,
                          Resources targetResources,
                          ClassLoader targetClassLoader,
                          File virtualDataDir,
                          File virtualExternalDir) {
        super(base);
        this.targetPackage = targetPackage;
        this.targetAppInfo = targetAppInfo;
        this.targetResources = targetResources;
        this.targetClassLoader = targetClassLoader;
        this.virtualDataDir = virtualDataDir;
        this.virtualExternalDir = virtualExternalDir;
        ensure(virtualDataDir);
        ensure(new File(virtualDataDir, "files"));
        ensure(new File(virtualDataDir, "cache"));
        ensure(new File(virtualDataDir, "databases"));
        ensure(new File(virtualDataDir, "shared_prefs"));
        ensure(virtualExternalDir);
    }

    @Override
    public String getPackageName() {
        return targetPackage;
    }

    @Override
    public ApplicationInfo getApplicationInfo() {
        return targetAppInfo != null ? targetAppInfo : super.getApplicationInfo();
    }

    @Override
    public Resources getResources() {
        return targetResources != null ? targetResources : super.getResources();
    }

    @Override
    public AssetManager getAssets() {
        return targetResources != null ? targetResources.getAssets() : super.getAssets();
    }

    @Override
    public ClassLoader getClassLoader() {
        return targetClassLoader != null ? targetClassLoader : super.getClassLoader();
    }

    @Override
    public Object getSystemService(String name) {
        Object service = super.getSystemService(name);
        if (Context.LAYOUT_INFLATER_SERVICE.equals(name)
                && service instanceof android.view.LayoutInflater) {
            // 让 LayoutInflater 使用 SandboxContext（目标 APK 的资源表与主题）解析布局
            return ((android.view.LayoutInflater) service).cloneInContext(this);
        }
        return service;
    }

    @Override
    public Context getApplicationContext() {
        Context app = SandboxCore.getVirtualApplication();
        return app != null ? app : this;
    }

    @Override
    public File getDataDir() {
        return virtualDataDir;
    }

    @Override
    public File getFilesDir() {
        return ensure(new File(virtualDataDir, "files"));
    }

    @Override
    public File getCacheDir() {
        return ensure(new File(virtualDataDir, "cache"));
    }

    @Override
    public File getDir(String name, int mode) {
        return ensure(new File(virtualDataDir, "app_" + name));
    }

    @Override
    public File getDatabasePath(String name) {
        return new File(ensure(new File(virtualDataDir, "databases")), name);
    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        File prefs = ensure(new File(virtualDataDir, "shared_prefs"));
        return XmlSharedPreferences.get(new File(prefs, name + ".xml"), mode);
    }

    @Override
    public FileOutputStream openFileOutput(String name, int mode) throws FileNotFoundException {
        return new FileOutputStream(new File(getFilesDir(), name), (mode & Context.MODE_APPEND) != 0);
    }

    @Override
    public FileInputStream openFileInput(String name) throws FileNotFoundException {
        return new FileInputStream(new File(getFilesDir(), name));
    }

    @Override
    public SQLiteDatabase openOrCreateDatabase(String name, int mode, CursorFactory factory) {
        return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory);
    }

    @Override
    public SQLiteDatabase openOrCreateDatabase(String name, int mode,
                                               CursorFactory factory,
                                               android.database.DatabaseErrorHandler errorHandler) {
        return SQLiteDatabase.openDatabase(
                getDatabasePath(name).getAbsolutePath(), factory,
                SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.OPEN_READWRITE, errorHandler);
    }

    @Override
    public boolean deleteFile(String name) {
        return new File(getFilesDir(), name).delete();
    }

    @Override
    public String[] fileList() {
        String[] list = getFilesDir().list();
        return list == null ? new String[0] : list;
    }

    @Override
    public File getExternalFilesDir(String type) {
        File root = type == null ? virtualExternalDir : new File(virtualExternalDir, type);
        return ensure(root);
    }

    @Override
    public File getExternalCacheDir() {
        return ensure(new File(virtualExternalDir, "cache"));
    }

    @Override
    public File[] getExternalFilesDirs(String type) {
        return new File[]{getExternalFilesDir(type)};
    }

    @Override
    public File[] getExternalCacheDirs() {
        return new File[]{getExternalCacheDir()};
    }

    public String getExternalStorageState() {
        return Environment.MEDIA_MOUNTED;
    }

    // ---- 四大组件路由：Service / Broadcast ----

    private Intent routeServiceIntent(Intent service) {
        CloneInstance instance = SandboxCore.getCurrentInstance();
        if (service == null || instance == null) return service;
        ComponentName cn = service.getComponent();
        String pkg = cn != null ? cn.getPackageName() : service.getPackage();
        if (!instance.targetPackage.equals(pkg)) return service;
        String cls = cn != null ? cn.getClassName() : null;
        if (cls == null) return service;
        ComponentName stub = ComponentRouter.routeService(this, instance,
                SandboxCore.getTargetPackageInfo(), new ComponentName(pkg, cls));
        service.setComponent(stub);
        service.setPackage(null);
        service.putExtra(ComponentRouter.EXTRA_TARGET_COMPONENT, pkg + "/" + cls);
        service.putExtra(ComponentRouter.EXTRA_INSTANCE_ID, instance.id);
        return service;
    }

    @Override
    public ComponentName startService(Intent service) {
        return super.startService(routeServiceIntent(service));
    }

    @Override
    public boolean stopService(Intent service) {
        return super.stopService(routeServiceIntent(service));
    }

    @Override
    public boolean bindService(Intent service, ServiceConnection conn, int flags) {
        return super.bindService(routeServiceIntent(service), conn, flags);
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter) {
        if (receiver != null && filter != null && targetPackage != null) {
            String key = broadcastKey();
            synchronized (LOCAL_RECEIVERS) {
                LOCAL_RECEIVERS.computeIfAbsent(key, k -> new LinkedHashMap<>())
                        .put(receiver, filter);
            }
        }
        // 不调用 super.registerReceiver：目标接收器未在系统注册，且避免本地总线双重投递
        return null;
    }

    @Override
    public void unregisterReceiver(BroadcastReceiver receiver) {
        if (receiver != null && targetPackage != null) {
            synchronized (LOCAL_RECEIVERS) {
                Map<BroadcastReceiver, IntentFilter> map = LOCAL_RECEIVERS.get(broadcastKey());
                if (map != null) map.remove(receiver);
            }
        }
    }

    private static String broadcastKey() {
        CloneInstance inst = SandboxCore.getCurrentInstance();
        return inst == null ? "default" : inst.id;
    }

    private void deliverLocalBroadcast(Intent intent) {
        if (intent == null || targetPackage == null) return;
        List<BroadcastReceiver> matched = new ArrayList<>();
        synchronized (LOCAL_RECEIVERS) {
            Map<BroadcastReceiver, IntentFilter> map = LOCAL_RECEIVERS.get(broadcastKey());
            if (map != null) {
                for (Map.Entry<BroadcastReceiver, IntentFilter> e : map.entrySet()) {
                    if (e.getValue().matchAction(intent.getAction())) {
                        matched.add(e.getKey());
                    }
                }
            }
        }
        for (BroadcastReceiver r : matched) {
            try {
                r.onReceive(this, intent);
            } catch (Throwable t) {
                LogCollector.w(TAG, "本地广播分发失败: " + t.getMessage());
            }
        }
    }

    @Override
    public void sendBroadcast(Intent intent) {
        deliverLocalBroadcast(intent);
        super.sendBroadcast(intent);
    }

    @Override
    public void sendBroadcast(Intent intent, String receiverPermission) {
        deliverLocalBroadcast(intent);
        super.sendBroadcast(intent, receiverPermission);
    }

    private static File ensure(File dir) {
        if (!dir.exists() && !dir.mkdirs()) {
            LogCollector.w(TAG, "无法创建隔离目录: " + dir);
        }
        return dir;
    }

    /** 避免直接依赖 FileInputStream 别名的占位类型，实际使用父类实现 */
}
