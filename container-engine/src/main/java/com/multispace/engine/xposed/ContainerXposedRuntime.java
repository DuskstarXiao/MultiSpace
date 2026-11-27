package com.multispace.engine.xposed;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import com.multispace.engine.VirtualCore;
import com.multispace.engine.host.VirtualPackageParser;
import com.multispace.protocol.CloneConfig;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.PathClassLoader;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Loads enabled built-in and external Xposed modules into the target sandbox process.
 */
public final class ContainerXposedRuntime {
    private static final String TAG = "MS_XposedRuntime";

    public static final String BUILTIN_DISABLE_FLAG_SECURE = "builtin:disable_flag_secure";
    public static final String BUILTIN_ACTIVITY_TRACER = "builtin:activity_tracer";
    public static final String BUILTIN_XPOSED_SELF_CHECK = "builtin:xposed_self_check";

    private static volatile boolean sLoaded = false;

    private ContainerXposedRuntime() {}

    public static File getLogFile(Context ctx) {
        return new File(ctx.getFilesDir(), "xposed_logs.txt");
    }

    public static String readRecentLogs(Context ctx) {
        String raw = XposedBridge.readRecentLogs(getLogFile(ctx));
        if (raw.isEmpty()) {
            return "暂无模块运行日志。\n请先在当前分身启用至少一个内置或外部 Xposed 模块，然后启动分身查看。";
        }
        return raw;
    }

    public static synchronized void loadModules(
            Context shellCtx,
            VirtualPackageParser.PreparedTargetApp prepared,
            ClassLoader targetCl
    ) {
        if (sLoaded) return;
        sLoaded = true;

        VirtualCore core = VirtualCore.get();
        if (core == null || prepared == null) return;

        File logFile = getLogFile(shellCtx);
        if (logFile.isFile()) {
            // Start a fresh current-session trace so host log viewer shows accurate live hooks
            //noinspection ResultOfMethodCallIgnored
            logFile.delete();
        }
        XposedBridge.initLogFile(logFile);

        CloneConfig cfg = core.getEnvStore().loadConfig();
        List<String> enabled = cfg.getXposedModules();
        if (enabled == null || enabled.isEmpty()) {
            return;
        }

        XC_LoadPackage.LoadPackageParam lpparam = new XC_LoadPackage.LoadPackageParam();
        lpparam.packageName = prepared.getTargetPackage();
        lpparam.processName = prepared.getTargetPackage();
        lpparam.classLoader = targetCl;
        lpparam.appInfo = prepared.getPackageInfo().applicationInfo;
        lpparam.isFirstApplication = true;

        XposedBridge.log("=== MultiSpace Xposed Runtime 启动 ===");
        XposedBridge.log("引擎: " + XposedBridge.getEngineSummary());
        XposedBridge.log("目标应用: " + lpparam.packageName + " | 已启用模块数: " + enabled.size());

        for (String modId : enabled) {
            if (modId == null || modId.trim().isEmpty()) continue;
            try {
                if (modId.startsWith("builtin:")) {
                    loadBuiltinModule(modId, lpparam);
                } else {
                    loadExternalXposedApk(shellCtx, modId, lpparam);
                }
            } catch (Throwable t) {
                XposedBridge.log("模块加载异常 [" + modId + "]: " + t.getMessage());
                Log.w(TAG, "Failed loading module " + modId, t);
            }
        }
        XposedBridge.log("模块初始化完毕，已注册 Hook 数: " + XposedBridge.getRegisteredHookCount());
    }

