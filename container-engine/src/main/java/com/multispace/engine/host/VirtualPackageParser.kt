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

    private val extraActivities = java.util.concurrent.ConcurrentHashMap<String, ActivityInfo>()
    private val extraServices = java.util.concurrent.ConcurrentHashMap<String, ServiceInfo>()
    private val extraReceivers = java.util.concurrent.ConcurrentHashMap<String, ActivityInfo>()
    private val extraProviders = java.util.concurrent.ConcurrentHashMap<String, ProviderInfo>()
    private val extraProvidersByAuth = java.util.concurrent.ConcurrentHashMap<String, ProviderInfo>()
    private val inPmFallback = ThreadLocal<Boolean>()

    private inline fun <T> withPmFallback(block: () -> T?): T? {
        if (inPmFallback.get() == true) return null
        inPmFallback.set(true)
        return try {
            block()
        } finally {
            inPmFallback.set(false)
        }
    }

    fun getPrepared(): PreparedTargetApp? = prepared

    @Suppress("DEPRECATION")
    fun prepareTarget(targetPkg: String, apkMode: ApkMode): PreparedTargetApp {
        prepared?.takeIf { it.targetPackage == targetPkg }?.let { return it }

        val pm = context.packageManager
        val appDir = envStore.targetAppDir(targetPkg)
        val libDir = envStore.targetLibDir(targetPkg)
        val dataDir = envStore.targetDataDir(targetPkg)

        // Locate source APK(s) + sharedLibraryFiles (org.apache.http.legacy, androidx.window.extensions, OEM libs)
        val installedInfo: ApplicationInfo? = runCatching {
            pm.getApplicationInfo(
                targetPkg,
                PackageManager.GET_META_DATA or PackageManager.GET_SHARED_LIBRARY_FILES
            )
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

        // Split PackageInfo queries per component category to avoid Android's 1MB Binder
        // TransactionTooLargeException ("Package manager has died") on large commercial apps.
        val pkgInfo = if (apkMode == ApkMode.REFERENCE && installedInfo != null) {
            fetchSplitPackageInfo(pm, targetPkg)
                ?: pm.getPackageArchiveInfo(
                    baseApkFile.absolutePath,
                    PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                        PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
                        PackageManager.GET_META_DATA or PackageManager.GET_PERMISSIONS
                )
        } else {
            val allFlags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or
                PackageManager.GET_META_DATA or PackageManager.GET_PERMISSIONS
            pm.getPackageArchiveInfo(baseApkFile.absolutePath, allFlags)
                ?: installedInfo?.let { fetchSplitPackageInfo(pm, targetPkg) }
        } ?: error("Unable to parse PackageInfo for $targetPkg")

        // Preserve BOTH signingInfo (API 28+) AND legacy PackageInfo.signatures[]!
        // Many commercial SDKs & native JNI packers read PackageInfo.signatures[0] directly;
        // requesting only GET_SIGNING_CERTIFICATES leaves signatures == null and causes fatal JNI aborts!
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val sigInfoPkg = runCatching {
                    pm.getPackageInfo(targetPkg, PackageManager.GET_SIGNING_CERTIFICATES)
                }.getOrNull()
                if (sigInfoPkg?.signingInfo != null) {
                    pkgInfo.signingInfo = sigInfoPkg.signingInfo
                }
            }
            val legacySigPkg = runCatching {
                pm.getPackageInfo(targetPkg, PackageManager.GET_SIGNATURES)
            }.getOrNull()
            if (legacySigPkg?.signatures != null && legacySigPkg.signatures.isNotEmpty()) {
                pkgInfo.signatures = legacySigPkg.signatures
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && pkgInfo.signingInfo != null) {
                pkgInfo.signatures = pkgInfo.signingInfo.apkContentsSigners
                    ?: pkgInfo.signingInfo.signingCertificateHistory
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
        if ((ai.sharedLibraryFiles == null || ai.sharedLibraryFiles.isEmpty()) && installedInfo?.sharedLibraryFiles != null) {
            ai.sharedLibraryFiles = installedInfo.sharedLibraryFiles
        }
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
        extraActivities[className]?.let { return it }
        val cached = prepared?.packageInfo?.activities?.firstOrNull {
            it.name == className || it.targetActivity == className
        }
        if (cached != null) return cached
        // On-demand single-component Binder fallback for giant apps (2000+ Activities) where
        // GET_ACTIVITIES exceeds Android's 1MB Binder TransactionTooLargeException limit.
        val p = prepared ?: return null
        return withPmFallback {
            runCatching {
                val ai = context.packageManager.getActivityInfo(
                    android.content.ComponentName(p.targetPackage, className),
                    PackageManager.GET_META_DATA
                )
                ai.applicationInfo = p.packageInfo.applicationInfo
                extraActivities[className] = ai
                ai
            }.getOrNull()
        }
    }

    fun findServiceInfo(className: String?): ServiceInfo? {
        if (className == null) return null
        extraServices[className]?.let { return it }
        val cached = prepared?.packageInfo?.services?.firstOrNull { it.name == className }
        if (cached != null) return cached
        val p = prepared ?: return null
        return withPmFallback {
            runCatching {
                val si = context.packageManager.getServiceInfo(
                    android.content.ComponentName(p.targetPackage, className),
                    0
                )
                si.applicationInfo = p.packageInfo.applicationInfo
                extraServices[className] = si
                si
            }.getOrNull()
        }
    }

    fun findReceiverInfo(className: String?): ActivityInfo? {
        if (className == null) return null
        extraReceivers[className]?.let { return it }
        val cached = prepared?.packageInfo?.receivers?.firstOrNull { it.name == className }
        if (cached != null) return cached
        val p = prepared ?: return null
        return withPmFallback {
            runCatching {
                val ri = context.packageManager.getReceiverInfo(
                    android.content.ComponentName(p.targetPackage, className),
                    0
                )
                ri.applicationInfo = p.packageInfo.applicationInfo
                extraReceivers[className] = ri
                ri
            }.getOrNull()
        }
    }

    fun findProviderInfo(className: String?): ProviderInfo? {
        if (className == null) return null
        extraProviders[className]?.let { return it }
        val cached = prepared?.packageInfo?.providers?.firstOrNull { it.name == className }
        if (cached != null) return cached
        val p = prepared ?: return null
        return withPmFallback {
            runCatching {
                val pi = context.packageManager.getProviderInfo(
                    android.content.ComponentName(p.targetPackage, className),
                    PackageManager.GET_META_DATA
                )
                pi.applicationInfo = p.packageInfo.applicationInfo
                extraProviders[className] = pi
                pi
            }.getOrNull()
        }
    }

    fun findProviderByAuthority(authority: String?): ProviderInfo? {
        if (authority == null) return null
        extraProvidersByAuth[authority]?.let { return it }
        val cached = prepared?.packageInfo?.providers?.firstOrNull { p ->
            p.authority?.split(';')?.any { it == authority } == true
        }
        if (cached != null) return cached
        val p = prepared ?: return null
        return withPmFallback {
            runCatching {
                val resolved = context.packageManager.resolveContentProvider(authority, PackageManager.GET_META_DATA)
                if (resolved != null && resolved.packageName == p.targetPackage) {
                    resolved.applicationInfo = p.packageInfo.applicationInfo
                    extraProvidersByAuth[authority] = resolved
                    resolved
                } else null
            }.getOrNull()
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
        } else if (cn == null && (intent.`package` == null || intent.`package` == target.targetPackage)) {
            val hasFilterSignal = !intent.action.isNullOrBlank() || intent.data != null
            if (hasFilterSignal) {
                // Check host PMS resolution against the installed base APK for implicit & deep-link intents
                val hostResolved = withPmFallback {
                    runCatching {
                        @Suppress("DEPRECATION")
                        context.packageManager.resolveActivity(intent, 0)?.activityInfo
                    }.getOrNull()
                }
                if (hostResolved != null && hostResolved.packageName == target.targetPackage) {
                    findActivityInfo(hostResolved.name) ?: hostResolved.apply {
                        applicationInfo = target.packageInfo.applicationInfo
                    }
                } else if (intent.`package` == target.targetPackage) {
                    findActivityInfo(target.launchActivityClass)
                } else {
                    null
                }
            } else if (intent.`package` == target.targetPackage) {
                findActivityInfo(target.launchActivityClass)
            } else {
                null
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

    @Suppress("DEPRECATION")
    private fun fetchSplitPackageInfo(pm: PackageManager, targetPkg: String): PackageInfo? {
        val base = runCatching { pm.getPackageInfo(targetPkg, PackageManager.GET_META_DATA) }.getOrNull()
            ?: return null
        runCatching {
            val appInfoMeta = pm.getApplicationInfo(
                targetPkg,
                PackageManager.GET_META_DATA or PackageManager.GET_SHARED_LIBRARY_FILES
            )
            base.applicationInfo = appInfoMeta
        }
        runCatching { base.activities = pm.getPackageInfo(targetPkg, PackageManager.GET_ACTIVITIES).activities }
        runCatching { base.services = pm.getPackageInfo(targetPkg, PackageManager.GET_SERVICES).services }
        runCatching { base.receivers = pm.getPackageInfo(targetPkg, PackageManager.GET_RECEIVERS).receivers }
        runCatching {
            base.providers = pm.getPackageInfo(
                targetPkg,
                PackageManager.GET_PROVIDERS or PackageManager.GET_META_DATA
            ).providers
        }
        runCatching {
            val permPkg = pm.getPackageInfo(targetPkg, PackageManager.GET_PERMISSIONS)
            base.requestedPermissions = permPkg.requestedPermissions
            base.requestedPermissionsFlags = permPkg.requestedPermissionsFlags
            base.permissions = permPkg.permissions
        }
        return base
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
