package com.multispace.engine.proxy;

import android.content.Context;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.WorkSource;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.AndroidVersionCompat;
import com.multispace.engine.compat.ReflectUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Installs a universal package-identity, ComponentName, WorkSource & AttributionSource sanitizer
 * across Android system Binder services using BOTH:
 * 1. Pre-hooked curated list of 110+ Android 7~17 & OEM system services + pre-cached static singletons.
 * 2. A dynamic IServiceManager interceptor (getService/checkService/getService2/checkService2) that
 *    automatically discovers and wraps ANY Java AIDL system service on first access (including new
 *    Android 15/16/17 and OEM HyperOS/ColorOS/OriginOS/OneUI/HarmonyOS services) while leaving
 *    specialized proxies and low-level native C++ Binders completely untouched.
 */
public final class SystemServicesSanitizerProxy {
    private static final String TAG = "MS_SysSanitizer";

    private static final ThreadLocal<Boolean> sInDynamicWrap = new ThreadLocal<>();

    /**
     * Services handled by dedicated specialized proxies OR native/low-level C++ Binders that must
     * NEVER be wrapped by the generic dynamic IServiceManager interceptor.
     */
    private static final Set<String> DYNAMIC_SKIP_SERVICES = new HashSet<>(Arrays.asList(
            "activity", "activity_task", "activity_client", "package", "package_native",
            "location", "wifi", "phone", "iphonesubinfo", "device_identifiers",
            "telephony.registry", "notification", "content", "window",
            "SurfaceFlinger", "SurfaceFlingerAIDL", "sensorservice", "input", "inputflinger",
            "gpu", "display.qservice", "media.camera", "media.player", "media.audio_flinger",
            "media.audio_policy", "media.extractor", "media.codec", "media.resource_manager",
            "media.metrics", "drm.drmManager", "keystore", "android.security.keystore",
            "webviewupdate", "processinfo", "meminfo", "cpuinfo", "gfxinfo", "dbinfo",
            "diskstats", "netd", "vold", "installd", "storaged", "logd", "incidentd",
            "statsd", "wificond", "binder_calls_stats", "perfetto", "tracing.proxy",
            "tombstoned", "adbd", "suspend_control", "suspend_control_internal",
            "hwservicemanager", "servicemanager", "manager"
    ));

    private static final String[][] SERVICES = new String[][]{
            {Context.APP_OPS_SERVICE, "com.android.internal.app.IAppOpsService$Stub"},
            {Context.ALARM_SERVICE, "android.app.IAlarmManager$Stub"},
            {Context.JOB_SCHEDULER_SERVICE, "android.app.job.IJobScheduler$Stub"},
            {Context.CONNECTIVITY_SERVICE, "android.net.IConnectivityManager$Stub"},
            {Context.AUDIO_SERVICE, "android.media.IAudioService$Stub"},
            {Context.MEDIA_SESSION_SERVICE, "android.media.session.ISessionManager$Stub"},
            {"media_communication", "android.media.IMediaCommunicationService$Stub"},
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
            {"legacy_permission", "android.permission.ILegacyPermissionManager$Stub"},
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
            {"network_score", "android.net.INetworkScoreService$Stub"},
            {"connectivity_diagnostics", "android.net.IConnectivityDiagnosticsManager$Stub"},
            {"ipsec", "android.net.IIpSecService$Stub"},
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
            {"textclassification", "android.service.textclassifier.ITextClassifierService$Stub"},
            {"dropbox", "com.android.internal.os.IDropBoxManagerService$Stub"},
            {"crossprofileapps", "android.content.pm.ICrossProfileApps$Stub"},
            {"virtualdevice", "android.companion.virtual.IVirtualDeviceManager$Stub"},
            {"isub", "com.android.internal.telephony.ISub$Stub"},
            {"telephony_ims", "android.telephony.ims.aidl.IImsRcsController$Stub"},
            {"econtroller", "com.android.internal.telephony.euicc.IEuiccController$Stub"},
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
            {"carrier_config", "android.telephony.ICarrierConfigLoader$Stub"},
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
            {"deviceidle", "android.os.IDeviceIdleController$Stub"},
            {"batterystats", "com.android.internal.app.IBatteryStats$Stub"},
            {"trust", "android.app.trust.ITrustManager$Stub"},
            {"voiceinteraction", "com.android.internal.app.IVoiceInteractionManagerService$Stub"},
            {"speech_recognition", "android.speech.IRecognitionServiceManager$Stub"},
            {"translation", "android.view.translation.ITranslationManager$Stub"},
            {"smartspace", "android.app.smartspace.ISmartspaceManager$Stub"},
            {"search_ui", "android.app.search.ISearchUiManager$Stub"},
            {"music_recognition", "android.media.musicrecognition.IMusicRecognitionManager$Stub"},
            {"overlay", "android.content.om.IOverlayManager$Stub"},
            {"system_config", "android.os.ISystemConfig$Stub"},
            {"statsmanager", "android.os.IStatsManagerService$Stub"},
            {"safety_center", "android.safetycenter.ISafetyCenterManager$Stub"},
            {"device_lock", "android.devicelock.IDeviceLockService$Stub"},
            {"healthconnect", "android.health.connect.aidl.IHealthConnectService$Stub"},
            {"adservices", "android.adservices.common.IAdServicesCommonService$Stub"},
            {"contextual_search", "android.app.contextualsearch.IContextualSearchManager$Stub"},
            {"wearable_sensing", "android.app.wearable.IWearableSensingManager$Stub"},
            {"on_device_intelligence", "android.app.ondeviceintelligence.IOnDeviceIntelligenceManager$Stub"},
            {"ambient_context", "android.app.ambientcontext.IAmbientContextManager$Stub"},
            {"device_state", "android.hardware.devicestate.IDeviceStateManager$Stub"},
            {"lights", "android.hardware.lights.ILightsManager$Stub"},
            {"uwb", "android.uwb.IUwbAdapter$Stub"},
            {"time_detector", "android.app.timedetector.ITimeDetectorService$Stub"},
            {"time_zone_detector", "android.app.timezonedetector.ITimeZoneDetectorService$Stub"},
            {"contexthub", "android.hardware.location.IContextHubService$Stub"},
            {"platform_compat", "com.android.internal.compat.IPlatformCompat$Stub"},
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
        boolean dynamicInstalled = installDynamicServiceManagerHook();
        Log.i(TAG, "Installed package/AttributionSource sanitizer on " + hooked
                + " system services + dynamic IServiceManager=" + dynamicInstalled
                + " (API " + Build.VERSION.SDK_INT + ").");
    }

