package com.multispace.engine.host

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import com.multispace.engine.compat.AndroidVersionCompat
import com.multispace.protocol.ApkMode
import java.io.File
import java.util.zip.ZipFile

/**
 * Virtual PackageManager helper inside a standalone clone shell.
 * Resolves base + split APKs, extracts matching ABI native libraries, enforces Android 14+
 * read-only DCL rules, and parses component declarations for the target package.
 */
class VirtualPackageParser(
    private val context: Context,
    private val envStore: VirtualEnvStore
) {
    companion object {
        private const val TAG = "MS_VPkgParser"
    }

    data class PreparedTargetApp(
        val targetPackage: String,
        val baseApkPath: String,
        val splitApkPaths: Array<String>,
        val nativeLibDir: String,
        val dataDir: String,
        val packageInfo: PackageInfo,
        val launchActivityClass: String?
    )

    @Volatile
    private var prepared: PreparedTargetApp? = null

    fun getPrepared(): PreparedTargetApp? = prepared

    @Suppress("DEPRECATION")
    fun prepareTarget(targetPkg: String, apkMode: ApkMode): PreparedTargetApp {
        prepared?.takeIf { it.targetPackage == targetPkg }?.let { return it }

        val pm = context.packageManager
        val appDir = envStore.targetAppDir(targetPkg)
        val libDir = envStore.targetLibDir(targetPkg)
        val dataDir = envStore.targetDataDir(targetPkg)

        // Locate source APK(s) from either already copied sandbox or system installation
        val installedInfo: ApplicationInfo? = runCatching {
            pm.getApplicationInfo(targetPkg, 0)
        }.getOrNull()

        val baseApkFile: File
        val splitFiles: List<File>
        val effectiveLibSearchPath: String
        val primaryNativeLibDir: String

        if (apkMode == ApkMode.COPY) {
            val copiedBase = File(appDir, "base.apk")
            if (!copiedBase.isFile && installedInfo != null) {
                File(installedInfo.sourceDir).copyTo(copiedBase, overwrite = true)
            }
            require(copiedBase.isFile) { "Target APK missing for COPY mode: $targetPkg" }
            AndroidVersionCompat.enforceReadOnlyForDcl(copiedBase)
            baseApkFile = copiedBase

            val splits = mutableListOf<File>()
            installedInfo?.splitSourceDirs?.forEachIndexed { idx, srcPath ->
                val dst = File(appDir, "split_$idx.apk")
                if (!dst.isFile) {
                    File(srcPath).copyTo(dst, overwrite = true)
                }
                AndroidVersionCompat.enforceReadOnlyForDcl(dst)
                splits.add(dst)
            }
            if (splits.isEmpty()) {
                appDir.listFiles { f -> f.name.startsWith("split_") && f.name.endsWith(".apk") }
                    ?.sortedBy { it.name }
                    ?.forEach {
                        AndroidVersionCompat.enforceReadOnlyForDcl(it)
                        splits.add(it)
                    }
            }
            splitFiles = splits
            extractNativeLibs(listOf(baseApkFile) + splitFiles, libDir)
            primaryNativeLibDir = libDir.absolutePath
            effectiveLibSearchPath = libDir.absolutePath
        } else {
            requireNotNull(installedInfo) {
                "Target app $targetPkg is not installed on host device (REFERENCE mode)."
            }
            baseApkFile = File(installedInfo.sourceDir)
            splitFiles = installedInfo.splitSourceDirs?.map { File(it) } ?: emptyList()

            // Fast-path for REFERENCE mode: reuse Android's already-extracted nativeLibraryDir +
            // APK inline uncompressed .so path (zero-copy, instant cold start, 0MB extra disk).
            val targetAbi = if (android.os.Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
            val sysLibDir = installedInfo.nativeLibraryDir?.takeIf { it.isNotBlank() }
            val sysHasSos = sysLibDir != null && File(sysLibDir).listFiles()?.any { it.name.endsWith(".so") } == true
            val apkLibEntries = (listOf(baseApkFile) + splitFiles).map { "${it.absolutePath}!/lib/$targetAbi" }

            if (sysHasSos) {
                primaryNativeLibDir = sysLibDir!!
                effectiveLibSearchPath = (listOf(sysLibDir) + apkLibEntries).joinToString(File.pathSeparator)
            } else if (hasStoredNativeLibs(listOf(baseApkFile) + splitFiles, targetAbi)) {
                primaryNativeLibDir = sysLibDir ?: libDir.absolutePath
                effectiveLibSearchPath = (listOfNotNull(sysLibDir) + apkLibEntries).joinToString(File.pathSeparator)
            } else {
                extractNativeLibs(listOf(baseApkFile) + splitFiles, libDir)
                primaryNativeLibDir = libDir.absolutePath
                effectiveLibSearchPath = (listOf(libDir.absolutePath) + listOfNotNull(sysLibDir) + apkLibEntries)
                    .distinct()
                    .joinToString(File.pathSeparator)
            }
        }

        val flags = PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or
            PackageManager.GET_META_DATA or
            PackageManager.GET_PERMISSIONS

        // Fast-path: in REFERENCE mode read cached PackageInfo directly from PMS (~2ms vs ~20s ZIP parse)
        val pkgInfo = if (apkMode == ApkMode.REFERENCE && installedInfo != null) {
            runCatching { pm.getPackageInfo(targetPkg, flags) }.getOrNull()
                ?: pm.getPackageArchiveInfo(baseApkFile.absolutePath, flags)
        } else {
            pm.getPackageArchiveInfo(baseApkFile.absolutePath, flags)
                ?: installedInfo?.let { pm.getPackageInfo(targetPkg, flags) }
        } ?: error("Unable to parse PackageInfo for $targetPkg")

        // Preserve original installed package signing metadata so standard SDKs inspecting PackageInfo do not NPE
        runCatching {
            val sigFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val sigPkg = pm.getPackageInfo(targetPkg, sigFlag)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && sigPkg.signingInfo != null) {
                pkgInfo.signingInfo = sigPkg.signingInfo
            }
            if (sigPkg.signatures != null) {
                pkgInfo.signatures = sigPkg.signatures
            }
        }

        // Patch ApplicationInfo to point cleanly to our sandbox directories & splits
        val ai = ApplicationInfo(pkgInfo.applicationInfo ?: ApplicationInfo())
        ai.packageName = targetPkg
        ai.processName = targetPkg
        ai.sourceDir = baseApkFile.absolutePath
        ai.publicSourceDir = baseApkFile.absolutePath
        if (splitFiles.isNotEmpty()) {
            val splitPaths = splitFiles.map { it.absolutePath }.toTypedArray()
            ai.splitSourceDirs = splitPaths
            ai.splitPublicSourceDirs = splitPaths
        }
        ai.nativeLibraryDir = primaryNativeLibDir
        ai.dataDir = dataDir.absolutePath
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            ai.deviceProtectedDataDir = dataDir.absolutePath
        }
        ai.uid = android.os.Process.myUid()
        pkgInfo.applicationInfo = ai

        // Normalize component applicationInfo references
        pkgInfo.activities?.forEach { it.applicationInfo = ai }
        pkgInfo.services?.forEach { it.applicationInfo = ai }
        pkgInfo.receivers?.forEach { it.applicationInfo = ai }
        pkgInfo.providers?.forEach { it.applicationInfo = ai }

        val launchClass = resolveMainLauncherClass(pm, targetPkg, pkgInfo)

        val result = PreparedTargetApp(
            targetPackage = targetPkg,
            baseApkPath = baseApkFile.absolutePath,
            splitApkPaths = splitFiles.map { it.absolutePath }.toTypedArray(),
            nativeLibDir = effectiveLibSearchPath,
            dataDir = dataDir.absolutePath,
            packageInfo = pkgInfo,
            launchActivityClass = launchClass
        )
        prepared = result
        Log.i(TAG, "Prepared target=$targetPkg splits=${splitFiles.size} launcher=$launchClass")
        return result
    }

    fun findActivityInfo(className: String?): ActivityInfo? {
        if (className == null) return null
        return prepared?.packageInfo?.activities?.firstOrNull {
            it.name == className || it.targetActivity == className
        }
    }

    fun findServiceInfo(className: String?): ServiceInfo? {
        if (className == null) return null
        return prepared?.packageInfo?.services?.firstOrNull { it.name == className }
    }

    fun findReceiverInfo(className: String?): ActivityInfo? {
        if (className == null) return null
        return prepared?.packageInfo?.receivers?.firstOrNull { it.name == className }
    }

    fun findProviderInfo(className: String?): ProviderInfo? {
        if (className == null) return null
        return prepared?.packageInfo?.providers?.firstOrNull { it.name == className }
    }

    fun findProviderByAuthority(authority: String?): ProviderInfo? {
        if (authority == null) return null
        return prepared?.packageInfo?.providers?.firstOrNull { p ->
            p.authority?.split(';')?.any { it == authority } == true
        }
    }

    fun resolveServiceIntent(intent: Intent): ResolveInfo? {
        val target = prepared ?: return null
        val cn = intent.component
        if (cn != null) {
            if (cn.packageName != target.targetPackage) return null
            val si = findServiceInfo(cn.className) ?: return null
            return ResolveInfo().apply {
                serviceInfo = si
                match = 0x100000
            }
        }
        if (intent.`package` == target.targetPackage) {
            val action = intent.action
            val matched = if (!action.isNullOrBlank()) {
                target.packageInfo.services?.firstOrNull { it.name.endsWith(action.substringAfterLast('.')) }
                    ?: target.packageInfo.services?.firstOrNull()
            } else {
                target.packageInfo.services?.firstOrNull()
            } ?: return null
            return ResolveInfo().apply {
                serviceInfo = matched
                match = 0x100000
            }
        }
        return null
    }

    fun resolveActivityIntent(intent: Intent): ResolveInfo? {
        val target = prepared ?: return null
        val cn = intent.component
        val actInfo = if (cn != null && cn.packageName == target.targetPackage) {
            findActivityInfo(cn.className)
        } else if (intent.action == Intent.ACTION_MAIN &&
            (intent.`package` == null || intent.`package` == target.targetPackage)
        ) {
            findActivityInfo(target.launchActivityClass)
        } else if (cn == null && intent.`package` == target.targetPackage) {
            val action = intent.action
            if (!action.isNullOrBlank()) {
                // Check host PMS resolution against the installed base APK for implicit intent-filters
                val hostResolved = runCatching {
                    @Suppress("DEPRECATION")
                    context.packageManager.resolveActivity(intent, 0)?.activityInfo?.name
                }.getOrNull()
                findActivityInfo(hostResolved) ?: findActivityInfo(target.launchActivityClass)
            } else {
                findActivityInfo(target.launchActivityClass)
            }
        } else {
            null
        } ?: return null

        return ResolveInfo().apply {
            activityInfo = actInfo
            match = 0x100000
        }
    }

    fun queryActivityIntents(intent: Intent): List<ResolveInfo> {
        val single = resolveActivityIntent(intent) ?: return emptyList()
        return listOf(single)
    }

    fun queryServiceIntents(intent: Intent): List<ResolveInfo> {
        val single = resolveServiceIntent(intent) ?: return emptyList()
        return listOf(single)
    }

    private fun resolveMainLauncherClass(
        pm: PackageManager,
        targetPkg: String,
        pkgInfo: PackageInfo
    ): String? {
        val launchIntent = pm.getLaunchIntentForPackage(targetPkg)
        launchIntent?.component?.className?.let { return it }
        return pkgInfo.activities?.firstOrNull()?.name
    }

    private fun hasStoredNativeLibs(apks: List<File>, targetAbi: String): Boolean {
        val prefix = "lib/$targetAbi/"
        for (apk in apks) {
            if (!apk.isFile) continue
            val found = runCatching {
                ZipFile(apk).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        if (!e.isDirectory && e.name.startsWith(prefix) && e.name.endsWith(".so")) {
                            return@use e.method == java.util.zip.ZipEntry.STORED
                        }
                    }
                    true // Pure Java/Kotlin APK (no .so to extract!)
                }
            }.getOrDefault(false)
            if (!found) return false
        }
        return true
    }

    private fun extractNativeLibs(apks: List<File>, destLibDir: File) {
        val targetAbi = if (android.os.Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
        val prefix = "lib/$targetAbi/"
        destLibDir.mkdirs()

        for (apk in apks) {
            if (!apk.isFile) continue
            runCatching {
                ZipFile(apk).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.isDirectory && entry.name.startsWith(prefix) && entry.name.endsWith(".so")) {
                            val soName = entry.name.substringAfterLast('/')
                            val outFile = File(destLibDir, soName)
                            if (!outFile.isFile || outFile.length() != entry.size) {
                                zf.getInputStream(entry).use { input ->
                                    java.io.BufferedOutputStream(outFile.outputStream(), 65536).use { out ->
                                        input.copyTo(out, 65536)
                                    }
                                }
                                outFile.setReadable(true, false)
                                outFile.setExecutable(true, false)
                            }
                        }
                    }
                }
            }.onFailure {
                Log.w(TAG, "Failed extracting native libs from ${apk.name}", it)
            }
        }
    }
}
