package com.multispace.engine.hook;

import android.app.Application;
import android.content.ContentProvider;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.os.Build;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.compat.AndroidVersionCompat;
import com.multispace.engine.compat.ReflectUtils;
import com.multispace.engine.host.VirtualPackageParser;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import dalvik.system.PathClassLoader;

/**
 * Loads the target APK (+ Split APKs + extracted ABI .so libraries) into the current sandbox process,
 * builds a dedicated LoadedApk & ClassLoader, merges target Resources, instantiates the target
 * Application, and installs local ContentProviders.
 */
public final class TargetAppLoader {
    private static final String TAG = "MS_TargetLoader";

    private static volatile boolean sBound = false;
    private static volatile ClassLoader sTargetClassLoader;
    private static volatile Application sTargetApplication;
    private static volatile Resources sTargetResources;
    private static volatile Object sTargetLoadedApk;
    private static final Map<String, ContentProvider> sProviders = new ConcurrentHashMap<>();

    private TargetAppLoader() {}

    public static ClassLoader getTargetClassLoader() {
        return sTargetClassLoader;
    }

    public static Application getTargetApplication() {
        return sTargetApplication;
    }

    public static Resources getTargetResources() {
        return sTargetResources;
    }

    public static Object getTargetLoadedApk() {
        return sTargetLoadedApk;
    }

    public static ContentProvider getProvider(String authority) {
        return authority != null ? sProviders.get(authority) : null;
    }

    public static synchronized boolean ensureTargetBound(String targetPkg) {
        if (sBound && sTargetClassLoader != null) return true;
        VirtualCore core = VirtualCore.get();
        if (core == null) return false;

        try {
            Context shellCtx = core.getHostContext();
            VirtualPackageParser.PreparedTargetApp prepared = core.prepareCurrentTarget();
            if (prepared == null) return false;

            // 1. Enforce Android 14+ read-only DCL constraint on every loaded APK path
            List<String> allApkPaths = new ArrayList<>();
            allApkPaths.add(prepared.getBaseApkPath());
            for (String sp : prepared.getSplitApkPaths()) {
                allApkPaths.add(sp);
            }
            for (String p : allApkPaths) {
                File f = new File(p);
                if (f.getAbsolutePath().startsWith(shellCtx.getFilesDir().getParent())) {
                    AndroidVersionCompat.enforceReadOnlyForDcl(f);
                }
            }

            // 2. Build PathClassLoader covering base.apk + split_*.apk + nativeLib search paths
            //    and immediately hook GOT/PLT inside this exact ClassLoader's linker namespace.
            String dexPath = String.join(File.pathSeparator, allApkPaths);
            final String libSearchPath = prepared.getNativeLibDir();
            final String pkgFilter = targetPkg;
            PathClassLoader targetCl = new PathClassLoader(
                    dexPath,
                    libSearchPath,
                    shellCtx.getClassLoader().getParent()
            ) {
                private final java.util.Set<String> hookedLibs =
                        java.util.Collections.newSetFromMap(new ConcurrentHashMap<>());

                @Override
                public String findLibrary(String name) {
                    String path = super.findLibrary(name);
                    if (path != null && hookedLibs.add(path)) {
                        Object err = loadIntoThisNamespace(path, this);
                        if (err == null) {
                            // Match both virtual/<targetPkg>/lib and system /data/app/.../<targetPkg>/lib
                            String filter = path.contains("!/") ? path.substring(0, path.indexOf("!/")) : pkgFilter;
                            int count = com.multispace.engine.NativeEngine.hookMappedLibraries(filter);
                            Log.i(TAG, "Hooked target native library in namespace: " + name + " (slots=" + count + ")");
                        }
                    }
                    return path;
                }
            };
            sTargetClassLoader = targetCl;
            Thread.currentThread().setContextClassLoader(targetCl);

            // 3. Build AssetManager & Resources for base + split APKs
            sTargetResources = createTargetResources(shellCtx, allApkPaths);

            // 4. Construct & register LoadedApk in ActivityThread.mPackages
            ApplicationInfo targetAi = prepared.getPackageInfo().applicationInfo;
            Object loadedApk = createAndRegisterLoadedApk(shellCtx, targetAi, targetCl, sTargetResources);
            sTargetLoadedApk = loadedApk;

            // 5. Authentic AOSP startup sequence:
            //    attach(baseCtx) -> installLocalProviders -> load Xposed modules -> Application.onCreate()
            sTargetApplication = createTargetApplication(shellCtx, loadedApk, targetAi, targetCl, prepared);

            sBound = true;
            Log.i(TAG, "Bound target app: " + targetPkg
                    + " (splits=" + prepared.getSplitApkPaths().length
                    + ", providers=" + sProviders.size() + ")");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Failed to bind target app " + targetPkg, t);
            return false;
        }
    }

