package com.multispace.engine.proxy;

import android.content.Context;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.protocol.DeviceProfile;

import java.lang.reflect.Method;

/**
 * Hooks ITelephony, IPhoneSubInfo, and IDeviceIdentifiersPolicyService so cloned apps querying
 * IMEI / MEID / Hardware Serial / Carrier Operator receive the clone's configured DeviceProfile.
 */
public final class TelephonyAndIdProxy {
    private static final String TAG = "MS_TeleProxy";

    private TelephonyAndIdProxy() {}

    public static void install() {
        ServiceManagerHook.hookOrSynthesizeService(
                Context.TELEPHONY_SERVICE,
                "com.android.internal.telephony.ITelephony$Stub",
                "com.android.internal.telephony.ITelephony",
                raw -> (proxy, method, args) -> handleTelephony(raw, method, args)
        );
        ServiceManagerHook.hookOrSynthesizeService(
                "iphonesubinfo",
                "com.android.internal.telephony.IPhoneSubInfo$Stub",
                "com.android.internal.telephony.IPhoneSubInfo",
                raw -> (proxy, method, args) -> handleTelephony(raw, method, args)
        );
        ServiceManagerHook.hookService(
                "device_identifiers",
                "android.os.IDeviceIdentifiersPolicyService$Stub",
                raw -> (proxy, method, args) -> handleIdentifiers(raw, method, args)
        );
        // Clear any statically cached ITelephony/IPhoneSubInfo handles so TelephonyManager picks up our proxy
        try {
            Class<?> tmClass = Class.forName("android.telephony.TelephonyManager");
            com.multispace.engine.compat.ReflectUtils.setStaticFieldValue(tmClass, "sITelephony", null);
            com.multispace.engine.compat.ReflectUtils.setStaticFieldValue(tmClass, "sIPhoneSubInfo", null);
        } catch (Throwable ignored) {}
        Log.i(TAG, "Telephony & DeviceIdentifiers proxies installed.");
    }

    private static Object invokeRaw(Object raw, Method method, Object[] args) throws Throwable {
        if (raw == null) {
            String m = method.getName();
            if ("asBinder".equals(m)) return null;
            if ("toString".equals(m)) return "VirtualTelephonyProxy";
            return ServiceManagerHook.defaultValue(method.getReturnType());
        }
        try {
            return method.invoke(raw, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getTargetException();
        }
    }

    private static void sanitizeCallingPkg(Object[] args, VirtualCore core) {
        if (args == null || !core.isTargetConfigured()) return;
        String targetPkg = core.getTargetPackageName();
        String shellPkg = core.getShellPackageName();
        for (int i = 0; i < args.length; i++) {
            if (targetPkg.equals(args[i])) {
                args[i] = shellPkg;
            }
        }
    }

    private static Object handleTelephony(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core == null) return invokeRaw(raw, method, args);
        sanitizeCallingPkg(args, core);

        DeviceProfile dev = core.getEnvStore().loadConfig().getDevice();
        if (!dev.getEnabled()) return invokeRaw(raw, method, args);

        String name = method.getName();
        if ((name.equals("getDeviceId") || name.equals("getDeviceIdWithFeature")
                || name.equals("getImei") || name.equals("getImeiForSlot")
                || name.equals("getImeiForSubscriber") || name.equals("getDeviceIdForPhone"))
                && !dev.getImei().isEmpty()) {
            int slot = extractSlotIndex(args);
            if (slot == 1 && !dev.getImei2().isEmpty()) return dev.getImei2();
            return dev.getImei();
        }
        if ((name.equals("getMeid") || name.equals("getMeidForSlot")) && !dev.getImei().isEmpty()) {
            return dev.getImei().length() >= 14 ? dev.getImei().substring(0, 14) : dev.getImei();
        }
        if ((name.contains("SimOperatorName") || name.contains("NetworkOperatorName"))
                && !dev.getSimOperatorName().isEmpty()) {
            return dev.getSimOperatorName();
        }
        if (raw == null && ("getActiveModemCount".equals(name) || "getPhoneCount".equals(name)
                || "getSupportedModemCount".equals(name))) {
            return 2;
        }
        return invokeRaw(raw, method, args);
    }

    private static Object handleIdentifiers(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core == null) return invokeRaw(raw, method, args);
        sanitizeCallingPkg(args, core);

        DeviceProfile dev = core.getEnvStore().loadConfig().getDevice();
        if (dev.getEnabled() && !dev.getSerial().isEmpty()) {
            String name = method.getName();
            if ("getSerial".equals(name) || "getSerialForPackage".equals(name)) {
                return dev.getSerial();
            }
        }
        return invokeRaw(raw, method, args);
    }

    private static int extractSlotIndex(Object[] args) {
        if (args == null) return 0;
        for (Object arg : args) {
            if (arg instanceof Integer) {
                int v = (Integer) arg;
                if (v == 0 || v == 1) return v;
            }
        }
        return 0;
    }
}
