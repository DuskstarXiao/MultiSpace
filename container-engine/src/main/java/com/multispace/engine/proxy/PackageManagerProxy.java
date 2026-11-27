package com.multispace.engine.proxy;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.ReflectUtils;
import com.multispace.engine.host.VirtualPackageParser;

import java.lang.reflect.Proxy;
import java.util.Collections;

/**
 * Hooks IPackageManager in ActivityThread.sPackageManager and ApplicationPackageManager.mPM.
 * Serves virtual PackageInfo, ApplicationInfo, ActivityInfo, ProviderInfo, and ResolveInfo
 * for the target app inside the sandbox while transparently passing through all other queries.
 */
public final class PackageManagerProxy {
    private static final String TAG = "MS_PMProxy";

    private PackageManagerProxy() {}

    public static void install(Context context) {
        try {
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            if (atClass == null) return;
            Object rawPm = ReflectUtils.invokeStatic(atClass, "getPackageManager", new Class<?>[0]);
            if (rawPm == null) return;

            Object proxy = Proxy.newProxyInstance(
                    rawPm.getClass().getClassLoader(),
                    rawPm.getClass().getInterfaces(),
                    (p, method, args) -> handle(rawPm, method.getName(), method, args)
            );

            ReflectUtils.setStaticFieldValue(atClass, "sPackageManager", proxy);
            PackageManager appPm = context.getPackageManager();
            ReflectUtils.setFieldValue(appPm, "mPM", proxy);
            Log.i(TAG, "IPackageManagerProxy installed.");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to install IPackageManagerProxy", t);
        }
    }

    private static Object handle(
            Object rawPm,
            String name,
            java.lang.reflect.Method method,
            Object[] args
    ) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core == null || !core.isTargetConfigured()) {
            try {
            return method.invoke(rawPm, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getTargetException();
        }
        }

        VirtualPackageParser parser = core.getPackageParser();
        VirtualPackageParser.PreparedTargetApp prepared = parser.getPrepared();
        String targetPkg = core.getTargetPackageName();
        String shellPkg = core.getShellPackageName();

        if (prepared != null && args != null && args.length > 0) {
            switch (name) {
                case "getPackageInfo":
                case "getPackageInfoVersioned": {
                    String queriedPkg = null;
                    if (args[0] instanceof String) {
                        queriedPkg = (String) args[0];
                    } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
                            && args[0] instanceof android.content.pm.VersionedPackage) {
                        queriedPkg = ((android.content.pm.VersionedPackage) args[0]).getPackageName();
                    }
                    if (targetPkg.equals(queriedPkg)) {
                        return prepared.getPackageInfo();
                    }
                    break;
                }
                case "getApplicationInfo": {
                    if (args[0] instanceof String && targetPkg.equals(args[0])) {
                        return prepared.getPackageInfo().applicationInfo;
                    }
                    break;
                }
                case "getActivityInfo": {
                    if (args[0] instanceof ComponentName) {
                        ComponentName cn = (ComponentName) args[0];
                        if (targetPkg.equals(cn.getPackageName())) {
                            ActivityInfo ai = parser.findActivityInfo(cn.getClassName());
                            if (ai != null) return ai;
                        }
                    }
                    break;
                }
                case "getServiceInfo": {
                    if (args[0] instanceof ComponentName) {
                        ComponentName cn = (ComponentName) args[0];
                        if (targetPkg.equals(cn.getPackageName())) {
                            ServiceInfo si = parser.findServiceInfo(cn.getClassName());
                            if (si != null) return si;
                        }
                    }
                    break;
                }
                case "getReceiverInfo": {
                    if (args[0] instanceof ComponentName) {
                        ComponentName cn = (ComponentName) args[0];
                        if (targetPkg.equals(cn.getPackageName())) {
                            ActivityInfo ri = parser.findReceiverInfo(cn.getClassName());
                            if (ri != null) return ri;
                        }
                    }
                    break;
                }
                case "getProviderInfo": {
                    if (args[0] instanceof ComponentName) {
                        ComponentName cn = (ComponentName) args[0];
                        String cnPkg = cn.getPackageName();
                        if (targetPkg.equals(cnPkg) || shellPkg.equals(cnPkg) || cnPkg == null || cnPkg.isEmpty()) {
                            ProviderInfo pi = parser.findProviderInfo(cn.getClassName());
                            if (pi != null) return pi;
                        }
                    }
                    break;
                }
                case "resolveContentProvider": {
                    if (args[0] instanceof String) {
                        ProviderInfo pi = parser.findProviderByAuthority((String) args[0]);
                        if (pi != null) return pi;
                    }
                    break;
                }
                case "resolveIntent": {
                    if (args[0] instanceof Intent) {
                        ResolveInfo ri = parser.resolveActivityIntent((Intent) args[0]);
                        if (ri != null) return ri;
                    }
                    break;
                }
                case "resolveService": {
                    if (args[0] instanceof Intent) {
                        ResolveInfo ri = parser.resolveServiceIntent((Intent) args[0]);
                        if (ri != null) return ri;
                    }
                    break;
                }
                case "queryIntentActivities": {
                    if (args[0] instanceof Intent) {
                        java.util.List<ResolveInfo> list = parser.queryActivityIntents((Intent) args[0]);
                        if (!list.isEmpty()) {
                            return wrapQueryResult(method.getReturnType(), list);
                        }
                    }
                    break;
                }
                case "queryIntentServices": {
                    if (args[0] instanceof Intent) {
                        java.util.List<ResolveInfo> list = parser.queryServiceIntents((Intent) args[0]);
                        if (!list.isEmpty()) {
                            return wrapQueryResult(method.getReturnType(), list);
                        }
                    }
                    break;
                }
                case "checkPermission": {
                    // Map targetPkg permission checks to the shell's granted permissions
                    if (args.length >= 2 && targetPkg.equals(args[1])) {
                        args[1] = shellPkg;
                    }
                    break;
                }
                case "getPackageUid": {
                    if (args[0] instanceof String && targetPkg.equals(args[0])) {
                        return android.os.Process.myUid();
                    }
                    break;
                }
                case "getPackagesForUid": {
                    if (args[0] instanceof Integer && ((Integer) args[0]) == android.os.Process.myUid()) {
                        return new String[]{targetPkg};
                    }
                    break;
                }
                case "getInstallerPackageName":
                case "getInstallSourceInfo": {
                    // Pass through targetPkg directly to preserve authentic store installer metadata
                    break;
                }
                case "setComponentEnabledSetting": {
                    if (args[0] instanceof ComponentName
                            && targetPkg.equals(((ComponentName) args[0]).getPackageName())) {
                        return null;
                    }
                    break;
                }
                case "setApplicationEnabledSetting": {
                    if (args[0] instanceof String && targetPkg.equals(args[0])) {
                        return null;
                    }
                    break;
                }
                default:
                    break;
            }
        }
        try {
            return method.invoke(rawPm, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getTargetException();
        }
    }

    private static Object wrapQueryResult(Class<?> returnType, java.util.List<ResolveInfo> list) {
        if (returnType != null && returnType.getName().contains("ParceledListSlice")) {
            Object slice = ReflectUtils.newInstance(
                    returnType,
                    new Class<?>[]{java.util.List.class},
                    list
            );
            if (slice != null) return slice;
        }
        return list;
    }
}
