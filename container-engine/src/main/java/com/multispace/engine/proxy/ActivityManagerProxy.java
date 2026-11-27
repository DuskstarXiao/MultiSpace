package com.multispace.engine.proxy;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.AndroidVersionCompat;
import com.multispace.engine.compat.ReflectUtils;
import com.multispace.engine.hook.TargetAppLoader;
import com.multispace.engine.host.VirtualPackageParser;
import com.multispace.engine.host.VirtualProcessManager;
import com.multispace.protocol.DeviceProfile;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

/**
 * Hooks IActivityManager (ActivityManager.IActivityManagerSingleton).
 * Intercepts Service, Broadcast, ContentProvider (local target providers + Settings ANDROID_ID),
 * process list, and (API 24~28) startActivity.
 */
public final class ActivityManagerProxy {
    private static final String TAG = "MS_AMProxy";

    private ActivityManagerProxy() {}

    public static void install() {
        try {
            Object singleton;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                singleton = ReflectUtils.getStaticFieldValue(ActivityManager.class, "IActivityManagerSingleton");
            } else {
                Class<?> amn = ReflectUtils.findClass("android.app.ActivityManagerNative");
                singleton = ReflectUtils.getStaticFieldValue(amn, "gDefault");
            }
            if (singleton == null) return;

            ReflectUtils.invoke(singleton, "get", new Class<?>[0]);
            Object rawAm = ReflectUtils.getFieldValue(singleton, "mInstance");
            if (rawAm == null) return;

            Object proxy = Proxy.newProxyInstance(
                    rawAm.getClass().getClassLoader(),
                    rawAm.getClass().getInterfaces(),
                    new Handler(rawAm)
            );
            ReflectUtils.setFieldValue(singleton, "mInstance", proxy);
            Log.i(TAG, "IActivityManagerProxy installed.");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to install IActivityManagerProxy", t);
        }
        hookCachedContentProviders();
    }

    /**
     * Wraps IContentProvider instances that were already cached BEFORE VirtualCore.installAllHooks()
     * ran — most critically Settings.Global / Secure / System / Config (accessed during
     * ActivityThread.handleBindApplication on OEM Android 14~16 ROMs) and ActivityThread.mProviderMap.
     * Prevents "SecurityException: Package <target> does not belong to <shellUid>" inside
     * Activity.attach() -> PhoneWindow.<init>() -> Settings.Global.getInt()!
     */
    @SuppressWarnings("unchecked")
    public static void hookCachedContentProviders() {
        VirtualCore core = VirtualCore.get();
        if (core == null || !core.isTargetConfigured()) return;
        int wrapped = 0;

        // 0. Ensure Settings.Global / Secure / System holders are initialized using the shell's own
        //    valid Context so their cached IContentProvider handles exist and get wrapped immediately.
        try {
            android.content.ContentResolver hostCr = core.getHostContext().getContentResolver();
            android.provider.Settings.Global.getString(hostCr, android.provider.Settings.Global.AIRPLANE_MODE_ON);
            android.provider.Settings.Secure.getString(hostCr, android.provider.Settings.Secure.ANDROID_ID);
            android.provider.Settings.System.getString(hostCr, android.provider.Settings.System.SCREEN_BRIGHTNESS);
        } catch (Throwable ignored) {}

        // 1. Scan ALL static fields of Settings.* (including OEM Settings classes) for any
        //    ContentProviderHolder / NameValueCache / IContentProvider and wrap their provider handles.
        String[] settingsClasses = new String[]{
                "android.provider.Settings$Global",
                "android.provider.Settings$Secure",
                "android.provider.Settings$System",
                "android.provider.Settings$Config",
                "android.provider.Settings",
                "android.provider.MiuiSettings$Global",
                "android.provider.MiuiSettings$Secure",
                "android.provider.MiuiSettings$System"
        };
        for (String clsName : settingsClasses) {
            try {
                Class<?> cls = ReflectUtils.findClass(clsName);
                if (cls == null) continue;
                for (java.lang.reflect.Field f : cls.getDeclaredFields()) {
                    if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    Object val = f.get(null);
                    if (val == null) continue;
                    String typeName = val.getClass().getName();
                    if (typeName.contains("ContentProviderHolder")) {
                        if (wrapSettingsHolder(val, core)) wrapped++;
                    } else if (typeName.contains("NameValueCache")) {
                        Object cacheHolder = ReflectUtils.getFieldValue(val, "mProviderHolder");
                        if (wrapSettingsHolder(cacheHolder, core)) wrapped++;
                        for (java.lang.reflect.Field nf : val.getClass().getDeclaredFields()) {
                            nf.setAccessible(true);
                            Object nv = nf.get(val);
                            if (nv != null && nv != cacheHolder && nv.getClass().getName().contains("ContentProviderHolder")) {
                                if (wrapSettingsHolder(nv, core)) wrapped++;
                            }
                        }
                    } else if (typeName.contains("ContentProviderProxy") || typeName.contains("IContentProvider")) {
                        if (!Proxy.isProxyClass(val.getClass())) {
                            Object wrappedCp = wrapRawIContentProvider(val, "settings", core);
                            if (wrappedCp != null && wrappedCp != val) {
                                f.set(null, wrappedCp);
                                wrapped++;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        // 2. Wrap every already-cached ProviderClientRecord in ActivityThread.mProviderMap
        try {
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
            if (at != null) {
                Object mapObj = ReflectUtils.getFieldValue(at, "mProviderMap");
                if (mapObj instanceof java.util.Map) {
                    java.util.Map<?, ?> map = (java.util.Map<?, ?>) mapObj;
                    for (Object rec : map.values()) {
                        if (rec == null) continue;
                        String auth = extractAuthorityFromProviderRecord(rec);
                        Object rawP = ReflectUtils.getFieldValue(rec, "mProvider");
                        if (rawP != null && !Proxy.isProxyClass(rawP.getClass())) {
                            Object wrappedP = wrapRawIContentProvider(rawP, auth, core);
                            if (wrappedP != null && wrappedP != rawP) {
                                ReflectUtils.setFieldValue(rec, "mProvider", wrappedP);
                                wrapped++;
                            }
                        }
                        Object holder = ReflectUtils.getFieldValue(rec, "mHolder");
                        if (holder != null) {
                            Object holderP = ReflectUtils.getFieldValue(holder, "provider");
                            if (holderP != null && !Proxy.isProxyClass(holderP.getClass())) {
                                Object wrappedP = wrapRawIContentProvider(holderP, auth, core);
                                if (wrappedP != null && wrappedP != holderP) {
                                    ReflectUtils.setFieldValue(holder, "provider", wrappedP);
                                    wrapped++;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "hookCachedContentProviders mProviderMap warning", t);
        }

        if (wrapped > 0) {
            Log.i(TAG, "Wrapped " + wrapped + " pre-cached IContentProvider handles (Settings / mProviderMap).");
        }
    }

    private static boolean wrapSettingsHolder(Object settingsHolder, VirtualCore core) {
        if (settingsHolder == null) return false;
        boolean changed = false;
        Object rawCp = ReflectUtils.getFieldValue(settingsHolder, "mContentProvider");
        if (rawCp != null && !Proxy.isProxyClass(rawCp.getClass())) {
            Object wrappedCp = wrapRawIContentProvider(rawCp, "settings", core);
            if (wrappedCp != null && wrappedCp != rawCp) {
                changed |= ReflectUtils.setFieldValue(settingsHolder, "mContentProvider", wrappedCp);
            }
        }
        // Fallback field scan in case an OEM or Android 16+ renamed mContentProvider
        try {
            Class<?> icpClass = ReflectUtils.findClass("android.content.IContentProvider");
            for (java.lang.reflect.Field f : settingsHolder.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(settingsHolder);
                if (v == null || Proxy.isProxyClass(v.getClass())) continue;
                boolean isIcp = (icpClass != null && icpClass.isInstance(v))
                        || v.getClass().getName().contains("ContentProviderProxy");
                if (isIcp) {
                    Object wrappedCp = wrapRawIContentProvider(v, "settings", core);
                    if (wrappedCp != null && wrappedCp != v) {
                        f.set(settingsHolder, wrappedCp);
                        changed = true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return changed;
    }

    private static String extractAuthorityFromProviderRecord(Object rec) {
        try {
            Object names = ReflectUtils.getFieldValue(rec, "mNames");
            if (names instanceof String[] && ((String[]) names).length > 0) {
                return ((String[]) names)[0];
            }
            Object holder = ReflectUtils.getFieldValue(rec, "mHolder");
            if (holder != null) {
                Object info = ReflectUtils.getFieldValue(holder, "info");
                if (info instanceof ProviderInfo && ((ProviderInfo) info).authority != null) {
                    return ((ProviderInfo) info).authority;
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    static Object wrapRawIContentProvider(Object rawProvider, String auth, VirtualCore core) {
        if (rawProvider == null || Proxy.isProxyClass(rawProvider.getClass())) return rawProvider;
        try {
            Class<?>[] ifaces = rawProvider.getClass().getInterfaces();
            if (ifaces.length == 0) {
                Class<?> icp = ReflectUtils.findClass("android.content.IContentProvider");
                if (icp == null) return rawProvider;
                ifaces = new Class<?>[]{icp};
            }
            final boolean isSettings = "settings".equals(auth);
            return Proxy.newProxyInstance(
                    rawProvider.getClass().getClassLoader(),
                    ifaces,
                    (p, m, a) -> {
                        SystemServicesSanitizerProxy.sanitizeArgs(a, core);
                        if (isSettings && "call".equals(m.getName()) && a != null) {
                            DeviceProfile dev = core.getEnvStore().loadConfig().getDevice();
                            if (dev.getEnabled() && !dev.getAndroidId().isEmpty()) {
                                boolean isGetSecure = false;
                                boolean isAndroidId = false;
                                for (Object arg : a) {
                                    if ("GET_secure".equals(arg)) isGetSecure = true;
                                    if ("android_id".equals(arg)) isAndroidId = true;
                                }
                                if (isGetSecure && isAndroidId) {
                                    Bundle fake = new Bundle();
                                    fake.putString("value", dev.getAndroidId());
                                    return fake;
                                }
                            }
                        }
                        try {
                            return m.invoke(rawProvider, a);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
            );
        } catch (Throwable t) {
            Log.w(TAG, "wrapRawIContentProvider failed for " + auth, t);
            return rawProvider;
        }
    }

    static final class Handler implements InvocationHandler {
        private final Object raw;

        Handler(Object raw) {
            this.raw = raw;
        }

        private Object invokeRaw(Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(raw, args);
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            VirtualCore core = VirtualCore.get();
            if (core == null || !core.isTargetConfigured()) {
                return invokeRaw(method, args);
            }

            String shellPkg = core.getShellPackageName();
            String targetPkg = core.getTargetPackageName();

            SystemServicesSanitizerProxy.sanitizeArgs(args, core);

            switch (name) {
                case "startActivity":
                case "startActivityAsUser":
                    if (shouldNeutralizeAdStart(args, core)) {
                        return 0;
                    }
                    rewriteActivityIntentArg(args, core);
                    break;

                case "startService":
                case "bindService":
                case "bindIsolatedService":
                case "bindServiceInstance":
                    rewriteServiceIntentArg(args, core);
                    break;

                case "registerReceiver":
                case "registerReceiverWithFeature":
                    fixAndroid14ReceiverFlags(args);
                    break;

                case "broadcastIntent":
                case "broadcastIntentWithFeature":
                    rewriteBroadcastIntentPackage(args, targetPkg, shellPkg);
                    break;

                case "getIntentSender":
                case "getIntentSenderWithFeature":
                case "getIntentSenderWithSourceToken":
                    if (args != null && args.length > 1) {
                        Object pkgArg = args[1];
                        if (pkgArg == null || (pkgArg instanceof String && (((String) pkgArg).isEmpty() || targetPkg.equals(pkgArg)))) {
                            args[1] = shellPkg;
                        }
                    }
                    break;

                case "getContentProvider":
                case "getContentProviderExternal": {
                    String auth = "getContentProviderExternal".equals(name)
                            ? (args != null && args.length > 0 && args[0] instanceof String ? (String) args[0] : null)
                            : findAuthorityArg(args);
                    if (auth != null) {
                        // 1. Route target's own local ContentProvider directly to isolated in-process instance
                        Object localHolder = tryBuildLocalProviderHolder(auth, core);
                        if (localHolder != null) {
                            return localHolder;
                        }
                        // If the authority belongs to the target app (non-exported host UID) and failed to
                        // instantiate locally, return null rather than letting AMS throw cross-UID SecurityException!
                        if (core.getPackageParser().findProviderByAuthority(auth) != null) {
                            Log.w(TAG, "Blocked cross-UID fallback for target-owned provider: " + auth);
                            return null;
                        }
                        // 2. Wrap ALL external system ContentProviders (settings, media, etc.)
                        //    to rewrite Android 12~16 AttributionSource/callingPkg and spoof ANDROID_ID
                        Object holder = invokeRaw(method, args);
                        wrapExternalProviderHolder(holder, auth, core);
                        return holder;
                    }
                    break;
                }

                case "getRunningAppProcesses": {
                    Object res = invokeRaw(method, args);
                    if (res instanceof List) {
                        @SuppressWarnings("unchecked")
                        List<ActivityManager.RunningAppProcessInfo> procs =
                                (List<ActivityManager.RunningAppProcessInfo>) res;
                        for (ActivityManager.RunningAppProcessInfo info : procs) {
                            if (info.processName != null && info.processName.startsWith(shellPkg + ":p")) {
                                info.processName = targetPkg;
                                info.pkgList = new String[]{targetPkg};
                            }
                        }
                    }
                    return res;
                }

                default:
                    break;
            }

            return invokeRaw(method, args);
        }

        private String findAuthorityArg(Object[] args) {
            if (args == null) return null;
            // API 29+: getContentProvider(IApplicationThread, String callingPkg, String name, int userId, boolean stable)
            // API 24-28: getContentProvider(IApplicationThread, String name, int userId, boolean stable)
            if (Build.VERSION.SDK_INT >= AndroidVersionCompat.API_Q && args.length >= 3 && args[2] instanceof String) {
                return (String) args[2];
            }
            if (args.length >= 2 && args[1] instanceof String) {
                return (String) args[1];
            }
            return null;
        }

        private Object tryBuildLocalProviderHolder(String auth, VirtualCore core) {
            try {
                ContentProvider localCp = TargetAppLoader.getOrInstallProviderByAuthority(auth);
                if (localCp == null) return null;
                ProviderInfo pi = core.getPackageParser().findProviderByAuthority(auth);
                if (pi == null) return null;

                Object iProvider = ReflectUtils.invoke(localCp, "getIContentProvider", new Class<?>[0]);
                if (iProvider == null) return null;

                Class<?> holderClass = ReflectUtils.findClass("android.app.ContentProviderHolder");
                if (holderClass == null) {
                    holderClass = ReflectUtils.findClass("android.app.IActivityManager$ContentProviderHolder");
                }
                if (holderClass == null) return null;

                Object holder = ReflectUtils.newInstance(holderClass, new Class<?>[]{ProviderInfo.class}, pi);
                if (holder == null) return null;
                ReflectUtils.setFieldValue(holder, "provider", iProvider);
                ReflectUtils.setFieldValue(holder, "noReleaseNeeded", true);
                Log.i(TAG, "Routed local isolated ContentProvider: " + auth);
                return holder;
            } catch (Throwable t) {
                Log.w(TAG, "Local provider holder failed for " + auth, t);
                return null;
            }
        }

        private void wrapExternalProviderHolder(Object holder, String auth, VirtualCore core) {
            if (holder == null) return;
            try {
                Object rawProvider = ReflectUtils.getFieldValue(holder, "provider");
                if (rawProvider == null || Proxy.isProxyClass(rawProvider.getClass())) return;
                Object proxyProvider = wrapRawIContentProvider(rawProvider, auth, core);
                if (proxyProvider != null && proxyProvider != rawProvider) {
                    ReflectUtils.setFieldValue(holder, "provider", proxyProvider);
                }
            } catch (Throwable t) {
                Log.w(TAG, "wrapExternalProviderHolder failed for " + auth, t);
            }
        }

        static boolean shouldNeutralizeAdStart(Object[] args, VirtualCore core) {
            if (args == null || core == null) return false;
            for (Object arg : args) {
                if (arg instanceof Intent) {
                    if (AdBlockEngine.shouldBlockIntent((Intent) arg, core)) {
                        return true;
                    }
                }
            }
            return false;
        }

        static boolean maybeRewriteCameraProtectIntent(Object[] args, VirtualCore core) {
            if (args == null || core == null) return false;
            if (!core.getEnvStore().loadConfig().getCameraProtect().getEnabled()) return false;
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Intent) {
                    Intent orig = (Intent) args[i];
                    String act = orig.getAction();
                    if (android.provider.MediaStore.ACTION_IMAGE_CAPTURE.equals(act)
                            || "android.media.action.IMAGE_CAPTURE_SECURE".equals(act)) {
                        Intent proxyIntent = new Intent(orig);
                        // Clear ACTION_IMAGE_CAPTURE so ATMS does not reject startActivity with CAMERA Permission Denial
                        proxyIntent.setAction("com.multispace.action.CAMERA_PROTECT");
                        proxyIntent.setComponent(new ComponentName(
                                core.getShellPackageName(),
                                "com.multispace.engine.stub.StubCameraProxyActivity"
                        ));
                        args[i] = proxyIntent;
                        Log.i(TAG, "Intercepted camera capture intent -> StubCameraProxyActivity");
                        return true;
                    }
                }
            }
            return false;
        }

        private void rewriteActivityIntentArg(Object[] args, VirtualCore core) {
            if (args == null) return;
            if (maybeRewriteCameraProtectIntent(args, core)) return;
            VirtualPackageParser parser = core.getPackageParser();
            VirtualProcessManager pm = core.getProcessManager();
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Intent) {
                    Intent intent = (Intent) args[i];
                    if (intent.hasExtra(VirtualProcessManager.EXTRA_TARGET_INTENT)) return;
                    ActivityInfo ai = resolveTargetActivity(intent, parser, core.getTargetPackageName());
                    if (ai != null) {
                        args[i] = pm.wrapActivityIntent(intent, ai);
                        return;
                    }
                }
            }
        }

        private void rewriteServiceIntentArg(Object[] args, VirtualCore core) {
            if (args == null) return;
            VirtualPackageParser parser = core.getPackageParser();
            VirtualProcessManager pm = core.getProcessManager();
            String targetPkg = core.getTargetPackageName();
            for (int i = 0; i < args.length; i++) {
                if (args[i] instanceof Intent) {
                    Intent intent = (Intent) args[i];
                    ComponentName cn = intent.getComponent();
                    if (cn != null && targetPkg.equals(cn.getPackageName())) {
                        ServiceInfo si = parser.findServiceInfo(cn.getClassName());
                        String proc = si != null ? si.processName : targetPkg;
                        args[i] = pm.wrapServiceIntent(intent, targetPkg, cn.getClassName(), proc);
                        return;
                    }
                    if (cn == null && targetPkg.equals(intent.getPackage())) {
                        android.content.pm.ResolveInfo ri = parser.resolveServiceIntent(intent);
                        if (ri != null && ri.serviceInfo != null) {
                            String proc = ri.serviceInfo.processName != null ? ri.serviceInfo.processName : targetPkg;
                            args[i] = pm.wrapServiceIntent(intent, targetPkg, ri.serviceInfo.name, proc);
                            return;
                        }
                    }
                }
            }
        }

        private void rewriteBroadcastIntentPackage(Object[] args, String targetPkg, String shellPkg) {
            if (args == null) return;
            for (Object arg : args) {
                if (arg instanceof Intent) {
                    Intent intent = (Intent) arg;
                    if (targetPkg.equals(intent.getPackage())) {
                        intent.setPackage(shellPkg);
                    }
                    break;
                }
            }
        }

        private void fixAndroid14ReceiverFlags(Object[] args) {
            if (Build.VERSION.SDK_INT < AndroidVersionCompat.API_U || args == null || args.length == 0) {
                return;
            }
            int last = args.length - 1;
            if (args[last] instanceof Integer) {
                int flags = (Integer) args[last];
                if ((flags & 0x2) == 0 && (flags & 0x4) == 0) {
                    args[last] = flags | 0x2;
                }
            }
        }

        static ActivityInfo resolveTargetActivity(
                Intent intent,
                VirtualPackageParser parser,
                String targetPkg
        ) {
            ComponentName cn = intent.getComponent();
            if (cn != null && targetPkg.equals(cn.getPackageName())) {
                return parser.findActivityInfo(cn.getClassName());
            }
            if (cn == null && (targetPkg.equals(intent.getPackage()) || intent.getPackage() == null)) {
                android.content.pm.ResolveInfo ri = parser.resolveActivityIntent(intent);
                if (ri != null && ri.activityInfo != null && targetPkg.equals(ri.activityInfo.packageName)) {
                    return ri.activityInfo;
                }
            }
            return null;
        }
    }
}