    private static void loadBuiltinModule(String modId, XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        switch (modId) {
            case BUILTIN_DISABLE_FLAG_SECURE: {
                IXposedHookLoadPackage mod = param -> {
                    XposedBridge.log("[builtin:disable_flag_secure] 已注入，正在监听 Activity.onCreate/onResume 解除 FLAG_SECURE");
                    XC_MethodHook clearSecure = new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            if (p.thisObject instanceof Activity) {
                                Window w = ((Activity) p.thisObject).getWindow();
                                if (w != null) {
                                    w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
                                }
                            }
                        }
                    };
                    XposedHelpers.findAndHookMethod(Activity.class, "onCreate", Bundle.class, clearSecure);
                    XposedHelpers.findAndHookMethod(Activity.class, "onResume", clearSecure);
                };
                mod.handleLoadPackage(lpparam);
                break;
            }
            case BUILTIN_ACTIVITY_TRACER: {
                IXposedHookLoadPackage mod = param -> {
                    XposedBridge.log("[builtin:activity_tracer] 已注入，开始追踪页面路由生命周期");
                    XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            if (p.thisObject instanceof Activity) {
                                String actName = p.thisObject.getClass().getName();
                                XposedBridge.log("[ActivityTracer] onResume -> " + actName);
                            }
                        }
                    });
                };
                mod.handleLoadPackage(lpparam);
                break;
            }
            case BUILTIN_XPOSED_SELF_CHECK: {
                IXposedHookLoadPackage mod = param -> {
                    XposedBridge.log("[builtin:xposed_self_check] handleLoadPackage 命中 pkg=" + param.packageName
                            + " cl=" + (param.classLoader != null ? param.classLoader.getClass().getSimpleName() : "null"));
                    XposedHelpers.findAndHookMethod(Activity.class, "onCreate", Bundle.class, new XC_MethodHook() {
                        private boolean notified = false;
                        @Override
                        protected void afterHookedMethod(MethodHookParam p) {
                            if (!notified && p.thisObject instanceof Activity) {
                                notified = true;
                                Activity act = (Activity) p.thisObject;
                                XposedBridge.log("[XposedSelfCheck] XC_MethodHook 回调成功! Activity="
                                        + act.getClass().getSimpleName());
                                try {
                                    VirtualCore vc = VirtualCore.get();
                                    Context toastCtx = vc != null ? vc.getHostContext() : act.getApplicationContext();
                                    Toast.makeText(toastCtx,
                                            "MultiSpace Xposed 模块已生效 (" + act.getClass().getSimpleName() + ")",
                                            Toast.LENGTH_SHORT).show();
                                } catch (Throwable ignored) {}
                            }
                        }
                    });
                };
                mod.handleLoadPackage(lpparam);
                break;
            }
            default:
                XposedBridge.log("未知内置模块: " + modId);
                break;
        }
    }

    private static void loadExternalXposedApk(
            Context shellCtx,
            String modulePkg,
            XC_LoadPackage.LoadPackageParam lpparam
    ) throws Throwable {
        PackageManager pm = shellCtx.getPackageManager();
        ApplicationInfo modAi = pm.getApplicationInfo(modulePkg, PackageManager.GET_META_DATA);
        String apkPath = modAi.sourceDir;
        List<String> entryClasses = readXposedInitClasses(apkPath);
        if (entryClasses.isEmpty()) {
            XposedBridge.log("[外部模块 " + modulePkg + "] 未在 assets/xposed_init 中找到入口类");
            return;
        }

        // Parent is ContainerXposedRuntime's ClassLoader so the module resolves de.robv.android.xposed.*
        PathClassLoader modCl = new PathClassLoader(
                apkPath,
                modAi.nativeLibraryDir,
                ContainerXposedRuntime.class.getClassLoader()
        );

        for (String clsName : entryClasses) {
            try {
                Class<?> modCls = modCl.loadClass(clsName);
                Object inst = modCls.getDeclaredConstructor().newInstance();
                if (inst instanceof IXposedHookLoadPackage) {
                    XposedBridge.log("[外部模块 " + modulePkg + "] 调用 handleLoadPackage -> " + clsName);
                    ((IXposedHookLoadPackage) inst).handleLoadPackage(lpparam);
                } else {
                    XposedBridge.log("[外部模块 " + modulePkg + "] 跳过非 IXposedHookLoadPackage 类: " + clsName);
                }
            } catch (Throwable t) {
                XposedBridge.log("[外部模块 " + modulePkg + "] 执行 " + clsName + " 失败: " + t.getMessage());
            }
        }
    }

    private static List<String> readXposedInitClasses(String apkPath) {
        List<String> out = new ArrayList<>();
        try (ZipFile zf = new ZipFile(apkPath)) {
            ZipEntry entry = zf.getEntry("assets/xposed_init");
            if (entry == null) return out;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(zf.getInputStream(entry), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                        out.add(trimmed);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "readXposedInitClasses failed for " + apkPath, t);
        }
        return out;
    }
}