    private static Object loadIntoThisNamespace(String path, ClassLoader loader) {
        try {
            Runtime rt = Runtime.getRuntime();
            java.lang.reflect.Method m3 = ReflectUtils.findMethod(
                    Runtime.class, "nativeLoad", String.class, ClassLoader.class, Class.class);
            if (m3 != null) {
                return m3.invoke(rt, path, loader, null);
            }
            java.lang.reflect.Method m2 = ReflectUtils.findMethod(
                    Runtime.class, "nativeLoad", String.class, ClassLoader.class);
            if (m2 != null) {
                return m2.invoke(rt, path, loader);
            }
        } catch (Throwable t) {
            Log.w(TAG, "loadIntoThisNamespace failed: " + t.getMessage());
        }
        return "unavailable";
    }

    private static Resources createTargetResources(Context shellCtx, List<String> apkPaths) {
        try {
            AssetManager am = AssetManager.class.getDeclaredConstructor().newInstance();
            for (String path : apkPaths) {
                ReflectUtils.invoke(am, "addAssetPath", new Class<?>[]{String.class}, path);
            }
            Resources hostRes = shellCtx.getResources();
            return new Resources(am, hostRes.getDisplayMetrics(), hostRes.getConfiguration());
        } catch (Throwable t) {
            Log.w(TAG, "Falling back to host resources", t);
            return shellCtx.getResources();
        }
    }

