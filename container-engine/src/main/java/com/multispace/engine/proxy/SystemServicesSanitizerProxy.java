package com.multispace.engine.proxy;

import android.content.Context;
import android.os.Build;
import android.os.WorkSource;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.AndroidVersionCompat;
import com.multispace.engine.compat.ReflectUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Installs a lightweight universal package-identity & AttributionSource sanitizer across common
 * Android system Binder services so real-world apps running under a clone shell UID do not crash
 * with "SecurityException: Calling package <target> does not belong to uid <shellUid>" on Android 11~17.
 */
public final class SystemServicesSanitizerProxy {
    private static final String TAG = "MS_SysSanitizer";

    private static final String[][] SERVICES = new String[][]{
            {Context.APP_OPS_SERVICE, "com.android.internal.app.IAppOpsService$Stub"},
            {Context.ALARM_SERVICE, "android.app.IAlarmManager$Stub"},
            {Context.JOB_SCHEDULER_SERVICE, "android.app.job.IJobScheduler$Stub"},
            {Context.CONNECTIVITY_SERVICE, "android.net.IConnectivityManager$Stub"},
            {Context.AUDIO_SERVICE, "android.media.IAudioService$Stub"},
            {Context.MEDIA_SESSION_SERVICE, "android.media.session.ISessionManager$Stub"},
            {Context.CLIPBOARD_SERVICE, "android.content.IClipboard$Stub"},
            {Context.INPUT_METHOD_SERVICE, "com.android.internal.view.IInputMethodManager$Stub"},
            {"autofill", "android.view.autofill.IAutoFillManager$Stub"},
            {"content_capture", "android.view.contentcapture.IContentCaptureManager$Stub"},
            {"mount", "android.os.storage.IStorageManager$Stub"},
            {Context.POWER_SERVICE, "android.os.IPowerManager$Stub"},
            {Context.USER_SERVICE, "android.os.IUserManager$Stub"},
            {Context.ACCOUNT_SERVICE, "android.accounts.IAccountManager$Stub"},
            {Context.SHORTCUT_SERVICE, "android.content.pm.IShortcutService$Stub"},
            {"credential", "android.credentials.ICredentialManager$Stub"},
            {"permissionmgr", "android.permission.IPermissionManager$Stub"},
            {"uri_grants", "android.app.IUriGrantsManager$Stub"},
            {"graphicsstats", "android.view.IGraphicsStats$Stub"},
            {Context.DEVICE_POLICY_SERVICE, "android.app.admin.IDevicePolicyManager$Stub"},
            {Context.USAGE_STATS_SERVICE, "android.app.usage.IUsageStatsManager$Stub"},
            {Context.DISPLAY_SERVICE, "android.hardware.display.IDisplayManager$Stub"},
            {Context.SEARCH_SERVICE, "android.app.ISearchManager$Stub"},
            {"vibrator_manager", "android.os.IVibratorManagerService$Stub"},
            {Context.VIBRATOR_SERVICE, "android.os.IVibratorService$Stub"},
            {"bluetooth_manager", "android.bluetooth.IBluetoothManager$Stub"},
            {Context.TELECOM_SERVICE, "com.android.internal.telecom.ITelecomService$Stub"},
            {"media_router", "android.media.IMediaRouterService$Stub"}
    };

    private SystemServicesSanitizerProxy() {}

    public static void install() {
        int hooked = 0;
        for (String[] entry : SERVICES) {
            try {
                if (ServiceManagerHook.hookService(
                        entry[0],
                        entry[1],
                        raw -> (proxy, method, args) -> invokeSanitized(raw, method, args)
                )) {
                    hooked++;
                }
            } catch (Throwable ignored) {
                // Skip services absent on older/OEM Android versions
            }
        }
        Log.i(TAG, "Installed package/AttributionSource sanitizer on " + hooked + " system services (API " + Build.VERSION.SDK_INT + ").");
    }

    public static void sanitizeArgs(Object[] args, VirtualCore core) {
        if (args == null || core == null || !core.isTargetConfigured()) return;
        String targetPkg = core.getTargetPackageName();
        String shellPkg = core.getShellPackageName();
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (arg == null) continue;
            if (targetPkg.equals(arg)) {
                args[i] = shellPkg;
            } else if (arg instanceof String) {
                String s = (String) arg;
                if (s.contains("/Android/data/" + targetPkg)
                        || s.contains("/Android/obb/" + targetPkg)
                        || s.contains("/Android/media/" + targetPkg)) {
                    args[i] = s.replace(targetPkg, shellPkg);
                }
            } else if ("android.content.AttributionSource".equals(arg.getClass().getName())) {
                AndroidVersionCompat.fixAttributionSource(arg, shellPkg);
            } else if (arg instanceof WorkSource) {
                fixWorkSource((WorkSource) arg, targetPkg, shellPkg);
            } else if (arg instanceof String[]) {
                String[] arr = (String[]) arg;
                for (int j = 0; j < arr.length; j++) {
                    if (targetPkg.equals(arr[j])) {
                        arr[j] = shellPkg;
                    }
                }
            }
        }
    }

    private static void fixWorkSource(WorkSource ws, String targetPkg, String shellPkg) {
        try {
            Object namesObj = ReflectUtils.getFieldValue(ws, "mNames");
            if (namesObj instanceof String[]) {
                String[] names = (String[]) namesObj;
                for (int i = 0; i < names.length; i++) {
                    if (targetPkg.equals(names[i])) names[i] = shellPkg;
                }
            }
        } catch (Throwable ignored) {}
    }

    private static Object invokeSanitized(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        sanitizeArgs(args, core);
        try {
            return method.invoke(raw, args);
        } catch (InvocationTargetException e) {
            throw e.getTargetException();
        }
    }
}
