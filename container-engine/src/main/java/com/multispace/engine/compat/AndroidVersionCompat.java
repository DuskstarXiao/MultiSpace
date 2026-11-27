package com.multispace.engine.compat;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.io.File;
import java.util.Collections;
import java.util.List;

/**
 * Centralizes Android API 24 ~ API 37 (Android 7 ~ 17) and HarmonyOS/EMUI compatibility handling.
 */
public final class AndroidVersionCompat {
    private static final String TAG = "MS_Compat";

    public static final int API_P = 28; // Android 9: EXECUTE_TRANSACTION + HiddenApi restrictions
    public static final int API_Q = 29; // Android 10: IActivityTaskManager split
    public static final int API_R = 30; // Android 11: Scoped storage + Package visibility
    public static final int API_S = 31; // Android 12: IActivityClientController + AttributionSource
    public static final int API_T = 33; // Android 13: PackageInfoFlags / POST_NOTIFICATIONS
    public static final int API_U = 34; // Android 14: Safer DCL setReadOnly() + RECEIVER_EXPORTED
    public static final int API_V = 35; // Android 15: ClientTransaction.getTransactionItems()
    public static final int API_BAKLAVA = 36; // Android 16
    public static final int API_NEXT_17 = 37; // Android 17 preview forward-compat

    private AndroidVersionCompat() {}

    public static void bypassHiddenApi() {
        if (Build.VERSION.SDK_INT >= API_P) {
            try {
                HiddenApiBypass.addHiddenApiExemptions("");
                Log.i(TAG, "Hidden API restrictions exempted for API " + Build.VERSION.SDK_INT);
            } catch (Throwable t) {
                Log.w(TAG, "HiddenApiBypass failed", t);
            }
        }
    }

    public static void enforceReadOnlyForDcl(File file) {
        if (file == null || !file.exists()) return;
        if (Build.VERSION.SDK_INT >= API_U) {
            boolean ok = file.setReadOnly();
            if (!ok) {
                Log.w(TAG, "Could not mark file read-only: " + file.getAbsolutePath());
            }
        }
    }

    public static boolean isHarmonyOrEmui() {
        try {
            if (ReflectUtils.findClass("com.huawei.system.BuildEx") != null) return true;
        } catch (Throwable ignored) {}
        String brand = Build.BRAND != null ? Build.BRAND.toLowerCase(java.util.Locale.US) : "";
        String mfr = Build.MANUFACTURER != null ? Build.MANUFACTURER.toLowerCase(java.util.Locale.US) : "";
        return brand.contains("huawei") || brand.contains("honor") || mfr.contains("huawei");
    }

