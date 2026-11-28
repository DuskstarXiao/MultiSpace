package com.multispace.engine.host

import android.content.Context
import android.os.Environment
import com.multispace.protocol.CloneConfig
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Manages a standalone clone shell's private sandbox directory layout,
 * persistent `instance_profile.json`, data size accounting, and ZIP backup/restore.
 */
class VirtualEnvStore(private val context: Context) {

    val rootDir: File get() = context.filesDir.parentFile ?: context.filesDir
    val configDir: File get() = File(rootDir, "ms_config").apply { mkdirs() }
    val configFile: File get() = File(configDir, "instance_profile.json")
    val cameraProtectImageFile: File get() = File(configDir, "camera_protect.jpg")
    val fakeWlanMacFile: File get() = File(configDir, "fake_wlan0_addr")
    val lastCrashFile: File get() = File(configDir, "last_crash.txt")
    private val statsFile: File get() = File(configDir, "runtime_stats.properties")

    @Volatile
    private var cachedConfig: CloneConfig? = null

    @Volatile
    private var cachedConfigMtime: Long = -1L

    @Volatile
    private var lastStatCheckMs: Long = 0L

    fun virtualRoot(targetPkg: String): File =
        File(rootDir, "virtual/$targetPkg").apply { mkdirs() }

    fun targetAppDir(targetPkg: String): File =
        File(virtualRoot(targetPkg), "app").apply { mkdirs() }

    fun targetLibDir(targetPkg: String): File =
        File(virtualRoot(targetPkg), "lib").apply { mkdirs() }

    fun targetOatDir(targetPkg: String): File =
        File(virtualRoot(targetPkg), "oat").apply { mkdirs() }

    fun targetDataDir(targetPkg: String): File =
        File(virtualRoot(targetPkg), "data").apply {
            mkdirs()
            File(this, "files").mkdirs()
            File(this, "cache").mkdirs()
            File(this, "code_cache").mkdirs()
            File(this, "databases").mkdirs()
            File(this, "shared_prefs").mkdirs()
            File(this, "no_backup").mkdirs()
        }

    fun targetExternalDir(targetPkg: String): File =
        File(rootDir, "external/$targetPkg").apply { mkdirs() }

    fun targetExternalObbDir(targetPkg: String): File =
        File(rootDir, "external_obb/$targetPkg").apply { mkdirs() }

    fun targetExternalMediaDir(targetPkg: String): File =
        File(rootDir, "external_media/$targetPkg").apply { mkdirs() }

    @JvmOverloads
    fun loadConfig(fallback: CloneConfig? = null): CloneConfig {
        val now = android.os.SystemClock.elapsedRealtime()
        val cached = cachedConfig
        if (cached != null) {
            // Re-check config file mtime across processes (:p0..:p9) every 400ms so hot location/device
            // updates written by ShellBridgeProvider in the main process take effect immediately even if
            // OEM background policies delay or drop cross-process broadcasts.
            if (now - lastStatCheckMs < 400L) {
                return cached
            }
            lastStatCheckMs = now
            val currentMtime = if (configFile.isFile) configFile.lastModified() else -1L
            if (currentMtime == cachedConfigMtime) {
                return cached
            }
        }
        val mtime = if (configFile.isFile) configFile.lastModified() else -1L
        val loaded = if (configFile.isFile) {
            runCatching { CloneConfig.fromJson(configFile.readText(Charsets.UTF_8)) }.getOrNull()
        } else null
        val effective = loaded ?: fallback ?: CloneConfig(clonePackage = context.packageName)
        cachedConfig = effective
        cachedConfigMtime = mtime
        lastStatCheckMs = now
        return effective
    }

    fun reloadFromDisk(): CloneConfig {
        cachedConfig = null
        cachedConfigMtime = -1L
        lastStatCheckMs = 0L
        return loadConfig()
    }

