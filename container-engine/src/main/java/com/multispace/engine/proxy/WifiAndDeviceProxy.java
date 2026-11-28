package com.multispace.engine.proxy;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiInfo;
import android.os.Build;
import android.util.Log;

import com.multispace.engine.NativeEngine;
import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.ReflectUtils;
import com.multispace.protocol.CloneConfig;
import com.multispace.protocol.DeviceProfile;
import com.multispace.protocol.WifiProfile;

import java.lang.reflect.Method;
import java.net.InetAddress;
import java.util.Collections;

/**
 * Applies full 18-field DeviceProfile overrides (Java Build/Build.VERSION + Native __system_property_get)
 * and hooks IWifiManager (WifiInfo, DhcpInfo/Gateway, ScanResults privacy protection, ConfiguredNetworks).
 */
public final class WifiAndDeviceProxy {
    private static final String TAG = "MS_EnvProxy";

    private WifiAndDeviceProxy() {}

    public static void installWifiHook() {
        ServiceManagerHook.hookService(
                Context.WIFI_SERVICE,
                "android.net.wifi.IWifiManager$Stub",
                raw -> (proxy, method, args) -> handleWifi(raw, method, args)
        );
        // Also wrap cached WifiManager.mService on hostContext if already initialized
        try {
            VirtualCore core = VirtualCore.get();
            if (core != null) {
                Object wm = core.getHostContext().getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    Object rawSvc = ReflectUtils.getFieldValue(wm, "mService");
                    if (rawSvc != null && !java.lang.reflect.Proxy.isProxyClass(rawSvc.getClass())) {
                        Class<?>[] ifaces = rawSvc.getClass().getInterfaces();
                        if (ifaces.length > 0) {
                            Object proxySvc = java.lang.reflect.Proxy.newProxyInstance(
                                    rawSvc.getClass().getClassLoader(),
                                    ifaces,
                                    (p, m, a) -> handleWifi(rawSvc, m, a)
                            );
                            ReflectUtils.setFieldValue(wm, "mService", proxySvc);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Sanitizes a WifiInfo object obtained from ANY source (including Android 12+
     * ConnectivityManager NetworkCapabilities.getTransportInfo()) whenever virtual location
     * or Wi-Fi privacy protection is enabled.
     */
    public static void sanitizeWifiInfoIfNeeded(WifiInfo info, VirtualCore core) {
        if (info == null || core == null) return;
        CloneConfig cfg = core.getEnvStore().loadConfig();
        WifiProfile wifi = cfg.getWifi();
        DeviceProfile dev = cfg.getDevice();
        if (wifi.getEnabled() || wifi.getProtectRealWifi()) {
            patchWifiInfo(info, wifi, dev);
        } else if (cfg.getLocation().getEnabled()) {
            maskBssidOnly(info);
        }
    }

    public static void applyDeviceProfile(CloneConfig config) {
        if (config == null) return;
        DeviceProfile dev = config.getDevice();
        NativeEngine.clearPropertyOverrides();
        if (!dev.getEnabled()) return;

        // 1. Java android.os.Build static fields
        setBuildField("BRAND", dev.getBrand());
        setBuildField("MANUFACTURER", dev.getManufacturer());
        setBuildField("MODEL", dev.getModel());
        setBuildField("DEVICE", dev.getDevice());
        setBuildField("PRODUCT", !dev.getProduct().isEmpty() ? dev.getProduct() : dev.getDevice());
        setBuildField("BOARD", dev.getBoard());
        setBuildField("HARDWARE", dev.getHardware());
        setBuildField("DISPLAY", dev.getDisplay());
        setBuildField("ID", dev.getBuildId());
        setBuildField("TYPE", dev.getBuildType());
        setBuildField("TAGS", dev.getBuildTags());
        setBuildField("FINGERPRINT", dev.getFingerprint());
        setBuildField("SERIAL", dev.getSerial());

        // 2. Java android.os.Build.VERSION string fields (never mutate SDK_INT to keep Framework stable)
        setVersionField("RELEASE", dev.getAndroidRelease());
        setVersionField("INCREMENTAL", dev.getIncremental());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            setVersionField("SECURITY_PATCH", dev.getSecurityPatch());
        }

        // 3. Native __system_property_get & __system_property_read_callback overrides
        setNativeProp("ro.product.brand", dev.getBrand());
        setNativeProp("ro.product.manufacturer", dev.getManufacturer());
        setNativeProp("ro.product.model", dev.getModel());
        setNativeProp("ro.product.device", dev.getDevice());
        setNativeProp("ro.product.name", !dev.getProduct().isEmpty() ? dev.getProduct() : dev.getDevice());
        setNativeProp("ro.product.board", dev.getBoard());
        setNativeProp("ro.board.platform", dev.getBoard());
        setNativeProp("ro.hardware", dev.getHardware());
        setNativeProp("ro.build.display.id", dev.getDisplay());
        setNativeProp("ro.build.id", dev.getBuildId());
        setNativeProp("ro.build.type", dev.getBuildType());
        setNativeProp("ro.build.tags", dev.getBuildTags());
        setNativeProp("ro.build.fingerprint", dev.getFingerprint());
        setNativeProp("ro.system.build.fingerprint", dev.getFingerprint());
        setNativeProp("ro.vendor.build.fingerprint", dev.getFingerprint());
        setNativeProp("ro.serialno", dev.getSerial());
        setNativeProp("ro.boot.serialno", dev.getSerial());
        setNativeProp("ro.build.version.release", dev.getAndroidRelease());
        setNativeProp("ro.build.version.incremental", dev.getIncremental());
        setNativeProp("ro.build.version.security_patch", dev.getSecurityPatch());

        Log.i(TAG, "Applied full DeviceProfile: " + dev.getBrand() + " " + dev.getModel()
                + " (Android " + dev.getAndroidRelease() + ", serial=" + dev.getSerial() + ")");
    }

    private static void setBuildField(String fieldName, String value) {
        if (value == null || value.isEmpty()) return;
        ReflectUtils.setStaticFieldValue(Build.class, fieldName, value);
    }

    private static void setVersionField(String fieldName, String value) {
        if (value == null || value.isEmpty()) return;
        ReflectUtils.setStaticFieldValue(Build.VERSION.class, fieldName, value);
    }

    private static void setNativeProp(String key, String value) {
        if (value == null || value.isEmpty()) return;
        NativeEngine.setPropertyOverride(key, value);
    }

    private static Object invokeRaw(Object raw, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(raw, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getTargetException();
        }
    }

    private static Object handleWifi(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core == null) return invokeRaw(raw, method, args);

        SystemServicesSanitizerProxy.sanitizeArgs(args, core);

        CloneConfig cfg = core.getEnvStore().loadConfig();
        WifiProfile wifi = cfg.getWifi();
        DeviceProfile dev = cfg.getDevice();
        boolean locMockActive = cfg.getLocation().getEnabled();
        boolean shieldRealWifi = wifi.getEnabled() || wifi.getProtectRealWifi() || locMockActive;
        if (!shieldRealWifi) {
            return invokeRaw(raw, method, args);
        }

        String name = method.getName();
        if ("getConnectionInfo".equals(name)) {
            Object info = invokeRaw(raw, method, args);
            if (info instanceof WifiInfo) {
                if (wifi.getEnabled() || wifi.getProtectRealWifi()) {
                    patchWifiInfo((WifiInfo) info, wifi, dev);
                } else {
                    // Virtual location is active: mask real router BSSID so Wi-Fi geolocation cannot override GPS!
                    maskBssidOnly((WifiInfo) info);
                }
                return info;
            }
        } else if ("getDhcpInfo".equals(name)) {
            if (wifi.getEnabled()) {
                Object rawDhcp = invokeRaw(raw, method, args);
                DhcpInfo dhcp = (rawDhcp instanceof DhcpInfo) ? (DhcpInfo) rawDhcp : new DhcpInfo();
                patchDhcpInfo(dhcp, wifi);
                return dhcp;
            }
        } else if ("getScanResults".equals(name)) {
            // Return empty list when hiding real Wi-Fi for virtual location (no real router BSSIDs leaked!),
            // or synthetic non-geolocated locally-administered BSSIDs when custom Wi-Fi profile is enabled.
            if (wifi.getEnabled()) {
                return buildVirtualScanResults(wifi);
            }
            return Collections.emptyList();
        } else if ("getConfiguredNetworks".equals(name) || "getPrivilegedConfiguredNetworks".equals(name)) {
            if (wifi.getProtectRealWifi() || locMockActive) {
                return buildEmptyListForReturnType(method.getReturnType());
            }
        } else if ("getWifiEnabledState".equals(name)) {
            if (wifi.getEnabled()) {
                return android.net.wifi.WifiManager.WIFI_STATE_ENABLED;
            }
        }
        return invokeRaw(raw, method, args);
    }

    private static Object buildEmptyListForReturnType(Class<?> returnType) {
        if (returnType != null && returnType.getName().endsWith("ParceledListSlice")) {
            Object slice = ReflectUtils.newInstance(
                    returnType, new Class<?>[]{java.util.List.class}, Collections.emptyList()
            );
            if (slice != null) return slice;
            Object empty = ReflectUtils.invokeStatic(returnType, "emptyList", new Class<?>[0]);
            if (empty != null) return empty;
        }
        return Collections.emptyList();
    }

    private static void patchDhcpInfo(DhcpInfo dhcp, WifiProfile profile) {
        int ip = ipv4ToLittleEndianInt(profile.getIpAddress());
        int gw = ipv4ToLittleEndianInt(profile.getGateway());
        int mask = ipv4ToLittleEndianInt(profile.getNetmask());
        int dns = ipv4ToLittleEndianInt(profile.getDns1());
        if (ip != 0) dhcp.ipAddress = ip;
        if (gw != 0) {
            dhcp.gateway = gw;
            dhcp.serverAddress = gw;
        }
        if (mask != 0) dhcp.netmask = mask;
        if (dns != 0) dhcp.dns1 = dns;
        dhcp.leaseDuration = 86400;
    }

    public static int ipv4ToLittleEndianInt(String ipv4) {
        if (ipv4 == null || ipv4.isEmpty()) return 0;
        String[] parts = ipv4.trim().split("\\.");
        if (parts.length != 4) return 0;
        try {
            int a = Integer.parseInt(parts[0]) & 0xFF;
            int b = Integer.parseInt(parts[1]) & 0xFF;
            int c = Integer.parseInt(parts[2]) & 0xFF;
            int d = Integer.parseInt(parts[3]) & 0xFF;
            return a | (b << 8) | (c << 16) | (d << 24);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static java.util.List<android.net.wifi.ScanResult> buildVirtualScanResults(WifiProfile profile) {
        java.util.List<android.net.wifi.ScanResult> list = new java.util.ArrayList<>();
        android.net.wifi.ScanResult primary = buildSingleScanResult(
                profile.getSsid(), profile.getBssid(), profile.getRssi(), profile.getFrequencyMhz());
        if (primary != null) list.add(primary);
        String baseBssid = profile.getBssid();
        String prefix = baseBssid != null && baseBssid.length() >= 12 ? baseBssid.substring(0, 12) : "02:00:00:11:";
        android.net.wifi.ScanResult nb1 = buildSingleScanResult("ChinaNet-5G", prefix + "a1:04", -64, 5180);
        android.net.wifi.ScanResult nb2 = buildSingleScanResult("CMCC-Office", prefix + "b2:08", -72, 2437);
        if (nb1 != null) list.add(nb1);
        if (nb2 != null) list.add(nb2);
        return list;
    }

    private static android.net.wifi.ScanResult buildSingleScanResult(String ssid, String bssid, int level, int freq) {
        try {
            android.net.wifi.ScanResult sr = (android.net.wifi.ScanResult)
                    ReflectUtils.newInstance(android.net.wifi.ScanResult.class, new Class<?>[0]);
            if (sr == null) return null;
            sr.SSID = ssid;
            sr.BSSID = bssid;
            sr.capabilities = "[WPA2-PSK-CCMP][ESS]";
            sr.level = level;
            sr.frequency = freq;
            sr.timestamp = android.os.SystemClock.elapsedRealtimeNanos() / 1000L;
            Class<?> wifiSsidClass = ReflectUtils.findClass("android.net.wifi.WifiSsid");
            if (wifiSsidClass != null) {
                Object ssidObj = ReflectUtils.invokeStatic(
                        wifiSsidClass, "createFromAsciiEncoded", new Class<?>[]{String.class}, ssid);
                if (ssidObj != null) {
                    ReflectUtils.setFieldValue(sr, "wifiSsid", ssidObj);
                }
            }
            return sr;
        } catch (Throwable t) {
            Log.w(TAG, "buildSingleScanResult fallback", t);
            return null;
        }
    }

    private static void maskBssidOnly(WifiInfo info) {
        try {
            String synthBssid = "02:00:00:00:00:00";
            ReflectUtils.setFieldValue(info, "mBSSID", synthBssid);
            ReflectUtils.invoke(info, "setBSSID", new Class<?>[]{String.class}, synthBssid);
        } catch (Throwable ignored) {}
    }

    private static void patchWifiInfo(WifiInfo info, WifiProfile profile, DeviceProfile dev) {
        try {
            String effectiveMac = !profile.getMacAddress().isEmpty()
                    ? profile.getMacAddress()
                    : (!dev.getMacAddress().isEmpty() ? dev.getMacAddress() : profile.getBssid());

            ReflectUtils.setFieldValue(info, "mBSSID", profile.getBssid());
            ReflectUtils.setFieldValue(info, "mMacAddress", effectiveMac);
            ReflectUtils.setFieldValue(info, "mLinkSpeed", profile.getLinkSpeedMbps());
            ReflectUtils.setFieldValue(info, "mFrequency", profile.getFrequencyMhz());
            ReflectUtils.setFieldValue(info, "mRssi", profile.getRssi());
            ReflectUtils.invoke(info, "setBSSID", new Class<?>[]{String.class}, profile.getBssid());

            if (!profile.getIpAddress().isEmpty()) {
                try {
                    InetAddress addr = InetAddress.getByName(profile.getIpAddress());
                    ReflectUtils.setFieldValue(info, "mIpAddress", addr);
                } catch (Throwable ignored) {}
            }

            Class<?> wifiSsidClass = ReflectUtils.findClass("android.net.wifi.WifiSsid");
            if (wifiSsidClass != null) {
                Object ssidObj = ReflectUtils.invokeStatic(
                        wifiSsidClass,
                        "createFromAsciiEncoded",
                        new Class<?>[]{String.class},
                        profile.getSsid()
                );
                if (ssidObj == null) {
                    ssidObj = ReflectUtils.invokeStatic(
                            wifiSsidClass,
                            "fromBytes",
                            new Class<?>[]{byte[].class},
                            (Object) profile.getSsid().getBytes(java.nio.charset.StandardCharsets.UTF_8)
                    );
                }
                if (ssidObj != null) {
                    ReflectUtils.setFieldValue(info, "mWifiSsid", ssidObj);
                    ReflectUtils.invoke(info, "setSSID", new Class<?>[]{wifiSsidClass}, ssidObj);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "patchWifiInfo failed", t);
        }
    }
}