    /**
     * Extracts ClientTransaction items across Android 9~14 (getCallbacks),
     * Android 15/16 (getTransactionItems), and Android 17+ reflective fallback.
     */
    @SuppressWarnings("unchecked")
    public static List<Object> extractTransactionItems(Object clientTransaction) {
        if (clientTransaction == null) return Collections.emptyList();
        if (Build.VERSION.SDK_INT >= API_V) {
            Object items = ReflectUtils.invoke(clientTransaction, "getTransactionItems", new Class<?>[0]);
            if (items instanceof List && !((List<?>) items).isEmpty()) return (List<Object>) items;
            Object fieldItems = ReflectUtils.getFieldValue(clientTransaction, "mTransactionItems");
            if (fieldItems instanceof List && !((List<?>) fieldItems).isEmpty()) return (List<Object>) fieldItems;
        }
        Object callbacks = ReflectUtils.invoke(clientTransaction, "getCallbacks", new Class<?>[0]);
        if (callbacks instanceof List && !((List<?>) callbacks).isEmpty()) return (List<Object>) callbacks;
        Object fieldCallbacks = ReflectUtils.getFieldValue(clientTransaction, "mActivityCallbacks");
        if (fieldCallbacks instanceof List && !((List<?>) fieldCallbacks).isEmpty()) return (List<Object>) fieldCallbacks;

        // Forward-compatible Android 16/17 fallback: scan declared List fields holding LaunchActivityItem
        try {
            for (java.lang.reflect.Field f : clientTransaction.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                Object val = f.get(clientTransaction);
                if (val instanceof List) {
                    List<?> list = (List<?>) val;
                    if (!list.isEmpty()) {
                        for (Object o : list) {
                            if (o != null && o.getClass().getName().contains("LaunchActivityItem")) {
                                return (List<Object>) list;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return Collections.emptyList();
    }

    /**
     * Extracts activity token across Android 12~14 (ClientTransaction.getActivityToken)
     * and Android 15/16/17 (LaunchActivityItem.getActivityToken / mActivityToken).
     */
    public static Object extractActivityToken(Object clientTransaction, Object launchItem) {
        Object token = null;
        if (launchItem != null) {
            token = ReflectUtils.invoke(launchItem, "getActivityToken", new Class<?>[0]);
            if (token == null) token = ReflectUtils.getFieldValue(launchItem, "mActivityToken");
        }
        if (token == null && clientTransaction != null) {
            token = ReflectUtils.invoke(clientTransaction, "getActivityToken", new Class<?>[0]);
            if (token == null) token = ReflectUtils.getFieldValue(clientTransaction, "mActivityToken");
        }
        return token;
    }

    /**
     * Fixes Android 12~16 Context mOpPackageName, AttributionSource, and ContentResolver.mPackageName
     * to match the shell host package so AppOps/SettingsProvider never throw UID/package mismatch.
     */
    public static void fixContextPackageForBinder(Context context, String shellHostPackage) {
        if (context == null || shellHostPackage == null) return;
        ReflectUtils.setFieldValue(context, "mOpPackageName", shellHostPackage);
        if (Build.VERSION.SDK_INT >= API_S) {
            Object attrSource = ReflectUtils.getFieldValue(context, "mAttributionSource");
            if (attrSource != null) {
                Object sanitized = sanitizeAttributionSource(attrSource, shellHostPackage);
                if (sanitized != null && sanitized != attrSource) {
                    ReflectUtils.setFieldValue(context, "mAttributionSource", sanitized);
                }
            }
        }
        try {
            Object cr = ReflectUtils.getFieldValue(context, "mContentResolver");
            if (cr != null) {
                ReflectUtils.setFieldValue(cr, "mPackageName", shellHostPackage);
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Sanitizes an Android 12~16 AttributionSource BOTH in-place (mutating mAttributionSourceState
     * and recursive next[] states) AND by returning a freshly constructed public-API
     * AttributionSource.Builder instance bound to myUid()/myPid()/shellHostPackage.
     */
    public static Object sanitizeAttributionSource(Object attrSource, String shellHostPackage) {
        if (attrSource == null || shellHostPackage == null) return attrSource;
        fixAttributionSource(attrSource, shellHostPackage);
        if (Build.VERSION.SDK_INT >= API_S && attrSource instanceof android.content.AttributionSource) {
            try {
                android.content.AttributionSource orig = (android.content.AttributionSource) attrSource;
                android.content.AttributionSource.Builder builder =
                        new android.content.AttributionSource.Builder(android.os.Process.myUid())
                                .setPackageName(shellHostPackage)
                                .setAttributionTag(orig.getAttributionTag());
                if (Build.VERSION.SDK_INT >= API_U) {
                    ReflectUtils.invoke(builder, "setPid", new Class<?>[]{int.class}, android.os.Process.myPid());
                    Object deviceId = ReflectUtils.invoke(orig, "getDeviceId", new Class<?>[0]);
                    if (deviceId instanceof Integer) {
                        ReflectUtils.invoke(builder, "setDeviceId", new Class<?>[]{int.class}, deviceId);
                    }
                }
                android.content.AttributionSource origNext = orig.getNext();
                if (origNext != null) {
                    Object sanitizedNext = sanitizeAttributionSource(origNext, shellHostPackage);
                    if (sanitizedNext instanceof android.content.AttributionSource) {
                        builder.setNext((android.content.AttributionSource) sanitizedNext);
                    }
                }
                return builder.build();
            } catch (Throwable ignored) {}
        }
        return attrSource;
    }

    public static void fixAttributionSource(Object attrSource, String shellHostPackage) {
        if (attrSource == null || shellHostPackage == null) return;
        Object cur = attrSource;
        int depth = 0;
        while (cur != null && depth < 6) {
            Object state = ReflectUtils.getFieldValue(cur, "mAttributionSourceState");
            fixAttributionSourceState(state, shellHostPackage, 0);
            cur = ReflectUtils.invoke(cur, "getNext", new Class<?>[0]);
            depth++;
        }
    }

    private static void fixAttributionSourceState(Object state, String shellHostPackage, int depth) {
        if (state == null || depth >= 6) return;
        ReflectUtils.setFieldValue(state, "packageName", shellHostPackage);
        ReflectUtils.setFieldValue(state, "uid", android.os.Process.myUid());
        ReflectUtils.setFieldValue(state, "pid", android.os.Process.myPid());
        Object nextArr = ReflectUtils.getFieldValue(state, "next");
        if (nextArr instanceof Object[]) {
            for (Object child : (Object[]) nextArr) {
                fixAttributionSourceState(child, shellHostPackage, depth + 1);
            }
        }
    }
}
