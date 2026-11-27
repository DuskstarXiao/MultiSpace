package com.multispace.engine.proxy;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.ReflectUtils;
import com.multispace.protocol.StepProfile;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Container-scoped Step Counter modifier (步数修改器).
 * - Ensures a virtual TYPE_STEP_COUNTER (19) Sensor is discoverable even on emulators without hardware pedometers.
 * - Tracks per-Context SensorManager instances (Application + Activities) and dispatches virtual step SensorEvents.
 */
public final class StepCounterProxy {
    private static final String TAG = "MS_StepProxy";
    private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Set<SensorManager> TRACKED_MANAGERS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile boolean sInstalled = false;
    private static volatile long sSessionStartMs = System.currentTimeMillis();
    private static volatile Sensor sVirtualStepSensor = null;

    private StepCounterProxy() {}

    public static void install(Context context) {
        if (context == null) return;
        attachSensorManager(context);
        if (sInstalled) return;
        sInstalled = true;
        sSessionStartMs = System.currentTimeMillis();

        EXEC.scheduleAtFixedRate(() -> {
            try {
                dispatchToAllManagers();
            } catch (Throwable t) {
                Log.w(TAG, "Step dispatch tick warning: " + t.getMessage());
            }
        }, 500, 1000, TimeUnit.MILLISECONDS);
        Log.i(TAG, "StepCounterProxy installed.");
    }

