package com.furina.norootclone.sandbox;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.location.Location;
import android.net.wifi.WifiInfo;
import android.os.IBinder;

import com.furina.norootclone.manager.LogCollector;
import com.furina.norootclone.model.FingerprintProfile;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;

/**
 * 在宿主进程内替换 ServiceManager.sCache 中的 Binder 缓存，
 * 以动态代理实现 Android ID / IMEI / IMSI / MAC / GPS / PackageInfo 的隔离与伪造。
 * 全过程无需 root、无需 Xposed、无需修改系统分区。
 */
public final class ServiceManagerProxy {
    private static final String TAG = "ServiceManagerProxy";
    private static final Object NULL_RESULT = new Object();
    private static boolean installed = false;

    private interface Handler {
        Object handle(String method, Object[] args, Object realService) throws Throwable;
    }

    private ServiceManagerProxy() {}

    public static void install(final String targetPackage,
                               final FingerprintProfile profile,
                               final PackageInfo targetPackageInfo,
                               final String virtualDataDir) {
        if (installed) return;
        installed = true;

        installSettings(profile);
        installTelephony(profile);
        installWifi(profile);
        installLocation(profile);
        installPackage(targetPackage, targetPackageInfo, virtualDataDir);
    }

    private static void installSettings(final FingerprintProfile p) {
        wrap("settings", new String[]{"android.os.ISettings"}, (method, args, real) -> {
            if ("getString".equals(method) || "getStringForUser".equals(method)) {
                for (Object arg : args) {
                    if (!(arg instanceof String)) continue;
                    String key = (String) arg;
                    if ("android_id".equals(key) || "android_id_hash".equals(key)) {
                        return p.androidId;
                    }
                    if ("bluetooth_address".equals(key) || "wifi_mac_address".equals(key)) {
                        return p.macAddress;
                    }
                }
            }
            return delegate(real, method, args);
        });
    }

    private static void installTelephony(final FingerprintProfile p) {
        wrap("telephony",
                new String[]{
                        "com.android.internal.telephony.ITelephony",
                        "android.os.ITelephony"
                }, (method, args, real) -> {
                    switch (method) {
                        case "getDeviceId":
                        case "getDeviceIdWithFeature":
                        case "getImei":
                        case "getImeiForSlot":
                        case "getMeid":
                        case "getMeidForSlot":
                            return p.imei;
                        case "getSubscriberId":
                        case "getSubscriberIdForSlot":
                        case "getImsi":
                            return p.imsi;
                        default:
                            return delegate(real, method, args);
                    }
                });
    }

    private static void installWifi(final FingerprintProfile p) {
        wrap("wifi",
                new String[]{"android.os.IWifiManager", "android.net.wifi.IWifiManager"},
                (method, args, real) -> {
                    if ("getMacAddress".equals(method)) return p.macAddress;
                    Object result = delegate(real, method, args);
                    if (result instanceof WifiInfo) {
                        try {
                            Field f = WifiInfo.class.getDeclaredField("mMacAddress");
                            f.setAccessible(true);
                            f.set(result, p.macAddress);
                        } catch (Throwable t) {
                            LogCollector.w(TAG, "覆写 WifiInfo MAC 失败: " + t.getMessage());
                        }
                    }
                    return result;
                });
    }

    private static void installLocation(final FingerprintProfile p) {
        wrap("location", new String[]{"android.location.ILocationManager"},
                (method, args, real) -> {
                    Object result = delegate(real, method, args);
                    if (p.spoofLocation && result instanceof Location) {
                        Location loc = (Location) result;
                        loc.setLatitude(p.latitude);
                        loc.setLongitude(p.longitude);
                    }
                    return result;
                });
    }

    private static void installPackage(final String targetPackage,
                                       final PackageInfo info,
                                       final String virtualDataDir) {
        wrap("package", new String[]{"android.content.pm.IPackageManager"},
                (method, args, real) -> {
                    if (info != null && args != null && args.length > 0) {
                        if (targetPackage.equals(args[0])) {
                            switch (method) {
                                case "getPackageInfo":
                                case "getPackageInfoNoCheck":
                                    return copyPackageInfo(info, virtualDataDir);
                                case "getApplicationInfo":
                                    return copyApplicationInfo(info.applicationInfo,
                                            virtualDataDir, info.packageName);
                                default:
                                    break;
                            }
                        }
                    }
                    return delegate(real, method, args);
                });
    }

    private static PackageInfo copyPackageInfo(PackageInfo src, String dataDir) {
        PackageInfo copy = new PackageInfo();
        copy.packageName = src.packageName;
        copy.versionName = src.versionName;
        copy.versionCode = src.versionCode;
        copy.activities = src.activities;
        copy.services = src.services;
        copy.receivers = src.receivers;
        copy.providers = src.providers;
        copy.applicationInfo = copyApplicationInfo(src.applicationInfo, dataDir, src.packageName);
        return copy;
    }

