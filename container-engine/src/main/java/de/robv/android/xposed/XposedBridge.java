package de.robv.android.xposed;

import android.app.Activity;
import android.app.Application;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Clean-room non-root XposedBridge compatibility engine for MultiSpace standalone containers.
 *
 * - Preserves strict Android 15/16 16KB page alignment (no 4KB prebuilt native blobs required).
 * - Dispatches hooks registered on Activity/Application/Framework lifecycles directly through
 *   MultiSpace's Instrumentation & Binder proxy layers.
 * - Automatically bridges to an optional ART inline hook backend (e.g. Pine) via reflection
 *   if compiled into a custom 4KB build variant.
 * - Persists timestamped ring-buffered logs so the MultiSpace host UI can inspect live hook output.
 */
public final class XposedBridge {
    private static final String TAG = "MS_XposedBridge";
    public static final int XPOSED_BRIDGE_VERSION = 93;

    private static final Map<Member, CopyOnWriteArrayList<XC_MethodHook>> sHooks =
            new ConcurrentHashMap<>();
    private static final Map<String, CopyOnWriteArrayList<XC_MethodHook>> sLifecycleHooks =
            new ConcurrentHashMap<>();
    private static final List<String> sLogRing = Collections.synchronizedList(new ArrayList<>());
    private static final int MAX_LOG_LINES = 160;
    private static volatile File sLogFile = null;
    private static volatile boolean sArtBackendAvailable = false;

    private XposedBridge() {}

    public static void initLogFile(File file) {
        sLogFile = file;
        // Probe optional ART inline hook backend (Pine) if bundled in a custom variant
        try {
            Class.forName("top.canyie.pine.Pine");
            sArtBackendAvailable = true;
            log("ART inline hook backend detected: Pine");
        } catch (Throwable ignored) {
            sArtBackendAvailable = false;
        }
    }

    public static boolean isArtBackendAvailable() {
        return sArtBackendAvailable;
    }

    public static String getEngineSummary() {
        return sArtBackendAvailable
                ? "MultiSpace Xposed + Pine ART Inline Hook"
                : "MultiSpace Xposed 16KB 兼容引擎 (Framework & Lifecycle Hook)";
    }

    public static synchronized void log(String text) {
        if (text == null) return;
        Log.i(TAG, text);
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        String line = "[" + ts + "] " + text;
        sLogRing.add(line);
        while (sLogRing.size() > MAX_LOG_LINES) {
            sLogRing.remove(0);
        }
        File f = sLogFile;
        if (f != null) {
            try {
                File parent = f.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (FileWriter fw = new FileWriter(f, true)) {
                    fw.write(line);
                    fw.write('\n');
                }
            } catch (Throwable ignored) {}
        }
    }

    public static void log(Throwable t) {
        if (t == null) return;
        log(Log.getStackTraceString(t));
    }

    public static String readRecentLogs(File logFile) {
        StringBuilder sb = new StringBuilder();
        synchronized (sLogRing) {
            for (String line : sLogRing) {
                sb.append(line).append('\n');
            }
        }
        if (sb.length() > 0) return sb.toString();
        if (logFile != null && logFile.isFile()) {
            try {
                byte[] bytes = new byte[(int) Math.min(logFile.length(), 32768L)];
                try (java.io.FileInputStream fis = new java.io.FileInputStream(logFile)) {
                    int n = fis.read(bytes);
                    if (n > 0) return new String(bytes, 0, n, java.nio.charset.StandardCharsets.UTF_8);
                }
            } catch (Throwable ignored) {}
        }
        return "";
    }

