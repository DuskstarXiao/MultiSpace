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

    /**
     * Returns an already-installed target ContentProvider by authority, OR lazily instantiates
     * and attaches it on demand (e.g., when a DEX packer's attachBaseContext() queries one of
     * the target app's own ContentProviders like SensorsDataContentProvider before installLocalProviders()
     * finishes, preventing fallback to the non-exported host target provider UID!).
     */
    public static ContentProvider getOrInstallProviderByAuthority(String authority) {
        if (authority == null) return null;
        ContentProvider existing = sProviders.get(authority);
        if (existing != null) return existing;

        VirtualCore core = VirtualCore.get();
        ClassLoader cl = sTargetClassLoader;
        if (core == null || cl == null) return null;

        ProviderInfo pi = core.getPackageParser().findProviderByAuthority(authority);
        if (pi == null || pi.name == null || pi.name.startsWith("androidx.profileinstaller.")) {
            return null;
        }
        synchronized (sProviders) {
            existing = sProviders.get(authority);
            if (existing != null) return existing;
            Context appCtx = sTargetApplication != null ? sTargetApplication : core.getHostContext();
            try {
                Class<?> pClass = cl.loadClass(pi.name);
                ContentProvider cp = (ContentProvider) pClass.getDeclaredConstructor().newInstance();
                // Pre-register BEFORE attachInfo so re-entrant queries during onCreate() resolve cleanly
                if (pi.authority != null) {
                    for (String auth : pi.authority.split(";")) {
                        sProviders.put(auth, cp);
                    }
                } else {
                    sProviders.put(authority, cp);
                }
                cp.attachInfo(appCtx, pi);
                Log.i(TAG, "Lazily installed local target provider: " + pi.name + " (" + authority + ")");
                return cp;
            } catch (Throwable t) {
                if (pi.authority != null) {
                    for (String auth : pi.authority.split(";")) {
                        sProviders.remove(auth);
                    }
                } else {
                    sProviders.remove(authority);
                }
                Log.w(TAG, "Lazy provider install failed for " + pi.name + ": " + t.getMessage());
                return null;
            }
        }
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

            // 2. Build a GENUINE PathClassLoader (never an anonymous subclass!) covering:
            //    - Parent shared-library ClassLoader (targetAi.sharedLibraryFiles + org.apache.http.legacy +
            //      androidx.window.extensions + OEM <uses-library> jars/APKs), matching AOSP LoadedApk!
            //    - Target base.apk + split_*.apk + nativeLib search paths.
            ApplicationInfo targetAi = prepared.getPackageInfo().applicationInfo;
            ClassLoader parentCl = buildSharedLibrariesClassLoader(shellCtx, targetAi);
            String dexPath = String.join(File.pathSeparator, allApkPaths);
            final String libSearchPath = prepared.getNativeLibDir();
            PathClassLoader targetCl = new PathClassLoader(
                    dexPath,
                    libSearchPath,
                    parentCl
            );
            sTargetClassLoader = targetCl;
            Thread.currentThread().setContextClassLoader(targetCl);

            // 3. Build authentic OS-managed Resources (preserving Splits, SharedLibraries & OEM RRO overlays)
            sTargetResources = createTargetResources(shellCtx, targetPkg, targetAi, allApkPaths);

            // 4. Construct & register LoadedApk in ActivityThread.mPackages
            Object loadedApk = createAndRegisterLoadedApk(shellCtx, targetAi, targetCl, sTargetResources);
            sTargetLoadedApk = loadedApk;

            // 5. Authentic AOSP startup sequence:
            //    attach(baseCtx) -> installLocalProviders -> load Xposed modules -> Application.onCreate()
            sTargetApplication = createTargetApplication(shellCtx, loadedApk, targetAi, targetCl, prepared);
            com.multispace.engine.proxy.ActivityManagerProxy.hookCachedContentProviders();

            // 6. Post-bind backup ELF GOT sweep for any native libs loaded during Application.onCreate()
            try {
                com.multispace.engine.NativeEngine.hookMappedLibraries(targetPkg);
            } catch (Throwable ignored) {}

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

    /**
     * Builds a parent PathClassLoader carrying all declared target shared libraries
     * (e.g. org.apache.http.legacy.jar, androidx.window.extensions.jar, OEM shared libs)
     * so target classes resolving Apache HTTP Client or optional system libraries never throw
     * ClassNotFoundException on Android 9~16.
     */
    private static ClassLoader buildSharedLibrariesClassLoader(Context shellCtx, ApplicationInfo targetAi) {
        ClassLoader bootParent = shellCtx.getClassLoader().getParent();
        try {
            java.util.LinkedHashSet<String> libPaths = new java.util.LinkedHashSet<>();
            if (targetAi != null && targetAi.sharedLibraryFiles != null) {
                for (String p : targetAi.sharedLibraryFiles) {
                    if (p != null && !p.isEmpty() && new File(p).exists()) {
                        libPaths.add(p);
                    }
                }
            }
            // Also inspect Android 10+ ApplicationInfo.sharedLibraryInfos -> SharedLibraryInfo.getAllCodePaths()
            if (targetAi != null) {
                Object infosObj = ReflectUtils.getFieldValue(targetAi, "sharedLibraryInfos");
                if (infosObj instanceof List) {
                    for (Object info : (List<?>) infosObj) {
                        Object pathsObj = ReflectUtils.invoke(info, "getAllCodePaths", new Class<?>[0]);
                        if (pathsObj instanceof List) {
                            for (Object p : (List<?>) pathsObj) {
                                if (p instanceof String && !((String) p).isEmpty() && new File((String) p).exists()) {
                                    libPaths.add((String) p);
                                }
                            }
                        }
                    }
                }
            }
            // Also include shell's own OS-resolved sharedLibraryFiles (exact /system or /system_ext paths
            // for org.apache.http.legacy, androidx.window.extensions, android.test.base on Android 12~16)
            try {
                ApplicationInfo shellAi = shellCtx.getPackageManager().getApplicationInfo(
                        shellCtx.getPackageName(),
                        android.content.pm.PackageManager.GET_SHARED_LIBRARY_FILES
                );
                if (shellAi != null && shellAi.sharedLibraryFiles != null) {
                    for (String p : shellAi.sharedLibraryFiles) {
                        if (p != null && !p.isEmpty() && new File(p).exists()) {
                            libPaths.add(p);
                        }
                    }
                }
            } catch (Throwable ignored) {}
            // Ensure Apache HTTP Legacy & common framework optional libraries are always reachable if present
            String[] commonFrameworkLibs = new String[]{
                    "/system/framework/org.apache.http.legacy.jar",
                    "/system_ext/framework/org.apache.http.legacy.jar",
                    "/system/framework/org.apache.http.legacy.boot.jar",
                    "/system/framework/android.test.base.jar"
            };
            for (String p : commonFrameworkLibs) {
                File f = new File(p);
                if (f.isFile() && f.canRead()) {
                    libPaths.add(p);
                }
            }
            if (!libPaths.isEmpty()) {
                String joined = String.join(File.pathSeparator, libPaths);
                Log.i(TAG, "Mounted " + libPaths.size() + " shared library path(s) for target ClassLoader.");
                return new PathClassLoader(joined, null, bootParent);
            }
        } catch (Throwable t) {
            Log.w(TAG, "buildSharedLibrariesClassLoader fallback", t);
        }
        return bootParent;
    }

    private static Resources createTargetResources(
            Context shellCtx,
            String targetPkg,
            ApplicationInfo targetAi,
            List<String> apkPaths
    ) {
        // 1. Prefer OS-managed Resources via PackageManager for installed REFERENCE targets:
        //    automatically includes all Split APKs, SharedLibraries (WebView/Trichrome), and OEM RRO overlays!
        try {
            Resources osRes = shellCtx.getPackageManager().getResourcesForApplication(targetPkg);
            if (osRes != null) {
                return osRes;
            }
        } catch (Throwable t) {
            Log.w(TAG, "getResourcesForApplication fallback for " + targetPkg + ": " + t.getMessage());
        }
        // 2. Fallback for COPY mode or uninstalled targets: build AssetManager + shared libraries
        try {
            AssetManager am = AssetManager.class.getDeclaredConstructor().newInstance();
            for (String path : apkPaths) {
                ReflectUtils.invoke(am, "addAssetPath", new Class<?>[]{String.class}, path);
            }
            if (targetAi != null && targetAi.sharedLibraryFiles != null) {
                for (String lib : targetAi.sharedLibraryFiles) {
                    if (lib != null && !lib.isEmpty()) {
                        ReflectUtils.invoke(am, "addAssetPathAsSharedLibrary", new Class<?>[]{String.class}, lib);
                    }
                }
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
                ReflectUtils.setFieldValue(loadedApk, "mPackageName", ai.packageName);
                ReflectUtils.setFieldValue(loadedApk, "mClassLoader", targetCl);
                ReflectUtils.setFieldValue(loadedApk, "mDefaultClassLoader", targetCl);
                ReflectUtils.setFieldValue(loadedApk, "mBaseClassLoader", targetCl);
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
                if (ai.sharedLibraryFiles != null) {
                    ReflectUtils.setFieldValue(loadedApk, "mSharedLibraries", ai.sharedLibraryFiles);
                }

                Map<String, WeakReference<Object>> packages =
                        (Map<String, WeakReference<Object>>) ReflectUtils.getFieldValue(at, "mPackages");
                if (packages != null) {
                    packages.put(ai.packageName, new WeakReference<>(loadedApk));
                }

                // Inside sandbox child processes (:p0..:p9), bind mBoundApplication.info & appInfo
                // so packers & SDKs inspecting ActivityThread.mBoundApplication see the target LoadedApk.
                // Map :p0 -> targetPkg (the ONE main process) and :p1..:p9 -> targetPkg:pN so
                // secondary processes never race with :p0 on main-process-only init / SQLite / MMKV locks!
                String curProc = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        ? Application.getProcessName()
                        : "";
                if (curProc != null && curProc.contains(":p")) {
                    try {
                        Object boundApp = ReflectUtils.getFieldValue(at, "mBoundApplication");
                        if (boundApp != null) {
                            String virtualProc = resolveVirtualProcessName(curProc, ai.packageName);
                            ReflectUtils.setFieldValue(boundApp, "info", loadedApk);
                            ReflectUtils.setFieldValue(boundApp, "appInfo", ai);
                            ReflectUtils.setFieldValue(boundApp, "processName", virtualProc);
                        }
                    } catch (Throwable ignored) {}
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
            ReflectUtils.setFieldValue(baseCtx, "mOuterContext", app);
            AndroidVersionCompat.fixContextPackageForBinder(baseCtx, shellCtx.getPackageName());
            sTargetApplication = app;
            if (loadedApk != null) {
                ReflectUtils.setFieldValue(loadedApk, "mApplication", app);
            }
            // Point ActivityThread.mInitialApplication to the target Application inside :p0..:p9
            // BEFORE Application.onCreate() so SDKs & DEX packers calling ActivityThread.currentApplication()
            // receive the authentic target Application instance instead of ShellApplication!
            try {
                Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
                Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
                if (at != null) {
                    ReflectUtils.setFieldValue(at, "mInitialApplication", app);
                }
            } catch (Throwable ignored) {}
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

    /**
     * Maps a sandbox stub process name (`<shellPkg>:p0..:p9`) to its virtualized target process name:
     * `:p0` always maps to `targetPkg` (main process), while `:p1..:p9` map to `<targetPkg>:p1..:p9`
     * so background/push/web child processes do not falsely detect themselves as the main process.
     */
    public static String resolveVirtualProcessName(String stubProcessName, String targetPkg) {
        if (targetPkg == null) return stubProcessName;
        if (stubProcessName == null || stubProcessName.isEmpty()) return targetPkg;
        int colonIdx = stubProcessName.lastIndexOf(":p");
        if (colonIdx < 0) return targetPkg;
        String suffix = stubProcessName.substring(colonIdx);
        return ":p0".equals(suffix) ? targetPkg : (targetPkg + suffix);
    }

    /**
     * Creates a dedicated ContextImpl bound to the target LoadedApk for a virtual Service instance,
     * keeping its mOuterContext, mBasePackageName, and Binder AttributionSource consistent with AOSP.
     */
    public static Context createServiceContext(Context fallbackCtx, android.app.Service serviceInstance) {
        VirtualCore core = VirtualCore.get();
        Object loadedApk = sTargetLoadedApk;
        VirtualPackageParser.PreparedTargetApp prepared =
                core != null ? core.getPackageParser().getPrepared() : null;
        if (core != null && loadedApk != null && prepared != null && prepared.getPackageInfo().applicationInfo != null) {
            Context ctx = createAppContext(core.getHostContext(), loadedApk, prepared.getPackageInfo().applicationInfo);
            if (ctx != null && ctx != core.getHostContext()) {
                if (serviceInstance != null) {
                    ReflectUtils.setFieldValue(ctx, "mOuterContext", serviceInstance);
                }
                AndroidVersionCompat.fixContextPackageForBinder(ctx, core.getShellPackageName());
                return ctx;
            }
        }
        return sTargetApplication != null ? sTargetApplication : fallbackCtx;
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
                    ReflectUtils.setFieldValue(ctx, "mBasePackageName", ai.packageName);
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
        VirtualCore core = VirtualCore.get();
        String curProc = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? Application.getProcessName() : "";
        int curSlot = 0;
        if (curProc != null && curProc.contains(":p")) {
            try {
                curSlot = Integer.parseInt(curProc.substring(curProc.lastIndexOf(":p") + 2));
            } catch (Throwable ignored) {}
        }
        String targetPkg = pkgInfo.packageName;
        for (ProviderInfo pi : pkgInfo.providers) {
            if (pi == null || pi.name == null || pi.authority == null) continue;
            // Only skip ProfileInstaller (attempts to write ART profile into system /data/misc/profiles)
            if (pi.name.startsWith("androidx.profileinstaller.")) {
                continue;
            }
            // Match AOSP multi-process provider placement: only eager-install providers whose target
            // process maps to the current stub slot (:p0 vs :p1..:p9). Other providers remain lazily
            // installable on demand via getOrInstallProviderByAuthority().
            if (core != null && curSlot > 0) {
                int providerSlot = core.getProcessManager().allocateSlot(pi.processName, targetPkg);
                if (providerSlot != curSlot) continue;
            }
            try {
                // Skip if already lazily installed during packer attachBaseContext()
                String firstAuth = pi.authority.split(";")[0];
                if (sProviders.containsKey(firstAuth)) continue;
                Class<?> pClass = cl.loadClass(pi.name);
                ContentProvider cp = (ContentProvider) pClass.getDeclaredConstructor().newInstance();
                for (String auth : pi.authority.split(";")) {
                    sProviders.put(auth, cp);
                }
                cp.attachInfo(appCtx, pi);
            } catch (Throwable t) {
                for (String auth : pi.authority.split(";")) {
                    sProviders.remove(auth);
                }
                Log.w(TAG, "Skipped provider " + pi.name + ": " + t.getMessage());
            }
        }
    }
}
