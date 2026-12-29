package com.furina.norootclone.sandbox;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** 跨 Android 版本反射辅助（用于代理目标 APK 四大组件生命周期）。 */
public final class Reflect {
    private Reflect() {}

    public static Method findMethod(Class<?> clazz, String name, Class<?>... types) {
        Class<?> c = clazz;
        while (c != null) {
            try {
                Method m = c.getDeclaredMethod(name, types);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

    public static Object call(Object target, String name, Class<?>[] types, Object... args)
            throws Throwable {
        Method m = findMethod(target.getClass(), name, types);
        if (m == null) {
            com.furina.norootclone.manager.LogCollector.w("Reflect",
                    "未找到方法 " + target.getClass().getName() + "." + name);
            return null;
        }
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    public static void setField(Object target, Class<?> clazz, String name, Object value) {
        Class<?> c = clazz;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            } catch (IllegalAccessException | RuntimeException e) {
                com.furina.norootclone.manager.LogCollector.w("Reflect",
                        "无法写入字段 " + name + ": " + e.getMessage());
                return;
            }
        }
    }

    public static Object getField(Object target, Class<?> clazz, String name) {
        Class<?> c = clazz;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            } catch (IllegalAccessException | RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }
}
