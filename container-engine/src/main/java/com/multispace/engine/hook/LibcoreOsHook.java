package com.multispace.engine.hook;

import android.util.Log;

import com.multispace.engine.NativeEngine;
import com.multispace.engine.compat.ReflectUtils;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import kotlin.Pair;

/**
 * Java-layer POSIX IO path redirection by proxying `libcore.io.Libcore.os`.
 * Complements Native ByteHook PLT redirection so Java File/NIO APIs and native libc calls
 * observe the exact same virtualized directory tree.
 */
public final class LibcoreOsHook {
    private static final String TAG = "MS_LibcoreOs";
    private static final List<Pair<String, String>> JAVA_RULES = new CopyOnWriteArrayList<>();
    private static volatile boolean sInstalled = false;

    private LibcoreOsHook() {}

    public static void setRules(List<Pair<String, String>> rules) {
        JAVA_RULES.clear();
        if (rules != null) {
            JAVA_RULES.addAll(rules);
        }
    }

    public static String mapJavaPath(String path) {
        if (path == null || !path.startsWith("/")) return path;
        if (NativeEngine.isLoaded()) {
            return NativeEngine.resolvePath(path);
        }
        for (Pair<String, String> rule : JAVA_RULES) {
            String src = rule.getFirst();
            String dst = rule.getSecond();
            if (path.equals(src) || path.startsWith(src + "/")) {
                return dst + path.substring(src.length());
            }
        }
        return path;
    }

    public static synchronized void install() {
        if (sInstalled) return;
        try {
            Class<?> libcoreClass = ReflectUtils.findClass("libcore.io.Libcore");
            if (libcoreClass == null) return;
            Object rawOs = ReflectUtils.getStaticFieldValue(libcoreClass, "os");
            if (rawOs == null) return;

            Class<?> osInterface = ReflectUtils.findClass("libcore.io.Os");
            if (osInterface == null) return;

            Object proxy = Proxy.newProxyInstance(
                    osInterface.getClassLoader(),
                    new Class<?>[]{osInterface},
                    (p, method, args) -> {
                        if (args != null) {
                            String mName = method.getName();
                            if (isPathMethod(mName)) {
                                for (int i = 0; i < args.length; i++) {
                                    if (args[i] instanceof String) {
                                        args[i] = mapJavaPath((String) args[i]);
                                    }
                                }
                            }
                        }
                        try {
                            return method.invoke(rawOs, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
            );
            ReflectUtils.setStaticFieldValue(libcoreClass, "os", proxy);
            sInstalled = true;
            Log.i(TAG, "Libcore.os proxy installed.");
        } catch (Throwable t) {
            Log.w(TAG, "Failed to install Libcore.os hook", t);
        }
    }

    private static boolean isPathMethod(String name) {
        return "open".equals(name)
                || "openat".equals(name)
                || "access".equals(name)
                || "faccessat".equals(name)
                || "stat".equals(name)
                || "lstat".equals(name)
                || "fstatat".equals(name)
                || "statvfs".equals(name)
                || "mkdir".equals(name)
                || "mkdirat".equals(name)
                || "rmdir".equals(name)
                || "unlink".equals(name)
                || "unlinkat".equals(name)
                || "remove".equals(name)
                || "rename".equals(name)
                || "renameat".equals(name)
                || "readlink".equals(name)
                || "realpath".equals(name)
                || "symlink".equals(name)
                || "link".equals(name)
                || "chmod".equals(name)
                || "chown".equals(name)
                || "truncate".equals(name)
                || "execve".equals(name);
    }
}
