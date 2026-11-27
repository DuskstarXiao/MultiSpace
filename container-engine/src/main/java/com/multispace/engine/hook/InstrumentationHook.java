package com.multispace.engine.hook;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.ReflectUtils;

/**
 * Wraps ActivityThread.mInstrumentation to instantiate target Activities using the target APK's
 * PathClassLoader and bind target Application & Resources during Activity creation.
 */
public final class InstrumentationHook extends Instrumentation {
    private static final String TAG = "MS_InstrHook";
    private final Instrumentation base;

    private InstrumentationHook(Instrumentation base) {
        this.base = base;
    }

    public static void install() {
        try {
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
            if (at == null) return;
            Instrumentation orig = (Instrumentation) ReflectUtils.getFieldValue(at, "mInstrumentation");
            if (orig == null || orig instanceof InstrumentationHook) return;

            ReflectUtils.setFieldValue(at, "mInstrumentation", new InstrumentationHook(orig));
            Log.i(TAG, "InstrumentationHook installed.");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to install InstrumentationHook", t);
        }
    }

    @Override
    public Activity newActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        VirtualCore core = VirtualCore.get();
        ClassLoader targetCl = TargetAppLoader.getTargetClassLoader();
        Log.i(TAG, "newActivity: className=" + className + " targetCl=" + (targetCl != null));
        if (core != null && core.isTargetConfigured() && targetCl != null) {
            boolean isStub = className.startsWith("com.multispace.shell.")
                    || className.startsWith("com.multispace.engine.stub.");
            if (!isStub) {
                // Ensure any pre-cached Settings / ActivityThread.mProviderMap IContentProviders
                // are wrapped BEFORE Activity.attach() -> PhoneWindow.<init>() queries Settings.Global!
                com.multispace.engine.proxy.ActivityManagerProxy.hookCachedContentProviders();
                try {
                    return (Activity) targetCl.loadClass(className).getDeclaredConstructor().newInstance();
                } catch (Throwable t) {
                    Log.w(TAG, "Target ClassLoader failed for " + className + ", delegating with targetCl", t);
                    return base.newActivity(targetCl, className, intent);
                }
            }
        }
        return base.newActivity(cl, className, intent);
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle) {
        Log.i(TAG, "callActivityOnCreate: " + (activity != null ? activity.getClass().getName() : "null"));
        patchTargetActivityContext(activity);
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onCreate", icicle);
        }
        base.callActivityOnCreate(activity, icicle);
        if (isTarget) {
            try {
                VirtualCore core = VirtualCore.get();
                if (core != null && core.isTargetConfigured()) {
                    com.multispace.engine.NativeEngine.hookMappedLibraries(core.getTargetPackageName());
                }
            } catch (Throwable ignored) {}
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onCreate", icicle);
            com.multispace.engine.proxy.AdBlockEngine.maybeDismissAdActivity(activity);
        }
    }

    @Override
    public void callActivityOnCreate(Activity activity, Bundle icicle, PersistableBundle persistentState) {
        patchTargetActivityContext(activity);
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onCreate", icicle);
        }
        base.callActivityOnCreate(activity, icicle, persistentState);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onCreate", icicle);
        }
    }

    @Override
    public void callActivityOnStart(Activity activity) {
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onStart");
        }
        base.callActivityOnStart(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onStart");
        }
    }

    @Override
    public void callActivityOnResume(Activity activity) {
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onResume");
        }
        base.callActivityOnResume(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onResume");
        }
    }

    @Override
    public void callActivityOnPause(Activity activity) {
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onPause");
        }
        base.callActivityOnPause(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onPause");
        }
    }

    @Override
    public void callActivityOnStop(Activity activity) {
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onStop");
        }
        base.callActivityOnStop(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onStop");
        }
    }

    @Override
    public void callActivityOnDestroy(Activity activity) {
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onDestroy");
        }
        base.callActivityOnDestroy(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onDestroy");
        }
    }

    @Override
    public void callActivityOnNewIntent(Activity activity, Intent intent) {
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onNewIntent", intent);
        }
        base.callActivityOnNewIntent(activity, intent);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onNewIntent", intent);
        }
    }

    private boolean isTargetActivity(Activity activity) {
        if (activity == null) return false;
        String cls = activity.getClass().getName();
        return !cls.startsWith("com.multispace.shell.") && !cls.startsWith("com.multispace.engine.stub.");
    }

    private void patchTargetActivityContext(Activity activity) {
        if (activity == null) return;
        String cls = activity.getClass().getName();
        if (cls.startsWith("com.multispace.shell.") || cls.startsWith("com.multispace.engine.stub.")) {
            return;
        }
        VirtualCore core = VirtualCore.get();
        if (core != null) {
            com.multispace.engine.compat.AndroidVersionCompat.fixContextPackageForBinder(
                    activity.getBaseContext(),
                    core.getShellPackageName()
            );
            com.multispace.engine.compat.AndroidVersionCompat.fixContextPackageForBinder(
                    activity,
                    core.getShellPackageName()
            );
            com.multispace.engine.proxy.StepCounterProxy.attachSensorManager(activity);
        }
        Application targetApp = TargetAppLoader.getTargetApplication();
        if (targetApp != null) {
            ReflectUtils.setFieldValue(activity, "mApplication", targetApp);
        }
        Resources targetRes = TargetAppLoader.getTargetResources();
        if (targetRes != null && activity.getResources() != targetRes) {
            ReflectUtils.setFieldValue(activity, "mResources", targetRes);
            ReflectUtils.setFieldValue(activity.getBaseContext(), "mResources", targetRes);
            // Reset lazily cached mTheme so AppCompat/Material themes resolve from target APK resources
            ReflectUtils.setFieldValue(activity, "mTheme", null);
            ReflectUtils.setFieldValue(activity.getBaseContext(), "mTheme", null);
            Object actInfo = ReflectUtils.getFieldValue(activity, "mActivityInfo");
            if (actInfo instanceof android.content.pm.ActivityInfo) {
                int themeRes = ((android.content.pm.ActivityInfo) actInfo).getThemeResource();
                if (themeRes != 0) {
                    activity.setTheme(themeRes);
                }
            }
        }
    }
}