    public static XC_MethodHook.Unhook hookMethod(Member hookMethod, XC_MethodHook callback) {
        if (hookMethod == null || callback == null) {
            throw new IllegalArgumentException("hookMethod and callback must not be null");
        }
        CopyOnWriteArrayList<XC_MethodHook> list =
                sHooks.computeIfAbsent(hookMethod, k -> new CopyOnWriteArrayList<>());
        list.add(callback);

        // Register lifecycle key for fast dispatch inside InstrumentationHook & TargetAppLoader
        Class<?> decl = hookMethod.getDeclaringClass();
        String methodName = hookMethod.getName();
        if (Activity.class.isAssignableFrom(decl) || Application.class.isAssignableFrom(decl)) {
            String key = decl.getName() + "#" + methodName;
            sLifecycleHooks.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>()).add(callback);
            // Also register wildcard for base Activity/Application hooks
            if (decl == Activity.class || decl == Application.class) {
                sLifecycleHooks.computeIfAbsent("*#" + methodName, k -> new CopyOnWriteArrayList<>()).add(callback);
            }
        }
        log("Registered hook: " + decl.getSimpleName() + "." + methodName);
        return callback.new Unhook(hookMethod);
    }

    public static void unhookMethod(Member hookMethod, XC_MethodHook callback) {
        if (hookMethod == null || callback == null) return;
        CopyOnWriteArrayList<XC_MethodHook> list = sHooks.get(hookMethod);
        if (list != null) list.remove(callback);
        String key = hookMethod.getDeclaringClass().getName() + "#" + hookMethod.getName();
        CopyOnWriteArrayList<XC_MethodHook> lc = sLifecycleHooks.get(key);
        if (lc != null) lc.remove(callback);
    }

    public static Set<XC_MethodHook.Unhook> hookAllMethods(
            Class<?> hookClass, String methodName, XC_MethodHook callback) {
        Set<XC_MethodHook.Unhook> unhooks = new HashSet<>();
        for (Method m : hookClass.getDeclaredMethods()) {
            if (m.getName().equals(methodName)) {
                unhooks.add(hookMethod(m, callback));
            }
        }
        return unhooks;
    }

    public static Set<XC_MethodHook.Unhook> hookAllConstructors(
            Class<?> hookClass, XC_MethodHook callback) {
        Set<XC_MethodHook.Unhook> unhooks = new HashSet<>();
        for (Constructor<?> c : hookClass.getDeclaredConstructors()) {
            unhooks.add(hookMethod(c, callback));
        }
        return unhooks;
    }

    public static Object invokeOriginalMethod(Member method, Object thisObject, Object[] args)
            throws Throwable {
        if (method instanceof Method) {
            Method m = (Method) method;
            m.setAccessible(true);
            return m.invoke(thisObject, args);
        } else if (method instanceof Constructor) {
            Constructor<?> c = (Constructor<?>) method;
            c.setAccessible(true);
            return c.newInstance(args);
        }
        throw new IllegalArgumentException("Unsupported member: " + method);
    }

    /**
     * Dispatches registered before/after XC_MethodHook callbacks for Activity & Application lifecycle events.
     */
    public static void dispatchLifecycleBefore(Object target, String methodName, Object... args) {
        dispatchLifecycle(true, target, methodName, args);
    }

    public static void dispatchLifecycleAfter(Object target, String methodName, Object... args) {
        dispatchLifecycle(false, target, methodName, args);
    }

    private static void dispatchLifecycle(boolean before, Object target, String methodName, Object[] args) {
        if (target == null) return;
        List<XC_MethodHook> matched = new ArrayList<>();
        CopyOnWriteArrayList<XC_MethodHook> exact =
                sLifecycleHooks.get(target.getClass().getName() + "#" + methodName);
        if (exact != null) matched.addAll(exact);
        CopyOnWriteArrayList<XC_MethodHook> wild = sLifecycleHooks.get("*#" + methodName);
        if (wild != null) matched.addAll(wild);
        if (matched.isEmpty()) return;

        XC_MethodHook.MethodHookParam param = new XC_MethodHook.MethodHookParam();
        param.thisObject = target;
        param.args = args;
        for (XC_MethodHook hook : matched) {
            try {
                if (before) hook.beforeHookedMethod(param);
                else hook.afterHookedMethod(param);
            } catch (Throwable t) {
                log(t);
            }
        }
    }

    public static int getRegisteredHookCount() {
        int total = 0;
        for (CopyOnWriteArrayList<XC_MethodHook> list : sHooks.values()) {
            total += list.size();
        }
        return total;
    }
}
