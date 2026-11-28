package com.multispace.engine.proxy;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.ReflectUtils;
import com.multispace.protocol.LocationProfile;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Hooks ILocationManager in ServiceManager.sCache["location"].
 * Delivers continuous virtual WGS-84 coordinates (GPS/Network/Fused) inside the clone sandbox
 * without requiring the system-wide "Allow mock locations" developer setting.
 */
public final class LocationManagerProxy {
    private static final String TAG = "MS_LocProxy";
    private static final ScheduledExecutorService SCHEDULER =
            Executors.newSingleThreadScheduledExecutor();
    private static final Map<Object, ScheduledFuture<?>> ACTIVE_LISTENERS =
            new ConcurrentHashMap<>();
    private static final Map<Object, ScheduledFuture<?>> ACTIVE_NMEA =
            new ConcurrentHashMap<>();
    // Tracks hardware listeners registered while virtual location was OFF so turning virtual
    // location ON at runtime (hot-reload without restarting the clone) immediately detaches
    // hardware GNSS updates and switches them to virtual coordinates!
    private static final Map<Object, String> PASSTHROUGH_LISTENERS =
            new ConcurrentHashMap<>();
    private static volatile Object sRawLocationManager = null;

    private LocationManagerProxy() {}

    public static void install() {
        ServiceManagerHook.hookService(
                Context.LOCATION_SERVICE,
                "android.location.ILocationManager$Stub",
                raw -> {
                    sRawLocationManager = raw;
                    return (proxy, method, args) -> handle(raw, method, args);
                }
        );
        // Also wrap mService on hostContext's cached LocationManager instance if already constructed
        try {
            VirtualCore core = VirtualCore.get();
            if (core != null) {
                Object lm = core.getHostContext().getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) {
                    Object rawSvc = ReflectUtils.getFieldValue(lm, "mService");
                    if (rawSvc != null && !java.lang.reflect.Proxy.isProxyClass(rawSvc.getClass())) {
                        sRawLocationManager = rawSvc;
                        Class<?>[] ifaces = rawSvc.getClass().getInterfaces();
                        if (ifaces.length > 0) {
                            Object proxySvc = java.lang.reflect.Proxy.newProxyInstance(
                                    rawSvc.getClass().getClassLoader(),
                                    ifaces,
                                    (p, m, a) -> handle(rawSvc, m, a)
                            );
                            ReflectUtils.setFieldValue(lm, "mService", proxySvc);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Called when clone config is hot-reloaded in-process: if virtual location was just enabled
     * while real hardware listeners were already registered, detach them from the real OS service
     * and take over delivery immediately without requiring a clone restart.
     */
    public static void onConfigReloaded(VirtualCore core) {
        if (core == null) return;
        LocationProfile locProfile = core.getEnvStore().loadConfig().getLocation();
        if (!locProfile.getEnabled() || PASSTHROUGH_LISTENERS.isEmpty()) return;
        Object raw = sRawLocationManager;
        for (Map.Entry<Object, String> entry : new java.util.ArrayList<>(PASSTHROUGH_LISTENERS.entrySet())) {
            Object listener = entry.getKey();
            String provider = entry.getValue();
            PASSTHROUGH_LISTENERS.remove(listener);
            if (raw != null) {
                try {
                    Method unreg = ReflectUtils.findMethodByName(raw.getClass(), "unregisterLocationListener", 1);
                    if (unreg != null) {
                        unreg.invoke(raw, listener);
                    } else {
                        Method rem = ReflectUtils.findMethodByName(raw.getClass(), "removeUpdates", 3);
                        if (rem != null) {
                            rem.invoke(raw, listener, null, core.getShellPackageName());
                        }
                    }
                } catch (Throwable ignored) {}
            }
            scheduleContinuousCallbacks(listener, provider, core);
            Log.i(TAG, "Hot-switched live hardware LocationListener to virtual provider=" + provider);
        }
    }

    private static Object invokeRaw(Object raw, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(raw, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getTargetException();
        }
    }

    private static Object handle(Object raw, Method method, Object[] args) throws Throwable {
        VirtualCore core = VirtualCore.get();
        if (core == null) return invokeRaw(raw, method, args);

        // Fix callingPackage, WorkSource, and Android 12~16 AttributionSource arguments
        SystemServicesSanitizerProxy.sanitizeArgs(args, core);

        LocationProfile locProfile = core.getEnvStore().loadConfig().getLocation();
        String name = method.getName();
        if (!locProfile.getEnabled()) {
            if ("requestLocationUpdates".equals(name) || "registerLocationListener".equals(name)) {
                Object listener = findLocationListenerArg(args);
                if (listener != null) {
                    PASSTHROUGH_LISTENERS.put(listener, extractProviderArg(args));
                }
            } else if ("removeUpdates".equals(name) || "unregisterLocationListener".equals(name)) {
                Object listener = findLocationListenerArg(args);
                if (listener != null) PASSTHROUGH_LISTENERS.remove(listener);
            }
            return invokeRaw(raw, method, args);
        }

        // If virtual location was hot-enabled since last call, migrate any passthrough hardware listeners
        if (!PASSTHROUGH_LISTENERS.isEmpty()) {
            onConfigReloaded(core);
        }

        switch (name) {
            case "getLastLocation":
            case "getLastKnownLocation": {
                String provider = extractProviderArg(args);
                return buildVirtualLocation(locProfile, provider);
            }

            case "requestLocationUpdates":
            case "registerLocationListener": {
                // Deliver immediate & continuous 1Hz virtual coordinates to the caller's ILocationListener
                Object listener = findLocationListenerArg(args);
                if (listener != null) {
                    String provider = extractProviderArg(args);
                    scheduleContinuousCallbacks(listener, provider, core);
                    return null;
                }
                break;
            }

            case "removeUpdates":
            case "unregisterLocationListener": {
                Object listener = findLocationListenerArg(args);
                if (listener != null) {
                    ScheduledFuture<?> prev = ACTIVE_LISTENERS.remove(listener);
                    if (prev != null) prev.cancel(false);
                }
                break;
            }

            case "getCurrentLocation": {
                Object callback = findLocationCallbackArg(args);
                if (callback != null) {
                    String provider = extractProviderArg(args);
                    Location loc = buildVirtualLocation(locProfile, provider);
                    SCHEDULER.execute(() -> deliverSingleLocation(callback, loc));
                    return null;
                }
                break;
            }

            case "registerLocationPendingIntent":
                // Prevent real hardware PendingIntent location updates from leaking real coordinates
                return null;

            case "flush":
                // Acknowledge Android 12+ flush() without invoking real hardware GNSS
                return null;

            case "registerGnssNmeaCallback":
            case "addNmeaListener": {
                Object nmeaCb = findGnssCallbackArg(args, "Nmea");
                if (nmeaCb != null) {
                    scheduleSyntheticNmea(nmeaCb, core);
                }
                return method.getReturnType() == boolean.class ? true : null;
            }

            case "unregisterGnssNmeaCallback":
            case "removeNmeaListener": {
                Object nmeaCb = findGnssCallbackArg(args, "Nmea");
                if (nmeaCb != null) {
                    ScheduledFuture<?> prev = ACTIVE_NMEA.remove(nmeaCb);
                    if (prev != null) prev.cancel(false);
                }
                return null;
            }

            case "registerGnssStatusCallback":
            case "addGpsStatusListener":
            case "registerGnssMeasurementsCallback":
            case "addGnssMeasurementsListener":
            case "registerGnssNavigationMessageCallback":
            case "registerGnssAntennaInfoCallback":
                // Block raw hardware GNSS measurements & real satellite status so hybrid SDKs
                // cannot recompute real coordinates from raw pseudoranges
                return method.getReturnType() == boolean.class ? true : null;

            case "unregisterGnssStatusCallback":
            case "removeGpsStatusListener":
            case "unregisterGnssMeasurementsCallback":
            case "removeGnssMeasurementsListener":
            case "unregisterGnssNavigationMessageCallback":
            case "unregisterGnssAntennaInfoCallback":
                return null;

            case "getProviders":
            case "getAllProviders":
                return Arrays.asList(
                        LocationManager.GPS_PROVIDER,
                        LocationManager.NETWORK_PROVIDER,
                        "fused",
                        LocationManager.PASSIVE_PROVIDER
                );

            case "getBestProvider":
                return LocationManager.GPS_PROVIDER;

            case "isProviderEnabledForUser":
            case "isProviderEnabled":
            case "hasProvider":
            case "isLocationEnabled":
            case "isLocationEnabledForUser":
                return true;

            default:
                break;
        }
        return invokeRaw(raw, method, args);
    }

    private static String extractProviderArg(Object[] args) {
        if (args != null) {
            for (Object arg : args) {
                if (arg instanceof String) {
                    String s = (String) arg;
                    if (LocationManager.GPS_PROVIDER.equals(s)
                            || LocationManager.NETWORK_PROVIDER.equals(s)
                            || "fused".equals(s)
                            || LocationManager.PASSIVE_PROVIDER.equals(s)) {
                        return s;
                    }
                }
            }
            for (Object arg : args) {
                if (arg != null && arg.getClass().getName().contains("LocationRequest")) {
                    Object p = ReflectUtils.invoke(arg, "getProvider", new Class<?>[0]);
                    if (p instanceof String && !((String) p).isEmpty()) {
                        return (String) p;
                    }
                }
            }
        }
        return LocationManager.GPS_PROVIDER;
    }

    private static Object findGnssCallbackArg(Object[] args, String hint) {
        if (args == null) return null;
        for (Object arg : args) {
            if (arg == null) continue;
            String cn = arg.getClass().getName();
            if (cn.contains(hint) || cn.contains("Gnss")) {
                return arg;
            }
        }
        return null;
    }

    private static void scheduleSyntheticNmea(Object callback, VirtualCore core) {
        ScheduledFuture<?> existing = ACTIVE_NMEA.remove(callback);
        if (existing != null) existing.cancel(false);

        ScheduledFuture<?> future = SCHEDULER.scheduleAtFixedRate(() -> {
            try {
                LocationProfile latest = core.getEnvStore().loadConfig().getLocation();
                if (!latest.getEnabled()) return;
                long ts = System.currentTimeMillis();
                String gga = buildGpgga(latest.getLatWgs84(), latest.getLngWgs84(), latest.getAltitude(), ts);
                Method m = ReflectUtils.findMethod(callback.getClass(), "onNmeaReceived", long.class, String.class);
                if (m != null) {
                    m.invoke(callback, ts, gga);
                }
            } catch (Throwable t) {
                ScheduledFuture<?> self = ACTIVE_NMEA.remove(callback);
                if (self != null) self.cancel(false);
            }
        }, 120, 1000, TimeUnit.MILLISECONDS);
        ACTIVE_NMEA.put(callback, future);
    }

    private static String buildGpgga(double lat, double lng, double alt, long timeMs) {
        java.util.Calendar cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        cal.setTimeInMillis(timeMs);
        String utc = String.format(java.util.Locale.US, "%02d%02d%02d.00",
                cal.get(java.util.Calendar.HOUR_OF_DAY),
                cal.get(java.util.Calendar.MINUTE),
                cal.get(java.util.Calendar.SECOND));
        String ns = lat >= 0 ? "N" : "S";
        String ew = lng >= 0 ? "E" : "W";
        double absLat = Math.abs(lat);
        double absLng = Math.abs(lng);
        int latDeg = (int) absLat;
        double latMin = (absLat - latDeg) * 60.0;
        int lngDeg = (int) absLng;
        double lngMin = (absLng - lngDeg) * 60.0;
        String body = String.format(java.util.Locale.US,
                "GPGGA,%s,%02d%07.4f,%s,%03d%07.4f,%s,1,12,0.8,%.1f,M,0.0,M,,",
                utc, latDeg, latMin, ns, lngDeg, lngMin, ew, alt);
        int csum = 0;
        for (int i = 0; i < body.length(); i++) csum ^= body.charAt(i);
        return String.format(java.util.Locale.US, "$%s*%02X\r\n", body, csum);
    }

    public static Location buildVirtualLocation(LocationProfile profile, String provider) {
        Location loc = new Location(provider != null ? provider : LocationManager.GPS_PROVIDER);
        // Subtle natural jitter (~0.5m) when moving/streaming to mimic realistic GNSS updates
        double jitterLat = profile.getSpeedMps() > 0f ? (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.00001 : 0.0;
        double jitterLng = profile.getSpeedMps() > 0f ? (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.00001 : 0.0;
        loc.setLatitude(profile.getLatWgs84() + jitterLat);
        loc.setLongitude(profile.getLngWgs84() + jitterLng);
        loc.setAltitude(profile.getAltitude());
        loc.setSpeed(profile.getSpeedMps());
        loc.setBearing(profile.getBearing());
        // Natural GNSS accuracy & realistic sensor bounds
        loc.setAccuracy(6.5f + ThreadLocalRandom.current().nextFloat() * 7.5f);
        loc.setTime(System.currentTimeMillis());
        loc.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            loc.setVerticalAccuracyMeters(5.0f + ThreadLocalRandom.current().nextFloat() * 6.0f);
            loc.setSpeedAccuracyMetersPerSecond(0.4f + ThreadLocalRandom.current().nextFloat() * 0.4f);
            loc.setBearingAccuracyDegrees(4.0f + ThreadLocalRandom.current().nextFloat() * 6.0f);
        }
        // Populate realistic GNSS satellite extras so Chinese hybrid location SDKs trust the GPS fix
        android.os.Bundle extras = new android.os.Bundle();
        extras.putInt("satellites", 12);
        extras.putInt("satellitesInFix", 12);
        extras.putFloat("meanCn0", 32.5f);
        loc.setExtras(extras);
        // Mark as standard provider fix inside this sandbox
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ReflectUtils.invoke(loc, "setMock", new Class<?>[]{boolean.class}, false);
        } else {
            ReflectUtils.invoke(loc, "setIsFromMockProvider", new Class<?>[]{boolean.class}, false);
        }
        return loc;
    }

    private static Object findLocationListenerArg(Object[] args) {
        if (args == null) return null;
        for (Object arg : args) {
            if (arg == null) continue;
            String cn = arg.getClass().getName();
            if (cn.contains("LocationListener") || cn.contains("ListenerTransport")) {
                return arg;
            }
        }
        return null;
    }

    private static Object findLocationCallbackArg(Object[] args) {
        if (args == null) return null;
        for (Object arg : args) {
            if (arg == null) continue;
            if (arg.getClass().getName().contains("LocationCallback")) {
                return arg;
            }
        }
        return null;
    }

    private static void scheduleContinuousCallbacks(Object listener, String provider, VirtualCore core) {
        ScheduledFuture<?> existing = ACTIVE_LISTENERS.remove(listener);
        if (existing != null) existing.cancel(false);

        ScheduledFuture<?> future = SCHEDULER.scheduleAtFixedRate(() -> {
            try {
                LocationProfile latest = core.getEnvStore().loadConfig().getLocation();
                if (!latest.getEnabled()) return;
                Location loc = buildVirtualLocation(latest, provider);
                // Android 12+ ILocationListener.onLocationChanged(List<Location>, IRemoteCallback)
                Method mList = ReflectUtils.findMethodByName(listener.getClass(), "onLocationChanged", 2);
                if (mList != null) {
                    mList.invoke(listener, Collections.singletonList(loc), null);
                    return;
                }
                // Android 7~11 ILocationListener.onLocationChanged(Location)
                Method mSingle = ReflectUtils.findMethod(listener.getClass(), "onLocationChanged", Location.class);
                if (mSingle != null) {
                    mSingle.invoke(listener, loc);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Virtual location callback stopped: " + t.getMessage());
                ScheduledFuture<?> self = ACTIVE_LISTENERS.remove(listener);
                if (self != null) self.cancel(false);
            }
        }, 40, 1000, TimeUnit.MILLISECONDS);
        ACTIVE_LISTENERS.put(listener, future);
    }

    private static void deliverSingleLocation(Object callback, Location loc) {
        try {
            Method m = ReflectUtils.findMethod(callback.getClass(), "onLocation", Location.class);
            if (m != null) m.invoke(callback, loc);
        } catch (Throwable t) {
            Log.w(TAG, "deliverSingleLocation failed", t);
        }
    }
}
