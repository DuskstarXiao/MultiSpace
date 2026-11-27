package com.multispace.engine.proxy;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.ReflectUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Hooks IContentService (ServiceManager["content"] & ContentResolver.sContentService)
 * so ContentResolver.registerContentObserver() / unregisterContentObserver() / notifyChange()
 * targeting the cloned app's own non-exported ContentProviders run cleanly inside the sandbox
 * instead of throwing "SecurityException: Permission Denial: opening provider ... not exported from UID <hostTargetUid>".
 */
public final class ContentServiceProxy {
    private static final String TAG = "MS_ContentSvcProxy";

    private static final class ObserverEntry {
        final Uri uri;
        final boolean notifyForDescendants;
        final Object iContentObserver;

        ObserverEntry(Uri uri, boolean notifyForDescendants, Object iContentObserver) {
            this.uri = uri;
            this.notifyForDescendants = notifyForDescendants;
            this.iContentObserver = iContentObserver;
        }

        boolean matches(Uri changed) {
            if (uri == null || changed == null) return false;
            if (uri.equals(changed)) return true;
            if (!notifyForDescendants) return false;
            String baseStr = uri.toString();
            String changedStr = changed.toString();
            return changedStr.startsWith(baseStr);
        }
    }

    private static final CopyOnWriteArrayList<ObserverEntry> LOCAL_OBSERVERS = new CopyOnWriteArrayList<>();

    private ContentServiceProxy() {}

    public static void install() {
        try {
            // 1. Hook ServiceManager.sCache["content"]
            ServiceManagerHook.hookService(
                    "content",
                    "android.content.IContentService$Stub",
                    raw -> (proxy, method, args) -> handle(raw, method, args)
            );
            // 2. Patch cached static ContentResolver.sContentService if already initialized
            Object rawCs = ReflectUtils.invokeStatic(ContentResolver.class, "getContentService", new Class<?>[0]);
            if (rawCs != null && !Proxy.isProxyClass(rawCs.getClass())) {
                Class<?>[] ifaces = rawCs.getClass().getInterfaces();
                if (ifaces.length > 0) {
                    Object proxyCs = Proxy.newProxyInstance(
                            rawCs.getClass().getClassLoader(),
                            ifaces,
                            (p, m, a) -> handle(rawCs, m, a)
                    );
                    ReflectUtils.setStaticFieldValue(ContentResolver.class, "sContentService", proxyCs);
                }
            }
            Log.i(TAG, "IContentServiceProxy installed (API " + Build.VERSION.SDK_INT + ").");
        } catch (Throwable t) {
            Log.w(TAG, "Failed to install IContentServiceProxy", t);
        }
    }

    private static Object handle(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core == null || !core.isTargetConfigured()) {
            return invokeRaw(raw, method, args);
        }

        SystemServicesSanitizerProxy.sanitizeArgs(args, core);
        String name = method.getName();

        if ("registerContentObserver".equals(name) && args != null && args.length >= 3 && args[0] instanceof Uri) {
            Uri uri = (Uri) args[0];
            boolean descendants = args[1] instanceof Boolean && (Boolean) args[1];
            Object observer = args[2];
            if (isTargetOwnedUri(uri, core)) {
                registerLocal(uri, descendants, observer);
                return null;
            }
            try {
                return invokeRaw(raw, method, args);
            } catch (SecurityException se) {
                // Fallback: if an unlisted/dynamic target provider URI was rejected by system ContentService,
                // keep it inside our sandbox observer table rather than crashing the cloned app!
                if (looksRelatedToTarget(uri, se, core)) {
                    registerLocal(uri, descendants, observer);
                    Log.w(TAG, "Captured cross-UID registerContentObserver into local registry: " + uri);
                    return null;
                }
                throw se;
            }
        }

        if ("unregisterContentObserver".equals(name) && args != null && args.length >= 1) {
            Object observer = args[0];
            boolean removedLocal = unregisterLocal(observer);
            if (removedLocal) {
                // Still forward best-effort in case observer was also registered for system URIs
                try {
                    return invokeRaw(raw, method, args);
                } catch (Throwable ignored) {
                    return null;
                }
            }
        }

