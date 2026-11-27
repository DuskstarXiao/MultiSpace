package com.multispace.engine.compat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Clean reflection helper backed by LSPosed HiddenApiBypass.
 */
public final class ReflectUtils {
    private ReflectUtils() {}

    public static Class<?> findClass(String className) {
        try {
            return Class.forName(className);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Field findField(Class<?> clazz, String name) {
        Class<?> cur = clazz;
        while (cur != null && cur != Object.class) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    public static Object getFieldValue(Object target, String name) {
        if (target == null) return null;
        Field f = findField(target.getClass(), name);
        if (f == null) return null;
        try {
            return f.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Object getStaticFieldValue(Class<?> clazz, String name) {
        if (clazz == null) return null;
        Field f = findField(clazz, name);
        if (f == null) return null;
        try {
            return f.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean setFieldValue(Object target, String name, Object value) {
        if (target == null) return false;
        Field f = findField(target.getClass(), name);
        if (f == null) return false;
        try {
            f.set(target, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean setStaticFieldValue(Class<?> clazz, String name, Object value) {
        if (clazz == null) return false;
        Field f = findField(clazz, name);
        if (f == null) return false;
        try {
            f.set(null, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static Method findMethod(Class<?> clazz, String name, Class<?>... paramTypes) {
        Class<?> cur = clazz;
        while (cur != null && cur != Object.class) {
            try {
                Method m = cur.getDeclaredMethod(name, paramTypes);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    public static Method findMethodByName(Class<?> clazz, String name, int argCount) {
        Class<?> cur = clazz;
        while (cur != null && cur != Object.class) {
            for (Method m : cur.getDeclaredMethods()) {
                if (m.getName().equals(name) && (argCount < 0 || m.getParameterTypes().length == argCount)) {
                    m.setAccessible(true);
                    return m;
                }
            }
            cur = cur.getSuperclass();
        }
        return null;
    }

    public static Object invokeStatic(Class<?> clazz, String methodName, Class<?>[] types, Object... args) {
        if (clazz == null) return null;
        Method m = findMethod(clazz, methodName, types);
        if (m == null) return null;
        try {
            return m.invoke(null, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Object invoke(Object target, String methodName, Class<?>[] types, Object... args) {
        if (target == null) return null;
        Method m = findMethod(target.getClass(), methodName, types);
        if (m == null) return null;
        try {
            return m.invoke(target, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static Object newInstance(Class<?> clazz, Class<?>[] types, Object... args) {
        if (clazz == null) return null;
        try {
            Constructor<?> c = clazz.getDeclaredConstructor(types);
            c.setAccessible(true);
            return c.newInstance(args);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
