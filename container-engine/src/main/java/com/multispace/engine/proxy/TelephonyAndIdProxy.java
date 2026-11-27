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
        ServiceManagerHook.hookService(
                "telephony.registry",
                "com.android.internal.telephony.ITelephonyRegistry$Stub",
                raw -> (proxy, method, args) -> handleTelephonyRegistry(raw, method, args)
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
        SystemServicesSanitizerProxy.sanitizeArgs(args, core);
    }

    private static Object handleTelephony(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core == null) return invokeRaw(raw, method, args);
        sanitizeCallingPkg(args, core);

        com.multispace.protocol.CloneConfig cfg = core.getEnvStore().loadConfig();
        String name = method.getName();

        // CRITICAL: When virtual location is active, shield real 4G/5G Cell Tower IDs so hybrid
        // location SDKs cannot triangulate the user's real physical location!
        if (cfg.getLocation().getEnabled()) {
            if ("getAllCellInfo".equals(name) || "getAllCellInfoUsingSubId".equals(name)
                    || "getNeighboringCellInfo".equals(name)) {
                return java.util.Collections.emptyList();
            }
            if ("getCellLocation".equals(name) || "getCellLocationForCaller".equals(name)) {
                return null;
            }
            if ("requestCellInfoUpdate".equals(name) || "requestCellInfoUpdateWithWorkSource".equals(name)) {
                deliverEmptyCellInfoCallback(args);
                return null;
            }
        }

        DeviceProfile dev = cfg.getDevice();
        if (!dev.getEnabled()) return invokeRaw(raw, method, args);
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

    private static Object handleTelephonyRegistry(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core == null) return invokeRaw(raw, method, args);
        sanitizeCallingPkg(args, core);

        if (core.getEnvStore().loadConfig().getLocation().getEnabled() && args != null) {
            String name = method.getName();
            if (name.startsWith("listen")) {
                // Strip LISTEN_CELL_LOCATION (0x10) and LISTEN_CELL_INFO (0x400) bitmask flags
                // and remove int[] events 5 (EVENT_CELL_LOCATION_CHANGED) / 11 (EVENT_CELL_INFO_CHANGED)
                for (int i = 0; i < args.length; i++) {
                    if (args[i] instanceof Integer) {
                        int val = (Integer) args[i];
                        if ((val & (0x10 | 0x400)) != 0) {
                            args[i] = val & ~(0x10 | 0x400);
                        }
                    } else if (args[i] instanceof int[]) {
                        int[] events = (int[]) args[i];
                        java.util.List<Integer> filtered = new java.util.ArrayList<>(events.length);
                        for (int ev : events) {
                            if (ev != 5 && ev != 11) filtered.add(ev);
                        }
                        int[] out = new int[filtered.size()];
                        for (int j = 0; j < filtered.size(); j++) out[j] = filtered.get(j);
                        args[i] = out;
                    }
                }
            }
        }
        return invokeRaw(raw, method, args);
    }

    private static void deliverEmptyCellInfoCallback(Object[] args) {
        if (args == null) return;
        for (Object arg : args) {
            if (arg == null) continue;
            if (arg.getClass().getName().contains("CellInfoCallback")) {
                try {
                    com.multispace.engine.compat.ReflectUtils.invoke(
                            arg,
                            "onCellInfo",
                            new Class<?>[]{java.util.List.class},
                            java.util.Collections.emptyList()
                    );
                } catch (Throwable ignored) {}
                return;
            }
        }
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
