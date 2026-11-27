package com.multispace.app.core

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile

data class XposedModuleInfo(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val isBuiltIn: Boolean,
    val entryClasses: List<String> = emptyList(),
    val icon: Drawable? = null
)

/**
 * Discovers installed third-party Xposed module APKs (xposedmodule=true + assets/xposed_init)
 * and provides built-in ready-to-use sandbox modules for MultiSpace containers.
 */
object XposedModuleScanner {

    fun builtInModules(): List<XposedModuleInfo> = listOf(
        XposedModuleInfo(
            id = "builtin:disable_flag_secure",
            name = "解除禁止截屏 (FLAG_SECURE)",
            description = "自动清除分身内页面窗口的 FLAG_SECURE 标志，支持正常截屏与录屏。",
            version = "内置 v1.0",
            isBuiltIn = true,
            entryClasses = listOf("com.multispace.engine.xposed.DisableFlagSecureHook")
        ),
        XposedModuleInfo(
            id = "builtin:activity_tracer",
            name = "页面路由与生命周期追踪",
            description = "通过标准 XC_MethodHook 监听 Activity.onResume，实时记录页面类名到模块日志。",
            version = "内置 v1.0",
            isBuiltIn = true,
            entryClasses = listOf("com.multispace.engine.xposed.ActivityTracerHook")
        ),
        XposedModuleInfo(
            id = "builtin:xposed_self_check",
            name = "Xposed 注入自检与提示",
            description = "验证 IXposedHookLoadPackage 与 XC_MethodHook 在分身内的完整加载链路并弹出提示。",
            version = "内置 v1.0",
            isBuiltIn = true,
            entryClasses = listOf("com.multispace.engine.xposed.XposedSelfCheckHook")
        )
    )

    @Suppress("DEPRECATION")
    fun scanInstalledExternalModules(context: Context): List<XposedModuleInfo> {
        val pm = context.packageManager
        val out = mutableListOf<XposedModuleInfo>()
        val packages = runCatching {
            pm.getInstalledPackages(PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())

        for (pkg in packages) {
            val ai = pkg.applicationInfo ?: continue
            val meta = ai.metaData ?: continue
            val isMod = meta.getBoolean("xposedmodule", false) ||
                meta.getString("xposedmodule").equals("true", ignoreCase = true)
            if (!isMod) continue

            val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(pkg.packageName)
            val desc = meta.getString("xposeddescription")
                ?: meta.getInt("xposeddescription", 0).takeIf { it != 0 }?.let { resId ->
                    runCatching { pm.getResourcesForApplication(ai).getString(resId) }.getOrNull()
                }
                ?: "外部标准 Xposed 模块 (${pkg.packageName})"
            val icon = runCatching { pm.getApplicationIcon(ai) }.getOrNull()
            val entries = readXposedInit(ai.sourceDir)
            out.add(
                XposedModuleInfo(
                    id = pkg.packageName,
                    name = label,
                    description = desc,
                    version = pkg.versionName ?: "1.0",
                    isBuiltIn = false,
                    entryClasses = entries,
                    icon = icon
                )
            )
        }
        return out.sortedBy { it.name.lowercase() }
    }

    private fun readXposedInit(apkPath: String?): List<String> {
        if (apkPath.isNullOrBlank()) return emptyList()
        return runCatching {
            ZipFile(apkPath).use { zf ->
                val e = zf.getEntry("assets/xposed_init") ?: return@use emptyList()
                BufferedReader(InputStreamReader(zf.getInputStream(e), StandardCharsets.UTF_8)).useLines { seq ->
                    seq.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
                }
            }
        }.getOrDefault(emptyList())
    }
}
