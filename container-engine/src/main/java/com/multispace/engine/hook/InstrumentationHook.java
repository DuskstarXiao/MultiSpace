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

            InstrumentationHook hook = new InstrumentationHook(orig);
            // Copy internal Instrumentation fields (especially mThread!) from the system Instrumentation
            // so apps & DEX packers calling mInstrumentation.newApplication() / getFactory() do not hit
            // "Uninitialized ActivityThread, disabling AppComponentFactory".
            String[] fieldsToCopy = new String[]{
                    "mThread", "mMessageQueue", "mInstrContext", "mAppContext", "mComponent", "mUiAutomation"
            };
            for (String fName : fieldsToCopy) {
                Object val = ReflectUtils.getFieldValue(orig, fName);
                if (val != null) {
                    ReflectUtils.setFieldValue(hook, fName, val);
                }
            }
            ReflectUtils.setFieldValue(at, "mInstrumentation", hook);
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
            ensureTargetParcelClassLoaders(activity, icicle);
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
            ensureTargetParcelClassLoaders(activity, icicle);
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
        Intent effective = unwrapIntentIfNeeded(intent);
        boolean isTarget = isTargetActivity(activity);
        if (isTarget) {
            ClassLoader targetCl = TargetAppLoader.getTargetClassLoader();
            if (effective != null && targetCl != null) {
                effective.setExtrasClassLoader(targetCl);
            }
            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(activity, "onNewIntent", effective);
        }
        base.callActivityOnNewIntent(activity, effective);
        if (isTarget) {
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(activity, "onNewIntent", effective);
        }
    }

    private static Intent unwrapIntentIfNeeded(Intent intent) {
        if (intent == null) return null;
        try {
            if (intent.hasExtra(com.multispace.engine.host.VirtualProcessManager.EXTRA_TARGET_INTENT)) {
                intent.setExtrasClassLoader(InstrumentationHook.class.getClassLoader());
                Intent unwrapped = intent.getParcelableExtra(
                        com.multispace.engine.host.VirtualProcessManager.EXTRA_TARGET_INTENT
                );
                if (unwrapped != null) {
                    return unwrapped;
                }
            }
        } catch (Throwable ignored) {}
        return intent;
    }

    private static void ensureTargetParcelClassLoaders(Activity activity, Bundle icicle) {
        ClassLoader targetCl = TargetAppLoader.getTargetClassLoader();
        if (targetCl == null) return;
        if (icicle != null) {
            icicle.setClassLoader(targetCl);
        }
        if (activity != null) {
            Intent intent = activity.getIntent();
            if (intent != null) {
                intent.setExtrasClassLoader(targetCl);
            }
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
        String targetPkg = core != null ? core.getTargetPackageName() : null;
        int themeRes = resolveTargetThemeResource(activity, core);

        boolean replacedResources = false;
        if (targetRes != null && !resourcesBelongToTarget(activity.getResources(), targetPkg, themeRes)) {
            ReflectUtils.setFieldValue(activity, "mResources", targetRes);
            ReflectUtils.setFieldValue(activity.getBaseContext(), "mResources", targetRes);
            replacedResources = true;
        }

        // Ensure the authentic target Activity/Application theme (e.g. Theme.AppCompat.*) is actually applied.
        // CRITICAL: ContextThemeWrapper.setTheme(resid) is a no-op if mThemeResource == resid, so whenever
        // we replace mResources or re-apply themeRes we MUST clear BOTH mTheme AND mThemeResource first!
        if (themeRes != 0) {
            Object curThemeResObj = ReflectUtils.getFieldValue(activity, "mThemeResource");
            int curThemeRes = curThemeResObj instanceof Integer ? (Integer) curThemeResObj : 0;
            boolean needApply = replacedResources
                    || curThemeRes == 0
                    || isShellOrGenericPlatformTheme(curThemeRes)
                    || (curThemeRes != themeRes && (themeRes >>> 24) == 0x7f);
            if (needApply) {
                ReflectUtils.setFieldValue(activity, "mTheme", null);
                ReflectUtils.setFieldValue(activity, "mThemeResource", 0);
                if (replacedResources) {
                    ReflectUtils.setFieldValue(activity.getBaseContext(), "mTheme", null);
                    ReflectUtils.setFieldValue(activity.getBaseContext(), "mThemeResource", 0);
                }
                activity.setTheme(themeRes);
            }
        }
    }

    private int resolveTargetThemeResource(Activity activity, VirtualCore core) {
        int themeRes = 0;
        Object actInfoObj = ReflectUtils.getFieldValue(activity, "mActivityInfo");
        if (actInfoObj instanceof android.content.pm.ActivityInfo) {
            themeRes = ((android.content.pm.ActivityInfo) actInfoObj).getThemeResource();
        }
        if ((themeRes == 0 || isShellOrGenericPlatformTheme(themeRes)) && core != null) {
            android.content.pm.ActivityInfo parsed = core.getPackageParser().findActivityInfo(activity.getClass().getName());
            if (parsed != null) {
                int parsedTheme = parsed.getThemeResource();
                if (parsedTheme != 0) {
                    themeRes = parsedTheme;
                    ReflectUtils.setFieldValue(activity, "mActivityInfo", parsed);
                }
            }
            if (themeRes == 0 || isShellOrGenericPlatformTheme(themeRes)) {
                com.multispace.engine.host.VirtualPackageParser.PreparedTargetApp prepared =
                        core.getPackageParser().getPrepared();
                if (prepared != null && prepared.getPackageInfo().applicationInfo != null) {
                    int appTheme = prepared.getPackageInfo().applicationInfo.theme;
                    if (appTheme != 0) themeRes = appTheme;
                }
            }
        }
        return themeRes;
    }

    private boolean resourcesBelongToTarget(Resources res, String targetPkg, int sampleTargetResId) {
        if (res == null || targetPkg == null || targetPkg.isEmpty()) return false;
        if (res == TargetAppLoader.getTargetResources()) return true;
        if (sampleTargetResId != 0 && (sampleTargetResId >>> 24) == 0x7f) {
            try {
                String resPkg = res.getResourcePackageName(sampleTargetResId);
                if (targetPkg.equals(resPkg)) return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
        try {
            // Check whether this Resources instance can resolve at least one target app identifier
            if (res.getIdentifier("app_name", "string", targetPkg) != 0) return true;
        } catch (Throwable ignored) {}
        return false;
    }

    private boolean isShellOrGenericPlatformTheme(int themeRes) {
        return themeRes == android.R.style.Theme_DeviceDefault_Light_NoActionBar
                || themeRes == android.R.style.Theme_Translucent_NoTitleBar;
    }
}