    fun saveConfig(config: CloneConfig) {
        val updated = config.copy(updatedAt = System.currentTimeMillis())
        configFile.parentFile?.mkdirs()
        val payload = updated.toJson().toByteArray(Charsets.UTF_8)
        val tmpFile = File(configDir, "${configFile.name}.tmp")
        java.io.FileOutputStream(tmpFile).use { fos ->
            fos.write(payload)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (!tmpFile.renameTo(configFile)) {
            configFile.writeBytes(payload)
            tmpFile.delete()
        }
        cachedConfig = updated
        cachedConfigMtime = if (configFile.isFile) configFile.lastModified() else System.currentTimeMillis()
        lastStatCheckMs = android.os.SystemClock.elapsedRealtime()
    }

    fun computeDataSizeBytes(targetPkg: String): Long {
        return dirSize(targetDataDir(targetPkg)) +
            dirSize(targetExternalDir(targetPkg)) +
            dirSize(targetExternalObbDir(targetPkg)) +
            dirSize(targetExternalMediaDir(targetPkg))
    }

    fun clearTargetData(targetPkg: String, cacheOnly: Boolean) {
        if (cacheOnly) {
            deleteChildren(File(targetDataDir(targetPkg), "cache"))
            deleteChildren(File(targetDataDir(targetPkg), "code_cache"))
        } else {
            deleteChildren(targetDataDir(targetPkg))
            deleteChildren(targetExternalDir(targetPkg))
            deleteChildren(targetExternalObbDir(targetPkg))
            deleteChildren(targetExternalMediaDir(targetPkg))
            // Recreate standard directories
            targetDataDir(targetPkg)
            targetExternalDir(targetPkg)
            targetExternalObbDir(targetPkg)
            targetExternalMediaDir(targetPkg)
        }
    }

    fun exportBackupZip(targetPkg: String, out: OutputStream) {
        val internalRoot = targetDataDir(targetPkg)
        val externalRoot = targetExternalDir(targetPkg)
        ZipOutputStream(out).use { zos ->
            zipDir(zos, internalRoot, "data/")
            zipDir(zos, externalRoot, "external/")
            if (configFile.isFile) {
                zos.putNextEntry(ZipEntry("config/instance_profile.json"))
                configFile.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    fun importBackupZip(targetPkg: String, input: InputStream) {
        clearTargetData(targetPkg, cacheOnly = false)
        val internalRoot = targetDataDir(targetPkg)
        val externalRoot = targetExternalDir(targetPkg)
        val internalCanon = internalRoot.canonicalPath + File.separator
        val externalCanon = externalRoot.canonicalPath + File.separator
        val configCanon = configFile.canonicalPath
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                val pair: Pair<File, String>? = when {
                    name.startsWith("data/") -> File(internalRoot, name.removePrefix("data/")) to internalCanon
                    name.startsWith("external/") -> File(externalRoot, name.removePrefix("external/")) to externalCanon
                    name == "config/instance_profile.json" -> configFile to configCanon
                    else -> null
                }
                if (pair != null) {
                    val (dest, allowedPrefix) = pair
                    val destCanon = dest.canonicalPath
                    val safe = if (allowedPrefix == configCanon) {
                        destCanon == configCanon
                    } else {
                        destCanon.startsWith(allowedPrefix)
                    }
                    if (safe) {
                        if (entry.isDirectory) {
                            dest.mkdirs()
                        } else {
                            dest.parentFile?.mkdirs()
                            dest.outputStream().use { zis.copyTo(it) }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        reloadFromDisk()
    }

    fun saveCameraProtectImage(input: InputStream) {
        configDir.mkdirs()
        val tmp = File(configDir, "camera_protect.jpg.tmp")
        tmp.outputStream().use { out -> input.copyTo(out) }
        if (!tmp.renameTo(cameraProtectImageFile)) {
            cameraProtectImageFile.writeBytes(tmp.readBytes())
            tmp.delete()
        }
    }

    fun saveLastCrash(report: String) {
        runCatching {
            configDir.mkdirs()
            lastCrashFile.writeText(report.take(16_384), Charsets.UTF_8)
        }
    }

    fun readLastCrash(): String {
        return runCatching {
            if (lastCrashFile.isFile) lastCrashFile.readText(Charsets.UTF_8) else ""
        }.getOrDefault("")
    }

    fun clearLastCrash() {
        runCatching { if (lastCrashFile.isFile) lastCrashFile.delete() }
    }

    fun writeFakeWlanMac(mac: String) {
        if (mac.isBlank()) return
        runCatching {
            configDir.mkdirs()
            fakeWlanMacFile.writeText(mac.trim() + "\n", Charsets.UTF_8)
        }
    }

    @Synchronized
    fun incrementStat(key: String, delta: Int = 1): Int {
        val props = java.util.Properties()
        if (statsFile.isFile) {
            runCatching { statsFile.inputStream().use { props.load(it) } }
        }
        val next = (props.getProperty(key)?.toIntOrNull() ?: 0) + delta
        props.setProperty(key, next.toString())
        runCatching { statsFile.outputStream().use { props.store(it, null) } }
        return next
    }

    @Synchronized
    fun setStat(key: String, value: Int) {
        val props = java.util.Properties()
        if (statsFile.isFile) {
            runCatching { statsFile.inputStream().use { props.load(it) } }
        }
        props.setProperty(key, value.toString())
        runCatching { statsFile.outputStream().use { props.store(it, null) } }
    }

    @Synchronized
    fun getStat(key: String): Int {
        if (!statsFile.isFile) return 0
        val props = java.util.Properties()
        runCatching { statsFile.inputStream().use { props.load(it) } }
        return props.getProperty(key)?.toIntOrNull() ?: 0
    }

    fun buildRedirectRules(targetPkg: String): List<Pair<String, String>> {
        val dataDst = targetDataDir(targetPkg).absolutePath
        val extDst = targetExternalDir(targetPkg).absolutePath
        val obbDst = targetExternalObbDir(targetPkg).absolutePath
        val mediaDst = targetExternalMediaDir(targetPkg).absolutePath
        val extStorage = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
        val userId = android.os.Process.myUid() / 100000
        val list = mutableListOf(
            "/data/data/$targetPkg" to dataDst,
            "/data/user/0/$targetPkg" to dataDst,
            "/data/user_de/0/$targetPkg" to dataDst,
            "/sdcard/Android/data/$targetPkg" to extDst,
            "$extStorage/Android/data/$targetPkg" to extDst,
            "/sdcard/Android/obb/$targetPkg" to obbDst,
            "$extStorage/Android/obb/$targetPkg" to obbDst,
            "/sdcard/Android/media/$targetPkg" to mediaDst,
            "$extStorage/Android/media/$targetPkg" to mediaDst
        )
        if (userId > 0) {
            list.add("/data/user/$userId/$targetPkg" to dataDst)
            list.add("/data/user_de/$userId/$targetPkg" to dataDst)
        }
        val cfg = loadConfig()
        val mac = cfg.device.macAddress.ifBlank { cfg.wifi.macAddress.ifBlank { cfg.wifi.bssid } }
        if ((cfg.device.enabled || cfg.wifi.enabled) && mac.isNotBlank()) {
            writeFakeWlanMac(mac)
            list.add("/sys/class/net/wlan0/address" to fakeWlanMacFile.absolutePath)
        }
        return list
    }

    private fun zipDir(zos: ZipOutputStream, dir: File, prefix: String) {
        val files = dir.listFiles() ?: return
        for (f in files) {
            val entryName = prefix + f.name
            if (f.isDirectory) {
                zipDir(zos, f, "$entryName/")
            } else {
                zos.putNextEntry(ZipEntry(entryName))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    private fun dirSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    private fun deleteChildren(dir: File) {
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) child.deleteRecursively() else child.delete()
        }
    }
}
