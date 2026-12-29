package com.furina.norootclone.model;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

/**
 * 一个分身实例：对应宿主私有目录下的一份目标 APK 副本与独立数据空间。
 */
public class CloneInstance {
    public static final String MODE_SANDBOX = "sandbox";
    public static final String MODE_USER = "user";

    public String id;
    public String label;
    public String targetPackage;
    public String launchActivity;
    public String apkDir;
    public String[] apkPaths;
    public String mode = MODE_SANDBOX;
    public int userId = -1;

    public File getVirtualDataDir(File hostFilesDir) {
        return new File(hostFilesDir, "virtual/users/" + id + "/" + targetPackage);
    }

    public File getVirtualExternalDir(File hostExternalFilesDir) {
        return new File(hostExternalFilesDir, "virtual/users/" + id + "/Android/data/" + targetPackage);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("label", label);
            o.put("targetPackage", targetPackage);
            o.put("launchActivity", launchActivity);
            o.put("apkDir", apkDir);
            org.json.JSONArray arr = new org.json.JSONArray();
            if (apkPaths != null) {
                for (String p : apkPaths) arr.put(p);
            }
            o.put("apkPaths", arr);
            o.put("mode", mode);
            o.put("userId", userId);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static CloneInstance fromJson(JSONObject o) {
        CloneInstance c = new CloneInstance();
        c.id = o.optString("id");
        c.label = o.optString("label");
        c.targetPackage = o.optString("targetPackage");
        c.launchActivity = o.optString("launchActivity");
        c.apkDir = o.optString("apkDir");
        org.json.JSONArray arr = o.optJSONArray("apkPaths");
        if (arr != null) {
            c.apkPaths = new String[arr.length()];
            for (int i = 0; i < arr.length(); i++) c.apkPaths[i] = arr.optString(i);
        } else {
            c.apkPaths = new String[0];
        }
        c.mode = o.optString("mode", MODE_SANDBOX);
        c.userId = o.optInt("userId", -1);
        return c;
    }
}
