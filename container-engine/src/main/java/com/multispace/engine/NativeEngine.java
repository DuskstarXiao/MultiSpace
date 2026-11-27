package com.multispace.engine;

import android.util.Log;
import com.bytedance.android.bytehook.ByteHook;

/**
 * JNI bridge to libms_iohook.so (ByteHook PLT IO redirection & system property override).
 */
public final class NativeEngine {
    private static final String TAG = "MS_NativeEngine";
    private static volatile boolean sLoaded = false;

    private NativeEngine() {}

    public static synchronized boolean init() {
        if (sLoaded) return true;
        try {
            int ret = ByteHook.init(new ByteHook.ConfigBuilder()
                    .setMode(ByteHook.Mode.AUTOMATIC)
                    .setDebug(false)
                    .build());
            Log.i(TAG, "ByteHook.init ret=" + ret);
            System.loadLibrary("ms_iohook");
            nativeInitHooks();
            sLoaded = true;
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Failed to initialize NativeEngine", t);
            return false;
        }
    }

    public static boolean isLoaded() {
        return sLoaded;
    }

    public static void addRedirectRule(String srcPrefix, String dstPrefix) {
        if (sLoaded) nativeAddRedirectRule(srcPrefix, dstPrefix);
    }

    public static void addWhitelist(String prefix) {
        if (sLoaded) nativeAddWhitelist(prefix);
    }

    public static void clearRules() {
        if (sLoaded) nativeClearRules();
    }

    public static void setPropertyOverride(String key, String value) {
        if (sLoaded) nativeSetPropertyOverride(key, value);
    }

    public static void clearPropertyOverrides() {
        if (sLoaded) nativeClearPropertyOverrides();
    }

    public static String resolvePath(String path) {
        if (!sLoaded || path == null) return path;
        return nativeResolvePath(path);
    }

    public static int preloadAndHookLibrary(String soPath) {
        if (!sLoaded || soPath == null || soPath.isEmpty()) return 0;
        return nativePreloadAndHookLibrary(soPath);
    }

    public static int hookMappedLibraries(String pathFilter) {
        if (!sLoaded || pathFilter == null || pathFilter.isEmpty()) return 0;
        return nativeHookMappedLibraries(pathFilter);
    }

    private static native void nativeInitHooks();
    private static native void nativeClearRules();
    private static native void nativeAddRedirectRule(String srcPrefix, String dstPrefix);
    private static native void nativeAddWhitelist(String prefix);
    private static native void nativeSetPropertyOverride(String key, String value);
    private static native void nativeClearPropertyOverrides();
    private static native String nativeResolvePath(String path);
    private static native int nativePreloadAndHookLibrary(String soPath);
    private static native int nativeHookMappedLibraries(String pathFilter);
}
