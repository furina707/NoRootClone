package com.furina.norootclone.sandbox;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import com.furina.norootclone.manager.LogCollector;

/** 槽位 ContentProvider 桩：代理目标 APK Provider 的 CRUD/call 与生命周期。 */
public class StubProvider extends ContentProvider {
    private static final String TAG = "StubProvider";
    private ContentProvider target;

    @Override
    public boolean onCreate() {
        Context ctx = getContext();
        if (ctx == null) return false;
        SlotRuntime.ensureSlotInit(ctx);
        // 目标组件信息由 SlotRuntime 在槽位启动时写入当前 ProviderInfo.metaData
        String className = SlotRuntime.getPendingProviderClass(getClass().getName());
        if (className == null) {
            LogCollector.w(TAG, "未找到目标 Provider 映射: " + getClass().getName());
            return false;
        }
        try {
            ClassLoader cl = SandboxCore.getTargetClassLoader();
            if (cl == null) return false;
            java.lang.reflect.Constructor<?> ctor = cl.loadClass(className).getDeclaredConstructor();
            ctor.setAccessible(true);
            target = (ContentProvider) ctor.newInstance();
            SandboxContext sandbox = SandboxCore.createSandboxContext(ctx.getBaseContext());
            if (sandbox == null) return false;
            SandboxCore.attachVirtualApplication(sandbox);
            Reflect.setField(target, ContentProvider.class, "mContext", sandbox);
            Reflect.call(target, "attachInfo",
                    new Class<?>[]{Context.class, android.content.pm.ProviderInfo.class},
                    sandbox, SlotRuntime.buildProviderInfo(sandbox, className));
            Object created = Reflect.call(target, "onCreate", new Class<?>[0]);
            LogCollector.i(TAG, "已代理 Provider: " + className);
            return Boolean.TRUE.equals(created);
        } catch (Throwable t) {
            LogCollector.e(TAG, "代理 Provider 失败: " + className, t);
            return false;
        }
    }

    @Override
    public android.os.ParcelFileDescriptor openFile(Uri uri, String mode)
            throws java.io.FileNotFoundException {
        if (target == null) return super.openFile(uri, mode);
        return target.openFile(uri, mode);
    }

    @Override
    public android.content.res.AssetFileDescriptor openAssetFileDescriptor(Uri uri, String mode)
            throws java.io.FileNotFoundException {
        if (target == null) return super.openAssetFileDescriptor(uri, mode);
        return target.openAssetFileDescriptor(uri, mode);
    }

    @Override
    public java.io.InputStream openInputStream(Uri uri) {
        if (target == null) return super.openInputStream(uri);
        return target.openInputStream(uri);
    }

    @Override
    public java.io.OutputStream openOutputStream(Uri uri) {
        if (target == null) return super.openOutputStream(uri);
        return target.openOutputStream(uri);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (target != null) target.onConfigurationChanged(newConfig);
    }

    @Override
    public void shutdown() {
        if (target != null) target.shutdown();
        super.shutdown();
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        try {
            return target == null ? null : target.query(uri, projection, selection, selectionArgs, sortOrder);
        } catch (Throwable t) {
            LogCollector.e(TAG, "Provider query 失败", t);
            return null;
        }
    }

    @Override
    public String getType(Uri uri) {
        return target == null ? null : target.getType(uri);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        try {
            return target == null ? null : target.insert(uri, values);
        } catch (Throwable t) {
            LogCollector.e(TAG, "Provider insert 失败", t);
            return null;
        }
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        try {
            return target == null ? 0 : target.delete(uri, selection, selectionArgs);
        } catch (Throwable t) {
            LogCollector.e(TAG, "Provider delete 失败", t);
            return 0;
        }
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        try {
            return target == null ? 0 : target.update(uri, values, selection, selectionArgs);
        } catch (Throwable t) {
            LogCollector.e(TAG, "Provider update 失败", t);
            return 0;
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        try {
            return target == null ? null : target.call(method, arg, extras);
        } catch (Throwable t) {
            LogCollector.e(TAG, "Provider call 失败", t);
            return null;
        }
    }
}