    private static ApplicationInfo copyApplicationInfo(ApplicationInfo src,
                                                        String dataDir,
                                                        String packageName) {
        ApplicationInfo ai = src != null ? new ApplicationInfo(src) : new ApplicationInfo();
        ai.packageName = packageName;
        if (SandboxCore.getBaseApk() != null) {
            ai.sourceDir = SandboxCore.getBaseApk();
            ai.publicSourceDir = SandboxCore.getBaseApk();
            ai.splitSourceDirs = SandboxCore.getSplitApks();
        }
        ai.dataDir = dataDir;
        ai.uid = android.os.Process.myUid();
        ai.enabled = true;
        return ai;
    }

    private static Object delegate(Object real, String methodName, Object[] args) throws Throwable {
        if (real == null) return NULL_RESULT;
        try {
            for (Method m : real.getClass().getMethods()) {
                if (!m.getName().equals(methodName)) continue;
                if (m.getParameterCount() != args.length) continue;
                try {
                    return m.invoke(real, args);
                } catch (IllegalArgumentException ignored) {
                    // 尝试下一个重载
                }
            }
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
        LogCollector.w(TAG, "未找到可委派的系统服务方法: " + methodName);
        return NULL_RESULT;
    }

    @SuppressWarnings("unchecked")
    private static boolean wrap(String serviceName, String[] descriptors, Handler handler) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Field sCacheField = sm.getDeclaredField("sCache");
            sCacheField.setAccessible(true);
            Map<String, IBinder> sCache = (Map<String, IBinder>) sCacheField.get(null);
            if (sCache == null) {
                LogCollector.w(TAG, "ServiceManager.sCache 为空，跳过 " + serviceName);
                return false;
            }

            IBinder raw = sCache.get(serviceName);
            if (raw == null) raw = getServiceReflect(serviceName);
            if (raw == null) {
                LogCollector.w(TAG, "无法获取系统服务: " + serviceName);
                return false;
            }
            final IBinder rawBinder = raw;

            Class<?> iface = null;
            for (String name : descriptors) {
                try {
                    iface = Class.forName(name);
                    break;
                } catch (ClassNotFoundException ignored) {
                }
            }
            final Class<?> aidlInterface = iface;
            final Object realService = asInterface(iface, rawBinder);

            IBinder proxy = (IBinder) Proxy.newProxyInstance(
                    IBinder.class.getClassLoader(),
                    new Class<?>[]{IBinder.class},
                    (p, method, args) -> {
                        if ("queryLocalInterface".equals(method.getName())) {
                            String descriptor = args != null && args.length > 0
                                    ? (String) args[0] : null;
                            if (aidlInterface != null && matchesDescriptor(aidlInterface, descriptor)) {
                                return Proxy.newProxyInstance(
                                        aidlInterface.getClassLoader(),
                                        new Class<?>[]{aidlInterface},
                                        (ip, im, iargs) -> {
                                            Object r = handler.handle(
                                                    im.getName(),
                                                    iargs == null ? new Object[0] : iargs,
                                                    realService);
                                            return r == NULL_RESULT ? null : r;
                                        });
                            }
                            return null;
                        }
                        return method.invoke(rawBinder, args);
                    });

            sCache.put(serviceName, proxy);
            LogCollector.i(TAG, "已挂载 Binder 代理: " + serviceName
                    + (aidlInterface == null ? " (未知 AIDL 接口)" : " -> " + aidlInterface.getName()));
            return true;
        } catch (Throwable t) {
            LogCollector.e(TAG, "挂载 Binder 代理失败: " + serviceName, t);
            return false;
        }
    }

    private static boolean matchesDescriptor(Class<?> iface, String descriptor) {
        if (descriptor == null) return true;
        try {
            Field d = iface.getField("DESCRIPTOR");
            return descriptor.equals(d.get(null));
        } catch (Throwable t) {
            return true;
        }
    }

    private static IBinder getServiceReflect(String name) {
        try {
            return (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, name);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object asInterface(Class<?> iface, IBinder raw) {
        if (iface == null) return null;
        try {
            Class<?> stub = Class.forName(iface.getName() + "$Stub");
            return stub.getMethod("asInterface", IBinder.class).invoke(null, raw);
        } catch (Throwable ignored) {
            try {
                return iface.getMethod("asInterface", IBinder.class).invoke(null, raw);
            } catch (Throwable t) {
                LogCollector.w(TAG, "无法构造真实服务代理: " + iface.getName());
                return null;
            }
        }
    }
}
