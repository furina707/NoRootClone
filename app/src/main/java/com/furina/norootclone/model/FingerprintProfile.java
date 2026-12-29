package com.furina.norootclone.model;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/**
 * 单个分身实例的虚拟指纹配置。所有字段仅在本进程内生效，不修改系统设置。
 */
public class FingerprintProfile {
    public String androidId = "";
    public String imei = "";
    public String imsi = "";
    public String macAddress = "";
    public String brand = "";
    public String model = "";
    public String manufacturer = "";
    public String device = "";
    public double latitude = 0;
    public double longitude = 0;
    public boolean spoofLocation = false;

    private static final String[] BRANDS = {
            "Google", "Samsung", "Xiaomi", "OPPO", "vivo", "OnePlus", "Pixel"
    };
    private static final String[] MODELS = {
            "Pixel 8 Pro", "Galaxy S24", "Mi 14", "Find X7", "X100 Pro", "OnePlus 12", "Pixel 9"
    };

    public static FingerprintProfile randomFor(String packageName) {
        FingerprintProfile p = new FingerprintProfile();
        p.androidId = randomHex(16);
        p.imei = randomDigits(15);
        p.imsi = "460" + randomDigits(12);
        p.macAddress = randomMac();
        int idx = (int) (Math.random() * BRANDS.length);
        p.brand = BRANDS[idx];
        p.manufacturer = BRANDS[idx];
        p.model = MODELS[idx];
        p.device = p.model.toLowerCase().replaceAll("[^a-z0-9]", "_");
        p.latitude = 31.2304 + (Math.random() - 0.5) * 0.2;
        p.longitude = 121.4737 + (Math.random() - 0.5) * 0.2;
        p.spoofLocation = true;
        return p;
    }

    public static String randomHex(int bytes) {
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (int i = 0; i < bytes * 2; i++) {
            sb.append("0123456789abcdef".charAt((int) (Math.random() * 16)));
        }
        return sb.toString();
    }

    public static String randomDigits(int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.append((char) ('0' + (int) (Math.random() * 10)));
        }
        return sb.toString();
    }

    public static String randomMac() {
        StringBuilder sb = new StringBuilder(17);
        for (int i = 0; i < 6; i++) {
            if (i > 0) sb.append(':');
            int b = (int) (Math.random() * 256);
            if (i == 0) b = (b | 0x02) & 0xFE; // 本地管理、单播地址
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("androidId", androidId);
            o.put("imei", imei);
            o.put("imsi", imsi);
            o.put("macAddress", macAddress);
            o.put("brand", brand);
            o.put("model", model);
            o.put("manufacturer", manufacturer);
            o.put("device", device);
            o.put("latitude", latitude);
            o.put("longitude", longitude);
            o.put("spoofLocation", spoofLocation);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static FingerprintProfile fromJson(JSONObject o) {
        FingerprintProfile p = new FingerprintProfile();
        if (o == null) return p;
        p.androidId = o.optString("androidId", p.androidId);
        p.imei = o.optString("imei", p.imei);
        p.imsi = o.optString("imsi", p.imsi);
        p.macAddress = o.optString("macAddress", p.macAddress);
        p.brand = o.optString("brand", p.brand);
        p.model = o.optString("model", p.model);
        p.manufacturer = o.optString("manufacturer", p.manufacturer);
        p.device = o.optString("device", p.device);
        p.latitude = o.optDouble("latitude", p.latitude);
        p.longitude = o.optDouble("longitude", p.longitude);
        p.spoofLocation = o.optBoolean("spoofLocation", p.spoofLocation);
        return p;
    }

    public static String randomTag() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
