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

    private LocationManagerProxy() {}

    public static void install() {
        ServiceManagerHook.hookService(
                Context.LOCATION_SERVICE,
                "android.location.ILocationManager$Stub",
                raw -> (proxy, method, args) -> handle(raw, method, args)
        );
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

        // Fix callingPackage & Android 12+ AttributionSource arguments
        if (args != null && core.isTargetConfigured()) {
            String targetPkg = core.getTargetPackageName();
            String shellPkg = core.getShellPackageName();
            for (int i = 0; i < args.length; i++) {
                if (targetPkg.equals(args[i])) {
                    args[i] = shellPkg;
                } else if (args[i] != null && "android.content.AttributionSource".equals(args[i].getClass().getName())) {
                    com.multispace.engine.compat.AndroidVersionCompat.fixAttributionSource(args[i], shellPkg);
                }
            }
        }

        LocationProfile locProfile = core.getEnvStore().loadConfig().getLocation();
        if (!locProfile.getEnabled()) {
            return invokeRaw(raw, method, args);
        }

        String name = method.getName();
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

            case "getProviders":
            case "getAllProviders":
                return Arrays.asList(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused");

            case "getBestProvider":
                return LocationManager.GPS_PROVIDER;

            case "isProviderEnabledForUser":
            case "isProviderEnabled":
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
        }
        return LocationManager.GPS_PROVIDER;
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
        }, 150, 1000, TimeUnit.MILLISECONDS);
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
