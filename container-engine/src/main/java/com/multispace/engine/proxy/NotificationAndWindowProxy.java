package com.multispace.engine.proxy;

import android.app.NotificationManager;
import android.content.Context;
import android.util.Log;
import android.view.WindowManager;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.AndroidVersionCompat;
import com.multispace.engine.compat.ReflectUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Hooks INotificationManager (Toast & Notifications) and IWindowManager / IWindowSession
 * so that Toast.show(), Dialog/PopupWindow addToDisplayAsUser(), and NotificationManager.notify()
 * pass the clone shell's packageName to WindowManagerService & NotificationManagerService
 * instead of triggering "SecurityException: Package <target> not in UID <shellUid>" on Android 11~16.
 */
public final class NotificationAndWindowProxy {
    private static final String TAG = "MS_NotifWinProxy";

    private NotificationAndWindowProxy() {}

    public static void install() {
        installNotificationProxy();
        installWindowSessionProxy();
    }

    private static void installNotificationProxy() {
        try {
            // 1. Hook ServiceManager cache entry for "notification"
            ServiceManagerHook.hookService(
                    Context.NOTIFICATION_SERVICE,
                    "android.app.INotificationManager$Stub",
                    raw -> (proxy, method, args) -> handleBinderCall(raw, method, args)
            );
            // 2. Patch cached static sService on NotificationManager & Toast if already resolved
            Object nmRaw = ReflectUtils.invokeStatic(NotificationManager.class, "getService", new Class<?>[0]);
            if (nmRaw != null && !Proxy.isProxyClass(nmRaw.getClass())) {
                Object nmProxy = Proxy.newProxyInstance(
                        nmRaw.getClass().getClassLoader(),
                        nmRaw.getClass().getInterfaces(),
                        (p, m, a) -> handleBinderCall(nmRaw, m, a)
                );
                ReflectUtils.setStaticFieldValue(NotificationManager.class, "sService", nmProxy);
                ReflectUtils.setStaticFieldValue(android.widget.Toast.class, "sService", nmProxy);
            }
            Log.i(TAG, "INotificationManager & Toast proxy installed.");
        } catch (Throwable t) {
            Log.w(TAG, "installNotificationProxy warning", t);
        }
    }

    private static void installWindowSessionProxy() {
        try {
            Class<?> wmgClass = ReflectUtils.findClass("android.view.WindowManagerGlobal");
            if (wmgClass == null) return;

            // Force-init sWindowSession and wrap it so every LayoutParams.packageName is sanitized
            Object rawSession = ReflectUtils.invokeStatic(wmgClass, "getWindowSession", new Class<?>[0]);
            if (rawSession != null && !Proxy.isProxyClass(rawSession.getClass())) {
                Object proxySession = Proxy.newProxyInstance(
                        rawSession.getClass().getClassLoader(),
                        rawSession.getClass().getInterfaces(),
                        (p, m, a) -> handleWindowSessionCall(rawSession, m, a)
                );
                ReflectUtils.setStaticFieldValue(wmgClass, "sWindowSession", proxySession);
                Log.i(TAG, "IWindowSession proxy installed.");
            }

            // Also wrap IWindowManager.openSession() so any future session instance is wrapped too
            Object rawWm = ReflectUtils.invokeStatic(wmgClass, "getWindowManagerService", new Class<?>[0]);
            if (rawWm != null && !Proxy.isProxyClass(rawWm.getClass())) {
                Object proxyWm = Proxy.newProxyInstance(
                        rawWm.getClass().getClassLoader(),
                        rawWm.getClass().getInterfaces(),
                        (p, m, a) -> {
                            Object res = handleBinderCall(rawWm, m, a);
                            if ("openSession".equals(m.getName()) && res != null && !Proxy.isProxyClass(res.getClass())) {
                                return Proxy.newProxyInstance(
                                        res.getClass().getClassLoader(),
                                        res.getClass().getInterfaces(),
                                        (sp, sm, sa) -> handleWindowSessionCall(res, sm, sa)
                                );
                            }
                            return res;
                        }
                );
                ReflectUtils.setStaticFieldValue(wmgClass, "sWindowManagerService", proxyWm);
            }
        } catch (Throwable t) {
            Log.w(TAG, "installWindowSessionProxy warning", t);
        }
    }

    private static Object handleWindowSessionCall(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core != null && core.isTargetConfigured() && args != null) {
            String targetPkg = core.getTargetPackageName();
            String shellPkg = core.getShellPackageName();
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (arg instanceof WindowManager.LayoutParams) {
                    WindowManager.LayoutParams lp = (WindowManager.LayoutParams) arg;
                    if (lp.packageName == null || targetPkg.equals(lp.packageName)) {
                        lp.packageName = shellPkg;
                    }
                } else if (targetPkg.equals(arg)) {
                    args[i] = shellPkg;
                }
            }
        }
        return invokeRaw(raw, method, args);
    }

    private static Object handleBinderCall(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core != null && core.isTargetConfigured() && args != null) {
            String targetPkg = core.getTargetPackageName();
            String shellPkg = core.getShellPackageName();
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                if (targetPkg.equals(arg)) {
                    args[i] = shellPkg;
                } else if (arg != null && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                    AndroidVersionCompat.fixAttributionSource(arg, shellPkg);
                }
            }
        }
        return invokeRaw(raw, method, args);
    }

    private static Object invokeRaw(Object raw, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(raw, args);
        } catch (InvocationTargetException e) {
            throw e.getTargetException();
        }
    }
}
