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
            {"media_router", "android.media.IMediaRouterService$Stub"},
            {Context.ACCESSIBILITY_SERVICE, "android.view.accessibility.IAccessibilityManager$Stub"},
            {Context.UI_MODE_SERVICE, "android.app.IUiModeManager$Stub"},
            {"netstats", "android.net.INetworkStatsService$Stub"},
            {"network_management", "android.os.INetworkManagementService$Stub"},
            {"media_metrics", "android.media.metrics.IMediaMetricsManager$Stub"},
            {"statusbar", "com.android.internal.statusbar.IStatusBarService$Stub"},
            {"biometric", "android.hardware.biometrics.IAuthService$Stub"},
            {"fingerprint", "android.hardware.fingerprint.IFingerprintService$Stub"},
            {"locale", "android.app.ILocaleManager$Stub"},
            {"grammatical_inflection", "android.app.IGrammaticalInflectionManager$Stub"},
            {"role", "android.app.role.IRoleManager$Stub"},
            {"game", "android.app.IGameManagerService$Stub"},
            {"sensor_privacy", "android.hardware.ISensorPrivacyManager$Stub"},
            {"textservices", "com.android.internal.textservice.ITextServicesManager$Stub"},
            {"dropbox", "com.android.internal.os.IDropBoxManagerService$Stub"},
            {"webviewupdate", "android.webkit.IWebViewUpdateService$Stub"},
            {"crossprofileapps", "android.content.pm.ICrossProfileApps$Stub"},
            {"virtualdevice", "android.companion.virtual.IVirtualDeviceManager$Stub"},
            {"isub", "com.android.internal.telephony.ISub$Stub"},
            {Context.APPWIDGET_SERVICE, "com.android.internal.appwidget.IAppWidgetService$Stub"},
            {Context.LAUNCHER_APPS_SERVICE, "android.content.pm.ILauncherApps$Stub"},
            {Context.WALLPAPER_SERVICE, "android.app.IWallpaperManager$Stub"},
            {"companiondevice", "android.companion.ICompanionDeviceManager$Stub"},
            {"nfc", "android.nfc.INfcAdapter$Stub"},
            {Context.USB_SERVICE, "android.hardware.usb.IUsbManager$Stub"},
            {Context.MEDIA_PROJECTION_SERVICE, "android.media.projection.IMediaProjectionManager$Stub"},
            {Context.WIFI_P2P_SERVICE, "android.net.wifi.p2p.IWifiP2pManager$Stub"},
            {"wifirtt", "android.net.wifi.rtt.IWifiRttManager$Stub"},
            {"wifiaware", "android.net.wifi.aware.IWifiAwareManager$Stub"},
            {"isms", "com.android.internal.telephony.ISms$Stub"},
            {"imms", "com.android.internal.telephony.IMms$Stub"},
            {"carrier_config", "com.android.internal.telephony.ICarrierConfigLoader$Stub"},
            {"app_search", "android.app.appsearch.aidl.IAppSearchManager$Stub"},
            {"slice", "android.app.slice.ISliceManager$Stub"},
            {"people", "android.app.people.IPeopleManager$Stub"},
            {"permission_checker", "android.permission.IPermissionChecker$Stub"},
            {"domain_verification", "android.content.pm.verify.domain.IDomainVerificationManager$Stub"},
            {Context.RESTRICTIONS_SERVICE, "android.content.IRestrictionsManager$Stub"},
            {Context.PRINT_SERVICE, "android.print.IPrintManager$Stub"},
            {"backup", "android.app.backup.IBackupManager$Stub"},
            {"tethering", "android.net.ITetheringConnector$Stub"},
            {"servicediscovery", "android.net.nsd.INsdManager$Stub"},
            {"vcn_management", "android.net.vcn.IVcnManagementService$Stub"},
            {"color_display", "android.hardware.display.IColorDisplayManager$Stub"},
            {"app_hibernation", "android.apphibernation.IAppHibernationService$Stub"},
            {"blob_store", "android.app.blob.IBlobStoreManager$Stub"},
            {"file_integrity", "android.security.IFileIntegrityService$Stub"},
            {"font", "com.android.internal.graphics.fonts.IFontManager$Stub"},
            {"security", "miui.security.ISecurityManager$Stub"}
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
        hookCachedManagerSingletons();
        Log.i(TAG, "Installed package/AttributionSource sanitizer on " + hooked + " system services (API " + Build.VERSION.SDK_INT + ").");
    }

    /**
     * Wraps pre-cached static service handles inside singletons initialized before Application.attachBaseContext()
     * (e.g. DisplayManagerGlobal.sInstance.mDm, AccessibilityManager.sInstance.mService).
     */
    private static void hookCachedManagerSingletons() {
        wrapSingletonField("android.hardware.display.DisplayManagerGlobal", "sInstance", "mDm");
        wrapSingletonField("android.view.accessibility.AccessibilityManager", "sInstance", "mService");
        wrapSingletonField("android.view.inputmethod.InputMethodManager", "sInstance", "mService");
        wrapStaticField("android.net.ConnectivityManager", "sService");
    }

    private static void wrapSingletonField(String className, String singletonField, String serviceField) {
        try {
            Class<?> cls = ReflectUtils.findClass(className);
            if (cls == null) return;
            Object inst = ReflectUtils.getStaticFieldValue(cls, singletonField);
            if (inst == null) return;
            Object raw = ReflectUtils.getFieldValue(inst, serviceField);
            if (raw == null || java.lang.reflect.Proxy.isProxyClass(raw.getClass())) return;
            Class<?>[] ifaces = raw.getClass().getInterfaces();
            if (ifaces.length == 0) return;
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    raw.getClass().getClassLoader(),
                    ifaces,
                    (p, m, a) -> invokeSanitized(raw, m, a)
            );
            ReflectUtils.setFieldValue(inst, serviceField, proxy);
            Log.i(TAG, "Wrapped pre-cached singleton " + className + "." + serviceField);
        } catch (Throwable ignored) {}
    }

    private static void wrapStaticField(String className, String serviceField) {
        try {
            Class<?> cls = ReflectUtils.findClass(className);
            if (cls == null) return;
            Object raw = ReflectUtils.getStaticFieldValue(cls, serviceField);
            if (raw == null || java.lang.reflect.Proxy.isProxyClass(raw.getClass())) return;
            Class<?>[] ifaces = raw.getClass().getInterfaces();
            if (ifaces.length == 0) return;
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    raw.getClass().getClassLoader(),
                    ifaces,
                    (p, m, a) -> invokeSanitized(raw, m, a)
            );
            ReflectUtils.setStaticFieldValue(cls, serviceField, proxy);
            Log.i(TAG, "Wrapped pre-cached static " + className + "." + serviceField);
        } catch (Throwable ignored) {}
    }

    public static void sanitizeArgs(Object[] args, VirtualCore core) {
        sanitizeArgs(args, core, false);
    }

    public static void sanitizeArgs(Object[] args, VirtualCore core, boolean rewriteComponentNames) {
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
                args[i] = AndroidVersionCompat.sanitizeAttributionSource(arg, shellPkg);
            } else if (rewriteComponentNames && arg instanceof android.content.ComponentName) {
                android.content.ComponentName cn = (android.content.ComponentName) arg;
                if (targetPkg.equals(cn.getPackageName())) {
                    args[i] = new android.content.ComponentName(shellPkg, cn.getClassName());
                }
            } else if (arg instanceof android.app.job.JobInfo) {
                fixJobInfo((android.app.job.JobInfo) arg, targetPkg, shellPkg);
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

    private static void fixJobInfo(android.app.job.JobInfo job, String targetPkg, String shellPkg) {
        try {
            android.content.ComponentName svc = job.getService();
            if (svc != null && targetPkg.equals(svc.getPackageName())) {
                ReflectUtils.setFieldValue(
                        job,
                        "service",
                        new android.content.ComponentName(shellPkg, "com.multispace.engine.stub.StubJobService")
                );
            }
        } catch (Throwable ignored) {}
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
        String mName = method.getName();
        // Fast-path AppWidget queries targeting the cloned app's host widgets -> return empty int[]
        if ("getAppWidgetIds".equals(mName) && core != null && core.isTargetConfigured() && args != null) {
            for (Object arg : args) {
                if (arg instanceof android.content.ComponentName
                        && core.getTargetPackageName().equals(((android.content.ComponentName) arg).getPackageName())) {
                    return new int[0];
                }
            }
        }
        sanitizeArgs(args, core, true);
        try {
            return method.invoke(raw, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getTargetException();
            // Safety net: if a system service rejects a nested Parcelable containing targetPkg with a
            // cross-UID SecurityException, degrade gracefully to an empty typed default instead of crashing!
            if (cause instanceof SecurityException && core != null && core.isTargetConfigured()) {
                String msg = cause.getMessage();
                if (msg != null && (msg.contains("does not belong to")
                        || msg.contains("not in uid")
                        || msg.contains("Calling package")
                        || msg.contains(core.getTargetPackageName()))) {
                    Log.w(TAG, "Gracefully handled cross-UID SecurityException in " + mName + ": " + msg);
                    return safeEmptyReturnValue(method.getReturnType());
                }
            }
            throw cause;
        }
    }

    private static Object safeEmptyReturnValue(Class<?> retType) {
        if (retType == null || retType == void.class) return null;
        if (retType == int[].class) return new int[0];
        if (retType == long[].class) return new long[0];
        if (retType == String[].class) return new String[0];
        if (retType == byte[].class) return new byte[0];
        if (java.util.List.class.isAssignableFrom(retType)) return java.util.Collections.emptyList();
        if (java.util.Map.class.isAssignableFrom(retType)) return java.util.Collections.emptyMap();
        if (retType.getName().endsWith("ParceledListSlice")) {
            Object empty = ReflectUtils.invokeStatic(retType, "emptyList", new Class<?>[0]);
            if (empty != null) return empty;
            Object slice = ReflectUtils.newInstance(
                    retType, new Class<?>[]{java.util.List.class}, java.util.Collections.emptyList()
            );
            if (slice != null) return slice;
        }
        return ServiceManagerHook.defaultValue(retType);
    }
}
