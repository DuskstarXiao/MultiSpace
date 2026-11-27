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

            if (args != null) {
                for (int i = 0; i < args.length; i++) {
                    if (targetPkg.equals(args[i])) {
                        args[i] = shellPkg;
                    } else if (args[i] != null && "android.content.AttributionSource".equals(args[i].getClass().getName())) {
                        AndroidVersionCompat.fixAttributionSource(args[i], shellPkg);
                    }
                }
            }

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

                case "getContentProvider": {
                    String auth = findAuthorityArg(args);
                    if (auth != null) {
                        // 1. Route target's own local ContentProvider directly to isolated in-process instance
                        Object localHolder = tryBuildLocalProviderHolder(auth, core);
                        if (localHolder != null) {
                            return localHolder;
                        }
                        // 2. Wrap ALL external system ContentProviders (settings, media, etc.)
                        //    to rewrite Android 12+ AttributionSource/callingPkg and spoof ANDROID_ID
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
                ContentProvider localCp = TargetAppLoader.getProvider(auth);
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

                final String targetPkg = core.getTargetPackageName();
                final String shellPkg = core.getShellPackageName();
                final boolean isSettings = "settings".equals(auth);

                Object proxyProvider = Proxy.newProxyInstance(
                        rawProvider.getClass().getClassLoader(),
                        rawProvider.getClass().getInterfaces(),
                        (p, m, a) -> {
                            // Fix AttributionSource and callingPackage string so Android 12+ AppOps check passes
                            if (a != null) {
                                for (int i = 0; i < a.length; i++) {
                                    if (targetPkg.equals(a[i])) {
                                        a[i] = shellPkg;
                                    } else if (a[i] != null && "android.content.AttributionSource".equals(a[i].getClass().getName())) {
                                        AndroidVersionCompat.fixAttributionSource(a[i], shellPkg);
                                    }
                                }
                            }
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
                ReflectUtils.setFieldValue(holder, "provider", proxyProvider);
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
            if (cn == null && targetPkg.equals(intent.getPackage())) {
                android.content.pm.ResolveInfo ri = parser.resolveActivityIntent(intent);
                if (ri != null && ri.activityInfo != null) {
                    return ri.activityInfo;
                }
            }
            return null;
        }
    }
}