    /**
     * Attaches a Context's per-instance SystemSensorManager (e.g. an Activity) so its
     * virtual step sensor and mSensorListeners map are monitored by StepCounterProxy.
     */
    public static void attachSensorManager(Context context) {
        if (context == null) return;
        try {
            SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) return;
            ensureVirtualStepSensorAvailable(sm);
            synchronized (TRACKED_MANAGERS) {
                TRACKED_MANAGERS.add(sm);
            }
        } catch (Throwable ignored) {}
    }

    public static int computeCurrentSteps(StepProfile profile) {
        if (profile == null || !profile.getEnabled()) return 0;
        String mode = profile.getMode();
        if ("AUTO_WALK".equalsIgnoreCase(mode)) {
            long elapsedSec = Math.max(0L, (System.currentTimeMillis() - sSessionStartMs) / 1000L);
            int added = (int) ((elapsedSec * Math.max(1, profile.getAutoStepsPerMin())) / 60L);
            return Math.max(0, profile.getTargetSteps() + added);
        }
        if ("MULTIPLIER".equalsIgnoreCase(mode)) {
            return Math.max(0, Math.round(profile.getTargetSteps() * Math.max(0.1f, profile.getMultiplier())));
        }
        return Math.max(0, profile.getTargetSteps());
    }

    @SuppressWarnings("unchecked")
    private static void ensureVirtualStepSensorAvailable(SensorManager sm) {
        try {
            Sensor existing = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            if (existing != null) {
                sVirtualStepSensor = existing;
                return;
            }
            Constructor<Sensor> ctor = Sensor.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            Sensor fake = ctor.newInstance();
            // Reuse a real existing hardware sensor handle so SystemSensorManager.registerListenerImpl()
            // passes nativeEnableSensor() and stores the app's SensorEventListener in mSensorListeners.
            int backingHandle = pickBackingSensorHandle(sm);
            ReflectUtils.setFieldValue(fake, "mName", "MultiSpace Step Counter");
            ReflectUtils.setFieldValue(fake, "mVendor", "MultiSpace");
            ReflectUtils.setFieldValue(fake, "mVersion", 1);
            ReflectUtils.setFieldValue(fake, "mHandle", backingHandle);
            ReflectUtils.setFieldValue(fake, "mType", Sensor.TYPE_STEP_COUNTER);
            ReflectUtils.setFieldValue(fake, "mStringType", Sensor.STRING_TYPE_STEP_COUNTER);
            ReflectUtils.setFieldValue(fake, "mMaxRange", 1000000f);
            ReflectUtils.setFieldValue(fake, "mResolution", 1.0f);
            ReflectUtils.setFieldValue(fake, "mPower", 0.2f);
            ReflectUtils.setFieldValue(fake, "mMinDelay", 0);
            sVirtualStepSensor = fake;

            Object fullListObj = ReflectUtils.getFieldValue(sm, "mFullSensorsList");
            if (fullListObj instanceof List) {
                ((List<Sensor>) fullListObj).add(fake);
            }
            Object byTypeObj = ReflectUtils.getFieldValue(sm, "mSensorListByType");
            if (byTypeObj instanceof SparseArray) {
                SparseArray<List<Sensor>> map = (SparseArray<List<Sensor>>) byTypeObj;
                map.put(Sensor.TYPE_STEP_COUNTER, Collections.unmodifiableList(Collections.singletonList(fake)));
            }
            Log.i(TAG, "Injected virtual TYPE_STEP_COUNTER sensor for sandbox (backingHandle=" + backingHandle + ").");
        } catch (Throwable t) {
            Log.w(TAG, "Could not inject virtual step sensor: " + t.getMessage());
        }
    }

    private static int pickBackingSensorHandle(SensorManager sm) {
        try {
            int[] preferredTypes = new int[]{
                    Sensor.TYPE_LIGHT,
                    Sensor.TYPE_PROXIMITY,
                    Sensor.TYPE_MAGNETIC_FIELD,
                    Sensor.TYPE_ACCELEROMETER
            };
            for (int type : preferredTypes) {
                Sensor s = sm.getDefaultSensor(type);
                if (s != null) {
                    Object h = ReflectUtils.getFieldValue(s, "mHandle");
                    if (h instanceof Integer) return (Integer) h;
                }
            }
            List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
            if (all != null && !all.isEmpty()) {
                Object h = ReflectUtils.getFieldValue(all.get(0), "mHandle");
                if (h instanceof Integer) return (Integer) h;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    @SuppressWarnings("unchecked")
    private static void dispatchToAllManagers() {
        VirtualCore core = VirtualCore.get();
        if (core == null) return;
        StepProfile profile = core.getEnvStore().loadConfig().getSteps();
        if (!profile.getEnabled()) return;

        int virtualSteps = computeCurrentSteps(profile);
        core.getEnvStore().setStat("virtual_steps", virtualSteps);

        List<SensorManager> managers;
        synchronized (TRACKED_MANAGERS) {
            managers = new ArrayList<>(TRACKED_MANAGERS);
        }
        if (managers.isEmpty()) return;

        List<SensorEventListener> snapshot = new ArrayList<>();
        Sensor sensor = sVirtualStepSensor;
        for (SensorManager sm : managers) {
            if (sm == null) continue;
            if (sensor == null) {
                sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            }
            Object listenersObj = ReflectUtils.getFieldValue(sm, "mSensorListeners");
            if (!(listenersObj instanceof Map)) continue;
            Map<?, ?> listenerMap = (Map<?, ?>) listenersObj;
            synchronized (listenerMap) {
                for (Object key : listenerMap.keySet()) {
                    if (key instanceof SensorEventListener && !snapshot.contains(key)) {
                        snapshot.add((SensorEventListener) key);
                    }
                }
            }
        }
        if (snapshot.isEmpty() || sensor == null) return;

        SensorEvent ev = buildSensorEvent(sensor, virtualSteps);
        if (ev == null) return;

        MAIN.post(() -> {
            for (SensorEventListener l : snapshot) {
                try {
                    l.onSensorChanged(ev);
                } catch (Throwable ignored) {}
            }
        });
    }

    private static SensorEvent buildSensorEvent(Sensor sensor, int steps) {
        try {
            Constructor<SensorEvent> ctor = SensorEvent.class.getDeclaredConstructor(int.class);
            ctor.setAccessible(true);
            SensorEvent ev = ctor.newInstance(1);
            ev.sensor = sensor;
            ev.accuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH;
            ev.timestamp = SystemClock.elapsedRealtimeNanos();
            ev.values[0] = (float) steps;
            return ev;
        } catch (Throwable t) {
            return null;
        }
    }
}