    /**
     * Wraps ServiceManager.sServiceManager (android.os.IServiceManager) so ANY future Android 7~17
     * or OEM-specific Java AIDL system service resolved via ServiceManager.getService / checkService /
     * getService2 / checkService2 is automatically sanitized on first lookup without needing a hardcoded entry!
     */
    private static boolean installDynamicServiceManagerHook() {
        try {
            Class<?> smClass = ReflectUtils.findClass("android.os.ServiceManager");
            if (smClass == null) return false;
            Object rawSm = ReflectUtils.invokeStatic(smClass, "getIServiceManager", new Class<?>[0]);
            if (rawSm == null || Proxy.isProxyClass(rawSm.getClass())) return false;
            Class<?>[] ifaces = rawSm.getClass().getInterfaces();
            if (ifaces.length == 0) return false;

            Object smProxy = Proxy.newProxyInstance(
                    rawSm.getClass().getClassLoader(),
                    ifaces,
                    (proxy, method, args) -> {
                        Object res;
                        try {
                            res = method.invoke(rawSm, args);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                        if (res == null || Boolean.TRUE.equals(sInDynamicWrap.get())) {
                            return res;
                        }
                        String mName = method.getName();
                        if (("getService".equals(mName) || "checkService".equals(mName)
                                || "getService2".equals(mName) || "checkService2".equals(mName))
                                && args != null && args.length > 0 && args[0] instanceof String) {
                            String svcName = (String) args[0];
                            if (!DYNAMIC_SKIP_SERVICES.contains(svcName)) {
                                if (res instanceof IBinder) {
                                    return maybeWrapDynamicBinder(smClass, svcName, (IBinder) res);
                                } else if ("android.os.ServiceWithMetadata".equals(res.getClass().getName())) {
                                    Object inner = ReflectUtils.getFieldValue(res, "service");
                                    if (inner instanceof IBinder) {
                                        IBinder wrapped = maybeWrapDynamicBinder(smClass, svcName, (IBinder) inner);
                                        if (wrapped != inner) {
                                            ReflectUtils.setFieldValue(res, "service", wrapped);
                                        }
                                    }
                                }
                            }
                        }
                        return res;
                    }
            );
            return ReflectUtils.setStaticFieldValue(smClass, "sServiceManager", smProxy);
        } catch (Throwable t) {
            Log.w(TAG, "installDynamicServiceManagerHook fallback: " + t.getMessage());
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static IBinder maybeWrapDynamicBinder(Class<?> smClass, String svcName, IBinder rawBinder) {
        if (rawBinder == null || rawBinder instanceof Binder || Proxy.isProxyClass(rawBinder.getClass())) {
            return rawBinder;
        }
        sInDynamicWrap.set(Boolean.TRUE);
        try {
            Map<String, IBinder> cache = (Map<String, IBinder>) ReflectUtils.getStaticFieldValue(smClass, "sCache");
            if (cache != null) {
                IBinder existing = cache.get(svcName);
                if (existing != null && Proxy.isProxyClass(existing.getClass())) {
                    return existing;
                }
            }
            String desc = rawBinder.getInterfaceDescriptor();
            if (desc == null || desc.isEmpty() || !desc.contains(".") || desc.contains("/")) {
                return rawBinder;
            }
            if (isExcludedDescriptor(desc)) {
                return rawBinder;
            }
            if (rawBinder.queryLocalInterface(desc) != null) {
                return rawBinder;
            }
            Class<?> stubClass = ReflectUtils.findClass(desc + "$Stub");
            if (stubClass == null) {
                // Native C++ / HIDL / NDK Binder service (no Java AIDL Stub) -> leave completely untouched!
                return rawBinder;
            }
            Object rawIface = ReflectUtils.invokeStatic(stubClass, "asInterface", new Class<?>[]{IBinder.class}, rawBinder);
            if (rawIface == null) return rawBinder;
            Class<?>[] ifaces = rawIface.getClass().getInterfaces();
            if (ifaces.length == 0) return rawBinder;

            Object proxiedIface = Proxy.newProxyInstance(
                    rawIface.getClass().getClassLoader(),
                    ifaces,
                    (p, m, a) -> invokeSanitized(rawIface, m, a)
            );
            IBinder proxyBinder = (IBinder) Proxy.newProxyInstance(
                    IBinder.class.getClassLoader(),
                    new Class<?>[]{IBinder.class},
                    (p, m, a) -> {
                        if ("queryLocalInterface".equals(m.getName())) {
                            return proxiedIface;
                        }
                        try {
                            return m.invoke(rawBinder, a);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
            );
            if (cache != null) {
                cache.put(svcName, proxyBinder);
            }
            Log.i(TAG, "Auto-sanitized dynamic Java Binder service: " + svcName + " (" + desc + ")");
            return proxyBinder;
        } catch (Throwable ignored) {
            return rawBinder;
        } finally {
            sInDynamicWrap.set(Boolean.FALSE);
        }
    }

    private static boolean isExcludedDescriptor(String desc) {
        return desc.startsWith("android.hardware.camera")
                || desc.startsWith("android.hardware.graphics")
                || desc.startsWith("android.gui.")
                || desc.startsWith("android.media.IAudioFlinger")
                || desc.startsWith("android.media.IAudioPolicyService")
                || desc.startsWith("android.media.IMediaPlayerService")
                || desc.startsWith("android.system.keystore")
                || desc.startsWith("android.security.keystore")
                || desc.equals("android.os.IServiceManager")
                || desc.equals("android.os.IProcessInfoService")
                || desc.equals("android.view.IWindowManager")
                || desc.equals("android.app.IActivityManager")
                || desc.equals("android.app.IActivityTaskManager")
                || desc.equals("android.app.IActivityClientController")
                || desc.equals("android.content.pm.IPackageManager")
                || desc.equals("android.content.IContentService")
                || desc.equals("android.location.ILocationManager")
                || desc.equals("android.net.wifi.IWifiManager")
                || desc.equals("com.android.internal.telephony.ITelephony")
                || desc.equals("com.android.internal.telephony.IPhoneSubInfo")
                || desc.equals("android.os.IDeviceIdentifiersPolicyService")
                || desc.equals("com.android.internal.telephony.ITelephonyRegistry")
                || desc.equals("android.app.INotificationManager");
    }

    /**
     * Wraps pre-cached static service handles inside singletons initialized before Application.attachBaseContext()
     * (e.g. DisplayManagerGlobal.sInstance.mDm, AccessibilityManager.sInstance.mService, AudioManager.sService).
     */
    private static void hookCachedManagerSingletons() {
        wrapSingletonField("android.hardware.display.DisplayManagerGlobal", "sInstance", "mDm");
        wrapSingletonField("android.view.accessibility.AccessibilityManager", "sInstance", "mService");
        wrapSingletonField("android.view.inputmethod.InputMethodManager", "sInstance", "mService");
        wrapStaticField("android.net.ConnectivityManager", "sService");
        wrapStaticField("android.media.AudioManager", "sService");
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
            Object res = method.invoke(raw, args);
            // Android 12+ ConnectivityManager.getNetworkCapabilities().getTransportInfo() exposes a real
            // WifiInfo object bypassing IWifiManager! Sanitize its BSSID/SSID whenever location/Wi-Fi mock is active.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && res instanceof NetworkCapabilities && core != null) {
                Object ti = ((NetworkCapabilities) res).getTransportInfo();
                if (ti instanceof WifiInfo) {
                    WifiAndDeviceProxy.sanitizeWifiInfoIfNeeded((WifiInfo) ti, core);
                }
            }
            return res;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getTargetException();
            // Safety net: if a system service rejects a nested Parcelable containing targetPkg with a
            // cross-UID SecurityException, degrade gracefully to an empty typed default instead of crashing!
            if (cause instanceof SecurityException && core != null && core.isTargetConfigured()) {
                String msg = cause.getMessage();
                if (msg != null && (msg.contains("does not belong to")
                        || msg.contains("not in uid")
                        || msg.contains("Calling package")
                        || msg.contains("Permission Denial")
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
