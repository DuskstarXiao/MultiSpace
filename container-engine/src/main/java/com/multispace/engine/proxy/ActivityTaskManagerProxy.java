package com.multispace.engine.proxy;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.AndroidVersionCompat;
import com.multispace.engine.compat.ReflectUtils;
import com.multispace.engine.host.VirtualPackageParser;
import com.multispace.engine.host.VirtualProcessManager;

import java.lang.reflect.Proxy;

/**
 * Hooks IActivityTaskManager (ActivityTaskManager.IActivityTaskManagerSingleton) on Android 10 (API 29)+.
 * On Android 10+, Activity launch calls go through ATMS rather than AMS.
 */
public final class ActivityTaskManagerProxy {
    private static final String TAG = "MS_ATMProxy";

    private ActivityTaskManagerProxy() {}

    public static void install() {
        if (Build.VERSION.SDK_INT < AndroidVersionCompat.API_Q) return;
        try {
            Class<?> atmClass = ReflectUtils.findClass("android.app.ActivityTaskManager");
            if (atmClass == null) return;

            Object singleton = ReflectUtils.getStaticFieldValue(atmClass, "IActivityTaskManagerSingleton");
            if (singleton == null) return;

            ReflectUtils.invoke(singleton, "get", new Class<?>[0]);
            Object rawAtm = ReflectUtils.getFieldValue(singleton, "mInstance");
            if (rawAtm == null) return;

            Object proxy = Proxy.newProxyInstance(
                    rawAtm.getClass().getClassLoader(),
                    rawAtm.getClass().getInterfaces(),
                    (p, method, args) -> {
                        VirtualCore core = VirtualCore.get();
                        if (core != null && core.isTargetConfigured() && args != null) {
                            String shellPkg = core.getShellPackageName();
                            String targetPkg = core.getTargetPackageName();
                            for (int i = 0; i < args.length; i++) {
                                if (targetPkg.equals(args[i])) {
                                    args[i] = shellPkg;
                                }
                            }
                            String mName = method.getName();
                            if (mName.startsWith("startActivity")) {
                                if (ActivityManagerProxy.Handler.shouldNeutralizeAdStart(args, core)) {
                                    return 0;
                                }
                                if (!ActivityManagerProxy.Handler.maybeRewriteCameraProtectIntent(args, core)) {
                                    rewriteIntentArgs(args, core);
                                }
                            }
                        }
                        try {
                            return method.invoke(rawAtm, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
            );
            ReflectUtils.setFieldValue(singleton, "mInstance", proxy);
            Log.i(TAG, "IActivityTaskManagerProxy installed (API " + Build.VERSION.SDK_INT + ").");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to install IActivityTaskManagerProxy", t);
        }
    }

    private static void rewriteIntentArgs(Object[] args, VirtualCore core) {
        VirtualPackageParser parser = core.getPackageParser();
        VirtualProcessManager pm = core.getProcessManager();
        String targetPkg = core.getTargetPackageName();

        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof Intent) {
                Intent intent = (Intent) args[i];
                if (intent.hasExtra(VirtualProcessManager.EXTRA_TARGET_INTENT)) return;
                ActivityInfo ai = ActivityManagerProxy.Handler.resolveTargetActivity(intent, parser, targetPkg);
                if (ai != null) {
                    args[i] = pm.wrapActivityIntent(intent, ai);
                    return;
                }
            } else if (args[i] instanceof Intent[]) {
                Intent[] intents = (Intent[]) args[i];
                for (int j = 0; j < intents.length; j++) {
                    if (intents[j] != null && !intents[j].hasExtra(VirtualProcessManager.EXTRA_TARGET_INTENT)) {
                        ActivityInfo ai = ActivityManagerProxy.Handler.resolveTargetActivity(intents[j], parser, targetPkg);
                        if (ai != null) {
                            intents[j] = pm.wrapActivityIntent(intents[j], ai);
                        }
                    }
                }
            }
        }
    }
}