    @SuppressWarnings("unchecked")
    private static Object createAndRegisterLoadedApk(
            Context shellCtx,
            ApplicationInfo ai,
            ClassLoader targetCl,
            Resources targetRes
    ) {
        try {
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
            if (at == null) return null;

            Class<?> compatInfoClass = ReflectUtils.findClass("android.content.res.CompatibilityInfo");
            Object defaultCompat = ReflectUtils.getStaticFieldValue(compatInfoClass, "DEFAULT_COMPATIBILITY_INFO");

            Object loadedApk = ReflectUtils.invoke(
                    at,
                    "getPackageInfoNoCheck",
                    new Class<?>[]{ApplicationInfo.class, compatInfoClass},
                    ai,
                    defaultCompat
            );
            if (loadedApk != null) {
                ReflectUtils.setFieldValue(loadedApk, "mClassLoader", targetCl);
                ReflectUtils.setFieldValue(loadedApk, "mResources", targetRes);
                ReflectUtils.setFieldValue(loadedApk, "mApplicationInfo", ai);
                // Re-instantiate AppComponentFactory via targetCl on Android 9+ if declared
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && ai.appComponentFactory != null) {
                    try {
                        Object factory = targetCl.loadClass(ai.appComponentFactory).getDeclaredConstructor().newInstance();
                        ReflectUtils.setFieldValue(loadedApk, "mAppComponentFactory", factory);
                    } catch (Throwable ignored) {}
                }
                if (ai.dataDir != null) {
                    File dataDirFile = new File(ai.dataDir);
                    ReflectUtils.setFieldValue(loadedApk, "mDataDir", ai.dataDir);
                    ReflectUtils.setFieldValue(loadedApk, "mDataDirFile", dataDirFile);
                    ReflectUtils.setFieldValue(loadedApk, "mDeviceProtectedDataDirFile", dataDirFile);
                    ReflectUtils.setFieldValue(loadedApk, "mCredentialProtectedDataDirFile", dataDirFile);
                }
                if (ai.sourceDir != null) {
                    ReflectUtils.setFieldValue(loadedApk, "mAppDir", ai.sourceDir);
                    ReflectUtils.setFieldValue(loadedApk, "mResDir", ai.sourceDir);
                }
                if (ai.nativeLibraryDir != null) {
                    ReflectUtils.setFieldValue(loadedApk, "mLibDir", ai.nativeLibraryDir);
                }
                if (ai.splitSourceDirs != null) {
                    ReflectUtils.setFieldValue(loadedApk, "mSplitAppDirs", ai.splitSourceDirs);
                    ReflectUtils.setFieldValue(loadedApk, "mSplitResDirs", ai.splitSourceDirs);
                }

                Map<String, WeakReference<Object>> packages =
                        (Map<String, WeakReference<Object>>) ReflectUtils.getFieldValue(at, "mPackages");
                if (packages != null) {
                    packages.put(ai.packageName, new WeakReference<>(loadedApk));
                }

                // Inside sandbox child processes (:p0..:p9), bind mBoundApplication.info & appInfo
                // cleanly, while staying conservative on HarmonyOS/EMUI where HwLoadedApk hooks it.
                VirtualCore vc = VirtualCore.get();
                boolean harmonyMode = AndroidVersionCompat.isHarmonyOrEmui()
                        || (vc != null && "HARMONY_COMPAT".equalsIgnoreCase(vc.getEnvStore().loadConfig().getKernelMode()));
                String curProc = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        ? Application.getProcessName()
                        : "";
                if (!harmonyMode && curProc != null && curProc.contains(":p")) {
                    Object boundApp = ReflectUtils.getFieldValue(at, "mBoundApplication");
                    if (boundApp != null) {
                        ReflectUtils.setFieldValue(boundApp, "info", loadedApk);
                        ReflectUtils.setFieldValue(boundApp, "appInfo", ai);
                    }
                }
            }
            return loadedApk;
        } catch (Throwable t) {
            Log.w(TAG, "createAndRegisterLoadedApk fallback", t);
            return null;
        }
    }

    private static Application createTargetApplication(
            Context shellCtx,
            Object loadedApk,
            ApplicationInfo ai,
            ClassLoader cl,
            VirtualPackageParser.PreparedTargetApp prepared
    ) {
        Application fallbackApp = (Application) shellCtx.getApplicationContext();
        Context baseCtx = createAppContext(shellCtx, loadedApk, ai);
        try {
            String appClassName = ai.className != null ? ai.className : Application.class.getName();
            Class<?> appClass = cl.loadClass(appClassName);
            Application app = (Application) appClass.getDeclaredConstructor().newInstance();

            ReflectUtils.invoke(app, "attach", new Class<?>[]{Context.class}, baseCtx);
            sTargetApplication = app;
            if (loadedApk != null) {
                ReflectUtils.setFieldValue(loadedApk, "mApplication", app);
            }
            // Install target ContentProviders BEFORE Application.onCreate() just like AOSP ActivityThread
            installLocalProviders(shellCtx, prepared.getPackageInfo(), cl);
            // Load enabled Xposed modules before Application.onCreate()
            com.multispace.engine.xposed.ContainerXposedRuntime.loadModules(shellCtx, prepared, cl);

            de.robv.android.xposed.XposedBridge.dispatchLifecycleBefore(app, "onCreate");
            app.onCreate();
            de.robv.android.xposed.XposedBridge.dispatchLifecycleAfter(app, "onCreate");
            ensureActivityThreadApplicationHealthy(loadedApk, app, fallbackApp);
            return app;
        } catch (Throwable t) {
            Log.w(TAG, "Target Application creation fallback (" + ai.className + "): " + t.getMessage(), t);
            Application safeApp = fallbackApp;
            try {
                Application plain = new Application();
                ReflectUtils.invoke(plain, "attach", new Class<?>[]{Context.class}, baseCtx);
                safeApp = plain;
            } catch (Throwable ignored) {}
            sTargetApplication = safeApp;
            if (loadedApk != null) {
                ReflectUtils.setFieldValue(loadedApk, "mApplication", safeApp);
            }
            installLocalProviders(shellCtx, prepared.getPackageInfo(), cl);
            com.multispace.engine.xposed.ContainerXposedRuntime.loadModules(shellCtx, prepared, cl);
            ensureActivityThreadApplicationHealthy(loadedApk, safeApp, fallbackApp);
            return safeApp;
        }
    }

    @SuppressWarnings("unchecked")
    private static void ensureActivityThreadApplicationHealthy(
            Object loadedApk,
            Application targetApp,
            Application fallbackApp
    ) {
        try {
            Application nonNullApp = targetApp != null ? targetApp : fallbackApp;
            if (loadedApk != null && ReflectUtils.getFieldValue(loadedApk, "mApplication") == null) {
                ReflectUtils.setFieldValue(loadedApk, "mApplication", nonNullApp);
            }
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
            if (at == null) return;
            if (ReflectUtils.getFieldValue(at, "mInitialApplication") == null && nonNullApp != null) {
                ReflectUtils.setFieldValue(at, "mInitialApplication", nonNullApp);
            }
            List<Application> allApps = (List<Application>) ReflectUtils.getFieldValue(at, "mAllApplications");
            if (allApps != null) {
                allApps.removeIf(a -> a == null);
                if (nonNullApp != null && !allApps.contains(nonNullApp)) {
                    allApps.add(nonNullApp);
                }
            }
        } catch (Throwable ignored) {}
    }

    private static Context createAppContext(Context shellCtx, Object loadedApk, ApplicationInfo ai) {
        try {
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
            Class<?> ctxImplClass = ReflectUtils.findClass("android.app.ContextImpl");
            Class<?> loadedApkClass = ReflectUtils.findClass("android.app.LoadedApk");
            if (at != null && ctxImplClass != null && loadedApkClass != null && loadedApk != null) {
                Context ctx = (Context) ReflectUtils.invokeStatic(
                        ctxImplClass,
                        "createAppContext",
                        new Class<?>[]{atClass, loadedApkClass},
                        at,
                        loadedApk
                );
                if (ctx != null) {
                    AndroidVersionCompat.fixContextPackageForBinder(ctx, shellCtx.getPackageName());
                    return ctx;
                }
            }
        } catch (Throwable ignored) {}
        return shellCtx;
    }

    private static void installLocalProviders(Context shellCtx, PackageInfo pkgInfo, ClassLoader cl) {
        if (pkgInfo.providers == null) return;
        Context appCtx = sTargetApplication != null ? sTargetApplication : shellCtx;
        for (ProviderInfo pi : pkgInfo.providers) {
            if (pi == null || pi.name == null || pi.authority == null) continue;
            // Skip AndroidX Startup / ProfileInstaller providers that expect system registration
            if (pi.name.startsWith("androidx.startup.") || pi.name.startsWith("androidx.profileinstaller.")) {
                continue;
            }
            try {
                Class<?> pClass = cl.loadClass(pi.name);
                ContentProvider cp = (ContentProvider) pClass.getDeclaredConstructor().newInstance();
                cp.attachInfo(appCtx, pi);
                for (String auth : pi.authority.split(";")) {
                    sProviders.put(auth, cp);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Skipped provider " + pi.name + ": " + t.getMessage());
            }
        }
    }
}
