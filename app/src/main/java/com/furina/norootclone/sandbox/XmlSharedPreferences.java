package com.furina.norootclone.sandbox;

import android.content.SharedPreferences;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlSerializer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 基于隔离目录中 XML 文件的 SharedPreferences 实现，
 * 不依赖系统 ContextImpl 的固定数据目录。
 */
public class XmlSharedPreferences implements SharedPreferences {
    private final File file;
    private final Object lock = new Object();
    private final Map<String, Object> values = new HashMap<>();

    public XmlSharedPreferences(File file, int mode) {
        this.file = file;
        load();
    }

    @SuppressWarnings("unchecked")
    private void load() {
        synchronized (lock) {
            values.clear();
            if (!file.exists()) return;
            try (FileInputStream in = new FileInputStream(file)) {
                XmlPullParser parser = Xml.newPullParser();
                parser.setInput(in, "UTF-8");
                int type;
                String name = null;
                while ((type = parser.next()) != XmlPullParser.END_DOCUMENT) {
                    if (type == XmlPullParser.START_TAG && "string".equals(parser.getName())) {
                        name = parser.getAttributeValue(null, "name");
                        values.put(name, parser.nextText());
                    } else if (type == XmlPullParser.START_TAG && "int".equals(parser.getName())) {
                        name = parser.getAttributeValue(null, "name");
                        values.put(name, Integer.parseInt(parser.getAttributeValue(null, "value")));
                    } else if (type == XmlPullParser.START_TAG && "long".equals(parser.getName())) {
                        name = parser.getAttributeValue(null, "name");
                        values.put(name, Long.parseLong(parser.getAttributeValue(null, "value")));
                    } else if (type == XmlPullParser.START_TAG && "float".equals(parser.getName())) {
                        name = parser.getAttributeValue(null, "name");
                        values.put(name, Float.parseFloat(parser.getAttributeValue(null, "value")));
                    } else if (type == XmlPullParser.START_TAG && "boolean".equals(parser.getName())) {
                        name = parser.getAttributeValue(null, "name");
                        values.put(name, Boolean.parseBoolean(parser.getAttributeValue(null, "value")));
                    } else if (type == XmlPullParser.START_TAG && "set".equals(parser.getName())) {
                        name = parser.getAttributeValue(null, "name");
                        Set<String> set = new HashSet<>();
                        while (parser.next() != XmlPullParser.END_TAG) {
                            if (parser.getEventType() == XmlPullParser.START_TAG
                                    && "item".equals(parser.getName())) {
                                set.add(parser.nextText());
                            }
                        }
                        values.put(name, set);
                    }
                }
            } catch (Throwable ignored) {
                // 损坏的 XML 视为空配置
            }
        }
    }

    private void flush() {
        synchronized (lock) {
            try {
                XmlSerializer serializer = Xml.newSerializer();
                try (FileOutputStream out = new FileOutputStream(file)) {
                    serializer.setOutput(out, "UTF-8");
                    serializer.startDocument("UTF-8", true);
                    serializer.startTag(null, "map");
                    for (Map.Entry<String, Object> e : values.entrySet()) {
                        Object v = e.getValue();
                        String tag = null;
                        String attr = null;
                        if (v instanceof String) {
                            tag = "string";
                        } else if (v instanceof Integer) {
                            tag = "int";
                            attr = String.valueOf(v);
                        } else if (v instanceof Long) {
                            tag = "long";
                            attr = String.valueOf(v);
                        } else if (v instanceof Float) {
                            tag = "float";
                            attr = String.valueOf(v);
                        } else if (v instanceof Boolean) {
                            tag = "boolean";
                            attr = String.valueOf(v);
                        }
                        if (tag == null) continue;
                        serializer.startTag(null, tag);
                        serializer.attribute(null, "name", e.getKey());
                        if (attr == null) {
                            serializer.text((String) v);
                        } else {
                            serializer.attribute(null, "value", attr);
                        }
                        serializer.endTag(null, tag);
                    }
                    serializer.endTag(null, "map");
                    serializer.endDocument();
                    serializer.flush();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public Map<String, ?> getAll() {
        synchronized (lock) {
            return new HashMap<>(values);
        }
    }

    @Override
    public String getString(String key, String defValue) {
        synchronized (lock) {
            Object v = values.get(key);
            return v instanceof String ? (String) v : defValue;
        }
    }

    @Override
    public Set<String> getStringSet(String key, Set<String> defValues) {
        synchronized (lock) {
            Object v = values.get(key);
            return v instanceof Set ? new HashSet<>((Set<String>) v) : defValues;
        }
    }

    @Override
    public int getInt(String key, int defValue) {
        synchronized (lock) {
            Object v = values.get(key);
            return v instanceof Integer ? (Integer) v : defValue;
        }
    }

    @Override
    public long getLong(String key, long defValue) {
        synchronized (lock) {
            Object v = values.get(key);
            return v instanceof Long ? (Long) v : defValue;
        }
    }

    @Override
    public float getFloat(String key, float defValue) {
        synchronized (lock) {
            Object v = values.get(key);
            return v instanceof Float ? (Float) v : defValue;
        }
    }

    @Override
    public boolean getBoolean(String key, boolean defValue) {
        synchronized (lock) {
            Object v = values.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }
    }

    @Override
    public boolean contains(String key) {
        synchronized (lock) {
            return values.containsKey(key);
        }
    }

    @Override
    public Editor edit() {
        return new EditorImpl();
    }

    @Override
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
    }

    @Override
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {
    }

    private class EditorImpl implements Editor {
        private final Map<String, Object> pending = new HashMap<>();
        private boolean clearAll = false;

        @Override
        public Editor putString(String key, String value) {
            synchronized (lock) { pending.put(key, value); }
            return this;
        }

        @Override
        public Editor putStringSet(String key, Set<String> value) {
            synchronized (lock) { pending.put(key, value == null ? null : new HashSet<>(value)); }
            return this;
        }

        @Override
        public Editor putInt(String key, int value) {
            synchronized (lock) { pending.put(key, value); }
            return this;
        }

        @Override
        public Editor putLong(String key, long value) {
            synchronized (lock) { pending.put(key, value); }
            return this;
        }

        @Override
        public Editor putFloat(String key, float value) {
            synchronized (lock) { pending.put(key, value); }
            return this;
        }

        @Override
        public Editor putBoolean(String key, boolean value) {
            synchronized (lock) { pending.put(key, value); }
            return this;
        }

        @Override
        public Editor remove(String key) {
            synchronized (lock) { pending.put(key, REMOVE_MARKER); }
            return this;
        }

        @Override
        public Editor clear() {
            synchronized (lock) { clearAll = true; }
            return this;
        }

        @Override
        public boolean commit() {
            apply();
            return true;
        }

        @Override
        public void apply() {
            synchronized (lock) {
                if (clearAll) values.clear();
                for (Map.Entry<String, Object> e : pending.entrySet()) {
                    if (e.getValue() == REMOVE_MARKER) values.remove(e.getKey());
                    else values.put(e.getKey(), e.getValue());
                }
                pending.clear();
                clearAll = false;
                flush();
            }
        }
    }

    private static final Object REMOVE_MARKER = new Object();
}
