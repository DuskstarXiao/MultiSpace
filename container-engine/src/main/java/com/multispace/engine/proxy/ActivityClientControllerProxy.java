package com.multispace.engine.proxy;

import android.os.Build;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.AndroidVersionCompat;
import com.multispace.engine.compat.ReflectUtils;

import java.lang.reflect.Proxy;

/**
 * Hooks IActivityClientController (ActivityClient.INTERFACE_SINGLETON) on Android 12 (API 31)+.
 * Handles client-initiated Activity callbacks (finishActivity, getCallingPackage, setTaskDescription).
 */
public final class ActivityClientControllerProxy {
    private static final String TAG = "MS_ACCProxy";

    private ActivityClientControllerProxy() {}

    public static void install() {
        if (Build.VERSION.SDK_INT < AndroidVersionCompat.API_S) return;
        try {
            Class<?> acClass = ReflectUtils.findClass("android.app.ActivityClient");
            if (acClass == null) return;

            Object singleton = ReflectUtils.getStaticFieldValue(acClass, "INTERFACE_SINGLETON");
            if (singleton == null) return;

            ReflectUtils.invoke(singleton, "get", new Class<?>[0]);
            Object rawAcc = ReflectUtils.getFieldValue(singleton, "mKnownInstance");
            if (rawAcc == null) {
                rawAcc = ReflectUtils.getFieldValue(singleton, "mInstance");
            }
            if (rawAcc == null) return;

            final Object finalRaw = rawAcc;
            Object proxy = Proxy.newProxyInstance(
                    finalRaw.getClass().getClassLoader(),
                    finalRaw.getClass().getInterfaces(),
                    (p, method, args) -> {
                        VirtualCore core = VirtualCore.get();
                        String mName = method.getName();
                        SystemServicesSanitizerProxy.sanitizeArgs(args, core);
                        Object res;
                        try {
                            res = method.invoke(finalRaw, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                        if (core != null && core.isTargetConfigured() && "getCallingPackage".equals(mName)) {
                            if (core.getShellPackageName().equals(res)) {
                                return core.getTargetPackageName();
                            }
                        }
                        return res;
                    }
            );
            if (!ReflectUtils.setFieldValue(singleton, "mKnownInstance", proxy)) {
                ReflectUtils.setFieldValue(singleton, "mInstance", proxy);
            }
            Log.i(TAG, "IActivityClientControllerProxy installed (API " + Build.VERSION.SDK_INT + ").");
        } catch (Throwable t) {
            Log.w(TAG, "Failed to install IActivityClientControllerProxy", t);
        }
    }
}
