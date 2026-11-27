package com.multispace.app.core

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import com.multispace.repackager.AbiSplitAnalyzer
import java.io.File

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val isSystemApp: Boolean,
    val sourceApkPath: String,
    val splitApkPaths: List<String>,
    val abiReport: AbiSplitAnalyzer.ApkAbiReport,
    val icon: Drawable
)

/**
 * Scans launchable apps on the device and runs AbiSplitAnalyzer to determine
 * arm64-v8a / armeabi-v7a compatibility and Split APK structure.
 */
object AppScanner {

    fun scanLaunchableApps(
        context: Context,
        includeSystemApps: Boolean = false
    ): List<InstalledAppInfo> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
        val deviceAbis = Build.SUPPORTED_ABIS.toList()
        val seen = HashSet<String>()
        val results = mutableListOf<InstalledAppInfo>()

        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (!seen.add(pkg)) continue
            // Skip MultiSpace host itself and our own generated clone packages
            if (pkg == context.packageName || pkg.startsWith("com.ms.c.")) continue

            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
            val isSys = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSys && !includeSystemApps) continue

            val pkgInfo = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()
            val splits = appInfo.splitSourceDirs?.toList() ?: emptyList()
            val abiReport = AbiSplitAnalyzer.analyze(
                baseApk = File(appInfo.sourceDir),
                splitApks = splits.map { File(it) },
                deviceSupportedAbis = deviceAbis
            )

            results.add(
                InstalledAppInfo(
                    packageName = pkg,
                    label = appInfo.loadLabel(pm).toString(),
                    versionName = pkgInfo?.versionName ?: "1.0",
                    isSystemApp = isSys,
                    sourceApkPath = appInfo.sourceDir,
                    splitApkPaths = splits,
                    abiReport = abiReport,
                    icon = appInfo.loadIcon(pm)
                )
            )
        }

        // Put our self-written verification target app at the very top for quick testing!
        return results.sortedWith(
            compareByDescending<InstalledAppInfo> { it.packageName == "com.multispace.targettest" }
                .thenBy { it.label.lowercase() }
        )
    }
}
