package com.multispace.app.data

import android.content.Context
import android.content.Intent
import com.multispace.app.core.HostBridgeClient
import com.multispace.app.core.HostDeviceSnapshot
import com.multispace.protocol.AdBlockProfile
import com.multispace.protocol.CameraProtectProfile
import com.multispace.protocol.CloneConfig
import com.multispace.protocol.DeviceProfile
import com.multispace.protocol.LocationProfile
import com.multispace.protocol.StepProfile
import com.multispace.protocol.WifiProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MultiSpaceRepository(
    private val context: Context,
    private val db: MultiSpaceDatabase
) {
    private val envMutex = Mutex()
    val cloneDao: CloneDao = db.cloneDao()
    val privacyDao: PrivacyDao = db.privacyDao()

    fun observeClones(): Flow<List<CloneInstanceEntity>> = cloneDao.observeAllClones()
    fun observeEnvConfigs(): Flow<List<CloneEnvConfigEntity>> = cloneDao.observeAllEnvConfigs()
    fun observeLockedApps(): Flow<List<LockedAppEntity>> = privacyDao.observeLockedApps()
    fun observeVaultItems(inTrash: Boolean = false): Flow<List<VaultItemEntity>> =
        privacyDao.observeVaultItems(inTrash)
    fun observeNotes(): Flow<List<PrivateNoteEntity>> = privacyDao.observeNotes()

    suspend fun refreshInstalledStates() {
        val pm = context.packageManager
        for (clone in cloneDao.getAllClones()) {
            val installed = runCatching {
                pm.getPackageInfo(clone.clonePackageName, 0)
                true
            }.getOrDefault(false)
            if (installed != clone.isInstalled) {
                cloneDao.setInstalled(clone.clonePackageName, installed)
                // Auto-sync initial environment profile the moment a newly built clone finishes installing
                if (installed) {
                    val savedEnv = cloneDao.getEnvConfig(clone.instanceId)
                    if (savedEnv != null) {
                        runCatching { saveAndSyncEnvConfig(clone.copy(isInstalled = true), savedEnv) }
                    }
                }
            }
        }
    }

    suspend fun saveCloneWithDefaultEnv(entity: CloneInstanceEntity, fineTuneOnHost: Boolean = false) {
        cloneDao.upsertClone(entity)
        if (cloneDao.getEnvConfig(entity.instanceId) == null) {
            val env = if (fineTuneOnHost) {
                HostDeviceSnapshot.buildFineTunedEnv(context, entity.instanceId)
            } else {
                HostDeviceSnapshot.buildMirrorEnv(context, entity.instanceId)
            }
            cloneDao.upsertEnvConfig(env)
        }
    }

    suspend fun onClonePackageInstalled(clonePkg: String) {
        cloneDao.setInstalled(clonePkg, true)
        val clone = cloneDao.findByClonePackage(clonePkg) ?: return
        val savedEnv = cloneDao.getEnvConfig(clone.instanceId) ?: return
        runCatching { saveAndSyncEnvConfig(clone.copy(isInstalled = true), savedEnv) }
    }

    suspend fun saveAndSyncEnvConfig(
        clone: CloneInstanceEntity,
        env: CloneEnvConfigEntity,
        speedMps: Float = 0f,
        bearing: Float = 0f
    ): Result<String> {
        cloneDao.upsertEnvConfig(env.copy(updatedAt = System.currentTimeMillis()))
        val protocolCfg = CloneConfig(
            instanceId = clone.instanceId,
            hostPackage = context.packageName,
            clonePackage = clone.clonePackageName,
            targetPackage = clone.targetPackageName,
            displayName = clone.displayName,
            apkMode = clone.apkMode,
            kernelMode = env.kernelMode,
            location = LocationProfile(
                enabled = env.mockLocationEnabled,
                latWgs84 = env.mockLatWgs84,
                lngWgs84 = env.mockLngWgs84,
                altitude = env.mockAltitude,
                speedMps = speedMps,
                bearing = bearing,
                label = env.mockLocationLabel
            ),
            device = DeviceProfile(
                enabled = env.deviceMockEnabled,
                brand = env.fakeBrand,
                manufacturer = env.fakeManufacturer,
                model = env.fakeModel,
                device = env.fakeDevice,
                product = env.fakeProduct,
                board = env.fakeBoard,
                hardware = env.fakeHardware,
                fingerprint = env.fakeFingerprint,
                display = env.fakeDisplay,
                buildId = env.fakeBuildId,
                buildType = env.fakeBuildType,
                buildTags = env.fakeBuildTags,
                androidRelease = env.fakeAndroidRelease,
                incremental = env.fakeIncremental,
                securityPatch = env.fakeSecurityPatch,
                androidId = env.fakeAndroidId,
                imei = env.fakeImei,
                imei2 = env.fakeImei2,
                serial = env.fakeSerial,
                macAddress = env.fakeMacAddress,
                simOperatorName = env.fakeSimOperator
            ),
            wifi = WifiProfile(
                enabled = env.wifiMockEnabled,
                protectRealWifi = env.wifiProtectEnabled,
                ssid = env.fakeWifiSsid,
                bssid = env.fakeWifiBssid,
                macAddress = env.fakeMacAddress.ifBlank { env.fakeWifiBssid },
                ipAddress = env.fakeWifiIp,
                gateway = env.fakeWifiGateway,
                netmask = env.fakeWifiNetmask,
                dns1 = env.fakeWifiDns
            ),
            cameraProtect = CameraProtectProfile(
                enabled = env.cameraProtectEnabled,
                imageLabel = env.cameraImageLabel,
                imageUpdatedAt = env.updatedAt
            ),
            steps = StepProfile(
                enabled = env.stepMockEnabled,
                mode = env.stepMode,
                targetSteps = env.stepTargetCount,
                multiplier = env.stepMultiplier,
                autoStepsPerMin = env.stepAutoPerMin
            ),
            adBlock = AdBlockProfile(
                enabled = env.adBlockEnabled,
                skipSplashAds = env.adBlockSkipSplash
            ),
            xposedModules = env.xposedModulesCsv
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        )
        // If custom camera protect image is saved on host, also push bytes to clone sandbox
        if (env.cameraProtectEnabled && env.cameraImagePath.isNotBlank()) {
            val imgFile = java.io.File(env.cameraImagePath)
            if (imgFile.isFile) {
                runCatching { HostBridgeClient.pushCameraProtectImage(context, clone.clonePackageName, imgFile) }
            }
        }
        return HostBridgeClient.syncConfig(context, clone.clonePackageName, protocolCfg)
    }

    suspend fun setCloneXposedModule(
        clone: CloneInstanceEntity,
        moduleId: String,
        enabled: Boolean
    ): Result<String> = envMutex.withLock {
        val current = cloneDao.getEnvConfig(clone.instanceId)
            ?: HostDeviceSnapshot.buildMirrorEnv(context, clone.instanceId)
        val set = current.xposedModulesCsv
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        if (enabled) set.add(moduleId) else set.remove(moduleId)
        val updated = current.copy(xposedModulesCsv = set.joinToString(","))
        saveAndSyncEnvConfig(clone, updated)
    }

    suspend fun cleanAllCachesAndBuildJunk(): String {
        var freedBytes = 0L
        val buildDir = java.io.File(context.cacheDir, "clone_build")
        buildDir.listFiles()?.forEach { f ->
            freedBytes += f.length()
            f.deleteRecursively()
        }
        var cleanedClones = 0
        for (c in cloneDao.getAllClones()) {
            if (c.isInstalled) {
                val r = HostBridgeClient.clearData(context, c.clonePackageName, cacheOnly = true)
                if (r.isSuccess) cleanedClones++
            }
        }
        val kb = freedBytes / 1024L
        return "已清理 ${kb}KB 构建缓存，并刷新 $cleanedClones 个分身沙箱缓存"
    }

    suspend fun launchClone(clone: CloneInstanceEntity): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(clone.clonePackageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        cloneDao.markLaunched(clone.instanceId, System.currentTimeMillis())
        return true
    }
}
