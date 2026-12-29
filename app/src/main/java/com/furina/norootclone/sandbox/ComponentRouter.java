package com.furina.norootclone.sandbox;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;

import com.furina.norootclone.model.CloneInstance;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 目标 APK 进程/组件 → 宿主多进程槽位(:p0..:p3)的确定性映射。
 * 同一目标进程的所有组件始终落在同一宿主槽位进程，保证目标应用内跨组件状态一致。
 */
public final class ComponentRouter {
    public static final int SLOT_COUNT = 4;
    public static final int ACTIVITIES_PER_SLOT = 2;

    public static final String EXTRA_TARGET_COMPONENT = "nrc.target_component";
    public static final String EXTRA_INSTANCE_ID = "nrc.instance_id";
    public static final String EXTRA_SLOT = "nrc.slot";

    private ComponentRouter() {}

    /** 按目标 Manifest 中组件声明顺序分配槽位（默认进程优先为 :p0）。 */
    public static Map<String, Integer> buildProcessSlots(PackageInfo pi) {
        Map<String, Integer> map = new LinkedHashMap<>();
        if (pi == null) return map;
        String defaultProc = pi.packageName;
        if (pi.activities != null) {
            for (ActivityInfo a : pi.activities) add(map, defaultProc, a.processName);
        }
        if (pi.services != null) {
            for (ServiceInfo s : pi.services) add(map, defaultProc, s.processName);
        }
        if (pi.providers != null) {
            for (ProviderInfo p : pi.providers) add(map, defaultProc, p.processName);
        }
            if (pi.receivers != null) {
                for (ActivityInfo r : pi.receivers) add(map, defaultProc, r.processName);
            }
        if (map.size() > SLOT_COUNT) {
            com.furina.norootclone.manager.LogCollector.w(ComponentRouter.class.getSimpleName(),
                    "目标应用独立进程数(" + map.size() + ")超过槽位数(" + SLOT_COUNT
                            + ")，超出部分将折叠到最后一个槽位");
        }
        // 按进程名字典序重新编号，保证跨 ROM/版本的确定性映射
        List<String> sorted = new ArrayList<>(map.keySet());
        Collections.sort(sorted);
        Map<String, Integer> deterministic = new LinkedHashMap<>();
        for (int i = 0; i < sorted.size(); i++) {
            deterministic.put(sorted.get(i), Math.min(i, SLOT_COUNT - 1));
        }
        return deterministic;
    }

    private static void add(Map<String, Integer> map, String defaultProc, String processName) {
        String key = (processName == null || processName.isEmpty()) ? defaultProc : processName;
        if (!map.containsKey(key)) {
            map.put(key, Math.min(map.size(), SLOT_COUNT - 1));
        }
    }

    public static int slotForProcess(PackageInfo pi, String processName) {
        Map<String, Integer> map = buildProcessSlots(pi);
        String defaultProc = pi == null ? "" : pi.packageName;
        String key = (processName == null || processName.isEmpty()) ? defaultProc : processName;
        Integer slot = map.get(key);
        return slot == null ? 0 : slot;
    }

    public static String slotProcessName(Context host, int slot) {
        return host.getPackageName() + ":p" + Math.max(0, Math.min(slot, SLOT_COUNT - 1));
    }

    public static String stubActivityName(int slot, int index) {
        return "com.furina.norootclone.sandbox.StubActivity_p" + slot + "_"
                + (Math.abs(index) % ACTIVITIES_PER_SLOT);
    }

    public static String stubServiceName(int slot) {
        return "com.furina.norootclone.sandbox.StubService_p" + slot;
    }

    public static String stubProviderName(int slot) {
        return "com.furina.norootclone.sandbox.StubProvider_p" + slot;
    }

    public static String stubReceiverName(int slot) {
        return "com.furina.norootclone.sandbox.StubReceiver_p" + slot;
    }

    public static int componentStubIndex(String className) {
        return className == null ? 0 : (className.hashCode() & 0x7fffffff);
    }

    public static String resolveTargetProcess(PackageInfo pi, String componentClass) {
        if (pi == null || componentClass == null) return null;
        if (pi.activities != null) {
            for (ActivityInfo a : pi.activities) {
                if (componentClass.equals(a.name)) return a.processName;
            }
        }
        if (pi.services != null) {
            for (ServiceInfo s : pi.services) {
                if (componentClass.equals(s.name)) return s.processName;
            }
        }
        if (pi.providers != null) {
            for (ProviderInfo p : pi.providers) {
                if (componentClass.equals(p.name)) return p.processName;
            }
        }
        if (pi.receivers != null) {
            for (ActivityInfo r : pi.receivers) {
                if (componentClass.equals(r.name)) return r.processName;
            }
        }
        return null;
    }

    public static ComponentName routeActivity(Context host, CloneInstance instance,
                                              PackageInfo pi, ComponentName target) {
        String cls = target.getClassName();
        int slot = slotForProcess(pi, resolveTargetProcess(pi, cls));
        SlotRuntime.bindSlot(slot, instance);
        return new ComponentName(host.getPackageName(),
                stubActivityName(slot, componentStubIndex(cls)));
    }

    public static ComponentName routeService(Context host, CloneInstance instance,
                                             PackageInfo pi, ComponentName target) {
        String cls = target.getClassName();
        int slot = slotForProcess(pi, resolveTargetProcess(pi, cls));
        SlotRuntime.bindSlot(slot, instance);
        return new ComponentName(host.getPackageName(), stubServiceName(slot));
    }

    public static List<Integer> allSlots(PackageInfo pi) {
        List<Integer> slots = new ArrayList<>(buildProcessSlots(pi).values());
        Collections.sort(slots);
        if (slots.isEmpty()) slots.add(0);
        return slots;
    }
}