        if ("notifyChange".equals(name) && args != null && args.length >= 1) {
            if (args[0] instanceof Uri) {
                Uri uri = (Uri) args[0];
                Object senderObserver = args.length >= 2 ? args[1] : null;
                if (isTargetOwnedUri(uri, core)) {
                    dispatchLocalChange(new Uri[]{uri}, senderObserver);
                    return null;
                }
                try {
                    return invokeRaw(raw, method, args);
                } catch (SecurityException se) {
                    if (looksRelatedToTarget(uri, se, core)) {
                        dispatchLocalChange(new Uri[]{uri}, senderObserver);
                        return null;
                    }
                    throw se;
                }
            } else if (args[0] instanceof Uri[]) {
                Uri[] uris = (Uri[]) args[0];
                Object senderObserver = args.length >= 2 ? args[1] : null;
                List<Uri> localUris = new ArrayList<>();
                List<Uri> externalUris = new ArrayList<>();
                for (Uri u : uris) {
                    if (isTargetOwnedUri(u, core)) {
                        localUris.add(u);
                    } else if (u != null) {
                        externalUris.add(u);
                    }
                }
                if (!localUris.isEmpty()) {
                    dispatchLocalChange(localUris.toArray(new Uri[0]), senderObserver);
                    if (externalUris.isEmpty()) {
                        return null;
                    }
                    args[0] = externalUris.toArray(new Uri[0]);
                }
                try {
                    return invokeRaw(raw, method, args);
                } catch (SecurityException se) {
                    dispatchLocalChange(uris, senderObserver);
                    Log.w(TAG, "Captured cross-UID notifyChange into local registry: " + Arrays.toString(uris));
                    return null;
                }
            }
        }

        return invokeRaw(raw, method, args);
    }

    private static boolean isTargetOwnedUri(Uri uri, VirtualCore core) {
        if (uri == null || core == null) return false;
        String auth = uri.getAuthority();
        if (auth == null || auth.isEmpty()) return false;
        // Strip optional "userId@" prefix on multi-user URIs
        int atIdx = auth.indexOf('@');
        if (atIdx >= 0 && atIdx + 1 < auth.length()) {
            auth = auth.substring(atIdx + 1);
        }
        if (core.getPackageParser().findProviderByAuthority(auth) != null) {
            return true;
        }
        String targetPkg = core.getTargetPackageName();
        return !targetPkg.isEmpty() && auth.startsWith(targetPkg);
    }

    private static boolean looksRelatedToTarget(Uri uri, SecurityException se, VirtualCore core) {
        if (se == null) return false;
        String msg = se.getMessage();
        if (msg != null && msg.contains("is not exported from UID")) {
            return true;
        }
        String auth = uri != null ? uri.getAuthority() : null;
        return auth != null && !auth.equals("settings") && !auth.equals("media");
    }

    private static void registerLocal(Uri uri, boolean notifyForDescendants, Object observer) {
        if (observer == null) return;
        LOCAL_OBSERVERS.add(new ObserverEntry(uri, notifyForDescendants, observer));
    }

    private static boolean unregisterLocal(Object observer) {
        if (observer == null) return false;
        boolean removed = false;
        for (ObserverEntry e : LOCAL_OBSERVERS) {
            if (e.iContentObserver == observer || e.iContentObserver.equals(observer)) {
                LOCAL_OBSERVERS.remove(e);
                removed = true;
            }
        }
        return removed;
    }

    private static void dispatchLocalChange(Uri[] uris, Object senderObserver) {
        if (uris == null || uris.length == 0 || LOCAL_OBSERVERS.isEmpty()) return;
        int myUserId = android.os.Process.myUid() / 100000;
        for (ObserverEntry entry : LOCAL_OBSERVERS) {
            List<Uri> matched = new ArrayList<>();
            for (Uri u : uris) {
                if (entry.matches(u)) matched.add(u);
            }
            if (matched.isEmpty()) continue;
            boolean selfChange = senderObserver != null && senderObserver.equals(entry.iContentObserver);
            try {
                // Android 11+ IContentObserver.onChangeEtc(boolean selfUpdate, Uri[] uris, int flags, int userId)
                Method onChangeEtc = ReflectUtils.findMethod(
                        entry.iContentObserver.getClass(),
                        "onChangeEtc",
                        boolean.class, Uri[].class, int.class, int.class
                );
                if (onChangeEtc != null) {
                    onChangeEtc.invoke(entry.iContentObserver, selfChange, matched.toArray(new Uri[0]), 0, myUserId);
                    continue;
                }
                // Android 7~10 IContentObserver.onChange(boolean selfUpdate, Uri uri, int userId)
                Method onChange3 = ReflectUtils.findMethod(
                        entry.iContentObserver.getClass(),
                        "onChange",
                        boolean.class, Uri.class, int.class
                );
                if (onChange3 != null) {
                    for (Uri u : matched) {
                        onChange3.invoke(entry.iContentObserver, selfChange, u, myUserId);
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private static Object invokeRaw(Object raw, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(raw, args);
        } catch (InvocationTargetException e) {
            throw e.getTargetException();
        }
    }
}
