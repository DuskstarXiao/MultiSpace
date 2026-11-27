package com.multispace.app.ui

import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.multispace.app.MultiSpaceApplication
import com.multispace.app.core.AppScanner
import com.multispace.app.core.CloneFactory
import com.multispace.app.core.HostBridgeClient
import com.multispace.app.core.HostDeviceSnapshot
import com.multispace.app.core.InstalledAppInfo
import com.multispace.app.data.CloneEnvConfigEntity
import com.multispace.app.data.CloneInstanceEntity
import com.multispace.app.data.LockedAppEntity
import com.multispace.app.data.VaultItemEntity
import com.multispace.app.features.AppLockPreferences
import com.multispace.app.features.AppLockService
import com.multispace.app.features.CamouflageManager
import com.multispace.app.features.CamouflageMode
import com.multispace.app.features.VaultCryptoManager
import com.multispace.protocol.ApkMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

data class CreationProgressState(
    val active: Boolean = false,
    val percent: Int = 0,
    val stage: String = ""
)

class MultiSpaceViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<Application>()
    private val repo = MultiSpaceApplication.instance.repository

    val clones: StateFlow<List<CloneInstanceEntity>> = repo.observeClones()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val envConfigs: StateFlow<List<CloneEnvConfigEntity>> = repo.observeEnvConfigs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val lockedApps: StateFlow<List<LockedAppEntity>> = repo.observeLockedApps()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vaultItems: StateFlow<List<VaultItemEntity>> = repo.observeVaultItems(inTrash = false)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps

    private val _scanningApps = MutableStateFlow(false)
    val scanningApps: StateFlow<Boolean> = _scanningApps

    private val _creationProgress = MutableStateFlow(CreationProgressState())
    val creationProgress: StateFlow<CreationProgressState> = _creationProgress

    private val _runtimeStatuses = MutableStateFlow<Map<String, HostBridgeClient.CloneRuntimeStatus>>(emptyMap())
    val runtimeStatuses: StateFlow<Map<String, HostBridgeClient.CloneRuntimeStatus>> = _runtimeStatuses

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage

    private val _appLockEnabled = MutableStateFlow(AppLockPreferences.isEnabled(ctx))
    val appLockEnabled: StateFlow<Boolean> = _appLockEnabled

    private val _camoMode = MutableStateFlow(CamouflageManager.getCurrentMode(ctx))
    val camoMode: StateFlow<CamouflageMode> = _camoMode

    private val _selectedEnvCloneId = MutableStateFlow<String?>(null)
    val selectedEnvCloneId: StateFlow<String?> = _selectedEnvCloneId

    // Sub-section filter inside EnvLocationTab: ALL | LOCATION | DEVICE | WIFI | GUARD
    private val _selectedEnvSection = MutableStateFlow("ALL")
    val selectedEnvSection: StateFlow<String> = _selectedEnvSection

    private val _preferredKernelMode = MutableStateFlow(HostDeviceSnapshot.getPreferredKernelMode(ctx))
    val preferredKernelMode: StateFlow<com.multispace.protocol.SandboxKernelMode> = _preferredKernelMode

    private val _realHostEnv = MutableStateFlow(
        HostDeviceSnapshot.RealDeviceEnv(
            brand = android.os.Build.BRAND.orEmpty(),
            manufacturer = android.os.Build.MANUFACTURER.orEmpty(),
            model = android.os.Build.MODEL.orEmpty(),
            device = android.os.Build.DEVICE.orEmpty(),
            product = android.os.Build.PRODUCT.orEmpty(),
            board = android.os.Build.BOARD.orEmpty(),
            hardware = android.os.Build.HARDWARE.orEmpty(),
            fingerprint = android.os.Build.FINGERPRINT.orEmpty(),
            display = android.os.Build.DISPLAY.orEmpty(),
            buildId = android.os.Build.ID.orEmpty(),
            buildType = android.os.Build.TYPE.orEmpty(),
            buildTags = android.os.Build.TAGS.orEmpty(),
            androidRelease = android.os.Build.VERSION.RELEASE.orEmpty(),
            incremental = android.os.Build.VERSION.INCREMENTAL.orEmpty(),
            securityPatch = android.os.Build.VERSION.SECURITY_PATCH.orEmpty(),
            androidId = "",
            imei = "",
            imei2 = "",
            serial = "",
            macAddress = "",
            simOperatorName = "",
            wifiSsid = "",
            wifiBssid = "",
            wifiIp = "192.168.1.108",
            wifiGateway = "192.168.1.1",
            wifiNetmask = "255.255.255.0",
            wifiDns = "223.5.5.5",
            latWgs84 = 31.230416,
            lngWgs84 = 121.473701,
            altitude = 15.0,
            hasRealLocation = false,
            sdkInt = android.os.Build.VERSION.SDK_INT,
            isHarmonyOrEmui = HostDeviceSnapshot.isHarmonyOrEmuiHost()
        )
    )
    val realHostEnv: StateFlow<HostDeviceSnapshot.RealDeviceEnv> = _realHostEnv

    private val refreshInFlight = AtomicBoolean(false)

    init {
        refreshRealHostEnv()
        refreshClonesAndStatuses()
    }

    fun refreshRealHostEnv() {
        viewModelScope.launch(Dispatchers.IO) {
            _realHostEnv.value = HostDeviceSnapshot.capture(ctx)
        }
    }

    fun selectCloneForEnv(instanceId: String) {
        _selectedEnvCloneId.value = instanceId
    }

    fun selectEnvSection(section: String) {
        _selectedEnvSection.value = section
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    private fun postMsg(msg: String) {
        _toastMessage.value = msg
    }

    fun refreshClonesAndStatuses() {
        if (!refreshInFlight.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repo.refreshInstalledStates()
                val installed = repo.cloneDao.getAllClones().filter { it.isInstalled }
                val pairs = coroutineScope {
                    installed.map { c ->
                        async { c.clonePackageName to HostBridgeClient.getStatus(ctx, c.clonePackageName) }
                    }.awaitAll()
                }
                val map = linkedMapOf<String, HostBridgeClient.CloneRuntimeStatus>()
                for ((pkg, st) in pairs) {
                    map[pkg] = st
                }
                _runtimeStatuses.value = map
            } finally {
                refreshInFlight.set(false)
            }
        }
    }

    fun scanInstalledApps(includeSystem: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            _scanningApps.value = true
            _installedApps.value = AppScanner.scanLaunchableApps(ctx, includeSystem)
            _scanningApps.value = false
        }
    }

    fun createClone(
        app: InstalledAppInfo,
        displayName: String,
        badgeText: String,
        apkMode: ApkMode,
        fineTuneOnHost: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _creationProgress.value = CreationProgressState(true, 2, "准备构建独立分身")
            val existingPkgs = repo.cloneDao.getClonePackagesForTarget(app.packageName)
            val pm = ctx.packageManager
            val seq = CloneFactory.allocateNextSequence(app.packageName, existingPkgs) { candidatePkg ->
                runCatching { pm.getPackageInfo(candidatePkg, 0); true }.getOrDefault(false)
            }
            val result = CloneFactory.buildAndInstallClone(
                context = ctx,
                params = CloneFactory.CreateCloneParams(
                    app = app,
                    displayName = displayName.ifBlank { "${app.label} 分身$seq" },
                    badgeText = badgeText,
                    apkMode = apkMode,
                    sequenceNumber = seq
                ),
                onProgress = { pct, stage ->
                    _creationProgress.value = CreationProgressState(true, pct, stage)
                }
            )
            _creationProgress.value = CreationProgressState(false, 0, "")
            result.onSuccess { entity ->
                repo.saveCloneWithDefaultEnv(entity, fineTuneOnHost = fineTuneOnHost)
                val modeDesc = if (fineTuneOnHost) "本机环境+微调" else "完整克隆本机环境"
                postMsg("已生成独立分身（$modeDesc），请在系统弹窗确认安装")
            }.onFailure { err ->
                android.util.Log.e("MS_CloneFactory", "Create clone failed", err)
                postMsg("创建分身失败: ${err.message}")
            }
        }
    }

    fun pinCloneShortcut(clone: CloneInstanceEntity) {
        runCatching {
            val launchIntent = ctx.packageManager.getLaunchIntentForPackage(clone.clonePackageName)
                ?: error("请先完成分身安装")
            launchIntent.action = Intent.ACTION_MAIN
            val iconBmp = java.io.File(clone.iconPath).takeIf { it.isFile }?.let {
                BitmapFactory.decodeFile(it.absolutePath)
            }
            val builder = ShortcutInfoCompat.Builder(ctx, "ms_clone_${clone.instanceId}")
                .setShortLabel(clone.displayName)
                .setLongLabel(clone.displayName)
                .setIntent(launchIntent)
            if (iconBmp != null) {
                builder.setIcon(IconCompat.createWithBitmap(iconBmp))
            }
            if (ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) {
                ShortcutManagerCompat.requestPinShortcut(ctx, builder.build(), null)
                postMsg("已请求在桌面添加「${clone.displayName}」快捷方式")
            } else {
                postMsg("当前系统桌面不支持直接创建快捷方式")
            }
        }.onFailure {
            postMsg("创建桌面快捷方式失败: ${it.message}")
        }
    }

    fun cleanAllCaches() {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = repo.cleanAllCachesAndBuildJunk()
            postMsg(msg)
            refreshClonesAndStatuses()
        }
    }

    fun applyRealDeviceMirror(clone: CloneInstanceEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val prev = repo.cloneDao.getEnvConfig(clone.instanceId)
            val env = HostDeviceSnapshot.buildMirrorEnv(ctx, clone.instanceId).let { base ->
                if (prev == null) base else base.copy(
                    cameraProtectEnabled = prev.cameraProtectEnabled,
                    cameraImagePath = prev.cameraImagePath,
                    cameraImageLabel = prev.cameraImageLabel,
                    stepMockEnabled = prev.stepMockEnabled,
                    stepMode = prev.stepMode,
                    stepTargetCount = prev.stepTargetCount,
                    stepMultiplier = prev.stepMultiplier,
                    stepAutoPerMin = prev.stepAutoPerMin,
                    adBlockEnabled = prev.adBlockEnabled,
                    adBlockSkipSplash = prev.adBlockSkipSplash,
                    kernelMode = prev.kernelMode,
                    routeWaypointsJson = prev.routeWaypointsJson,
                    xposedModulesCsv = prev.xposedModulesCsv
                )
            }
            val res = repo.saveAndSyncEnvConfig(clone, env)
            refreshRealHostEnv()
            postMsg(res.map { "已完整克隆本机 18 项真实环境并同步到「${clone.displayName}」" }
                .getOrElse { "已保存本机环境镜像：${it.message}" })
        }
    }

    fun applyRealDeviceFineTune(clone: CloneInstanceEntity, gpsOffsetMeters: Double = 0.0, enableLoc: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val prev = repo.cloneDao.getEnvConfig(clone.instanceId)
            val env = HostDeviceSnapshot.buildFineTunedEnv(ctx, clone.instanceId, gpsOffsetMeters, enableLoc).let { base ->
                if (prev == null) base else base.copy(
                    cameraProtectEnabled = prev.cameraProtectEnabled,
                    cameraImagePath = prev.cameraImagePath,
                    cameraImageLabel = prev.cameraImageLabel,
                    stepMockEnabled = prev.stepMockEnabled,
                    stepMode = prev.stepMode,
                    stepTargetCount = prev.stepTargetCount,
                    stepMultiplier = prev.stepMultiplier,
                    stepAutoPerMin = prev.stepAutoPerMin,
                    adBlockEnabled = prev.adBlockEnabled,
                    adBlockSkipSplash = prev.adBlockSkipSplash,
                    kernelMode = prev.kernelMode,
                    routeWaypointsJson = prev.routeWaypointsJson,
                    xposedModulesCsv = prev.xposedModulesCsv
                )
            }
            val res = repo.saveAndSyncEnvConfig(clone, env)
            refreshRealHostEnv()
            postMsg(res.map { "已基于本机微调全项参数（含 IMEI/序列号/MAC/网关）并热同步到「${clone.displayName}」" }
                .getOrElse { "已保存本机微调环境：${it.message}" })
        }
    }

    fun saveRouteWaypoints(clone: CloneInstanceEntity, waypointsJson: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val cur = repo.cloneDao.getEnvConfig(clone.instanceId)
                ?: HostDeviceSnapshot.buildMirrorEnv(ctx, clone.instanceId)
            repo.cloneDao.upsertEnvConfig(cur.copy(routeWaypointsJson = waypointsJson, updatedAt = System.currentTimeMillis()))
        }
    }

    fun setCameraProtectPhoto(clone: CloneInstanceEntity, photoUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val dir = java.io.File(ctx.filesDir, "camera_protect").apply { mkdirs() }
                val outFile = java.io.File(dir, "${clone.instanceId}.jpg")
                // Two-pass bounds-checked decode to avoid OOM on high-megapixel phone gallery photos
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(photoUri)?.use { input ->
                    BitmapFactory.decodeStream(input, null, boundsOpts)
                } ?: error("无法读取所选相册图片")
                var sample = 1
                val maxEdge = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
                while (maxEdge > 0 && (maxEdge / sample) > 1440) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                ctx.contentResolver.openInputStream(photoUri)?.use { input ->
                    val bmp = BitmapFactory.decodeStream(input, null, decodeOpts) ?: error("无法解析图片文件")
                    try {
                        outFile.outputStream().use { fos ->
                            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, fos)
                        }
                    } finally {
                        bmp.recycle()
                    }
                } ?: error("无法读取所选相册图片")
                val label = photoUri.lastPathSegment?.substringAfterLast('/')?.take(28) ?: "自定义相册图.jpg"
                val cur = repo.cloneDao.getEnvConfig(clone.instanceId)
                    ?: HostDeviceSnapshot.buildMirrorEnv(ctx, clone.instanceId)
                val updated = cur.copy(
                    cameraProtectEnabled = true,
                    cameraImagePath = outFile.absolutePath,
                    cameraImageLabel = label
                )
                repo.saveAndSyncEnvConfig(clone, updated).getOrThrow()
                label
            }.onSuccess { lbl ->
                postMsg("拍照保护已启用，自定义图片「$lbl」已同步到「${clone.displayName}」")
            }.onFailure { err ->
                postMsg("设置拍照保护图片失败: ${err.message}")
            }
        }
    }

    fun applyKernelMode(mode: com.multispace.protocol.SandboxKernelMode, targetClone: CloneInstanceEntity? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            if (targetClone == null) {
                HostDeviceSnapshot.setPreferredKernelMode(ctx, mode)
                _preferredKernelMode.value = mode
            }
            val targets = if (targetClone != null) listOf(targetClone) else repo.cloneDao.getAllClones()
            var synced = 0
            for (c in targets) {
                val cur = repo.cloneDao.getEnvConfig(c.instanceId)
                    ?: HostDeviceSnapshot.buildMirrorEnv(ctx, c.instanceId)
                val res = repo.saveAndSyncEnvConfig(c, cur.copy(kernelMode = mode.id))
                if (res.isSuccess) synced++
            }
            val suffix = if (targets.isEmpty()) "（新建分身将自动应用）" else "（已同步 $synced 个分身，重启分身生效）"
            postMsg("已切换为「${mode.title}」$suffix")
            refreshClonesAndStatuses()
        }
    }

    fun applyMapPickedLocation(
        clone: CloneInstanceEntity,
        latWgs84: Double,
        lngWgs84: Double,
        label: String,
        startJoystickAndLaunch: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val current = repo.cloneDao.getEnvConfig(clone.instanceId)
                ?: HostDeviceSnapshot.buildMirrorEnv(ctx, clone.instanceId)
            val updated = current.copy(
                envMode = if (current.envMode == "MIRROR") "FINETUNE" else current.envMode,
                mockLocationEnabled = true,
                mockLatWgs84 = latWgs84,
                mockLngWgs84 = lngWgs84,
                mockLocationLabel = label
            )
            val res = repo.saveAndSyncEnvConfig(clone, updated)
            postMsg(
                res.map {
                    if (startJoystickAndLaunch) "地图选点已同步，正在开启摇杆进入「${clone.displayName}」"
                    else "已将地图选点「$label」热同步到「${clone.displayName}」"
                }.getOrElse { "位置已保存：${it.message}" }
            )
            if (startJoystickAndLaunch && clone.isInstalled) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    if (android.provider.Settings.canDrawOverlays(ctx)) {
                        com.multispace.app.features.FloatingBallService.start(ctx, joystickClonePkg = clone.clonePackageName)
                    }
                }
                repo.launchClone(clone)
            }
        }
    }

    fun launchClone(clone: CloneInstanceEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = repo.launchClone(clone)
            if (!ok) postMsg("分身尚未安装到系统，请先完成安装或重新构建")
        }
    }

    fun forceStopClone(clone: CloneInstanceEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = HostBridgeClient.forceStop(ctx, clone.clonePackageName)
            postMsg(res.getOrElse { "停止失败: ${it.message}" })
            kotlinx.coroutines.delay(300L)
            refreshClonesAndStatuses()
        }
    }

    fun clearCloneData(clone: CloneInstanceEntity, cacheOnly: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = HostBridgeClient.clearData(ctx, clone.clonePackageName, cacheOnly)
            postMsg(res.getOrElse { "清理失败: ${it.message}" })
            refreshClonesAndStatuses()
        }
    }

    fun exportCloneBackup(clone: CloneInstanceEntity, destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = HostBridgeClient.exportBackup(ctx, clone.clonePackageName, destUri)
            postMsg(res.getOrElse { "备份失败: ${it.message}" })
        }
    }

    fun importCloneBackup(clone: CloneInstanceEntity, srcUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = HostBridgeClient.importBackup(ctx, clone.clonePackageName, srcUri)
            postMsg(res.getOrElse { "恢复失败: ${it.message}" })
            refreshClonesAndStatuses()
        }
    }

    fun deleteCloneRecord(clone: CloneInstanceEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            if (clone.isInstalled) {
                CloneFactory.uninstallClone(ctx, clone.clonePackageName)
            }
            repo.cloneDao.deleteEnvConfig(clone.instanceId)
            repo.cloneDao.deleteClone(clone)
            runCatching {
                if (clone.iconPath.isNotBlank()) java.io.File(clone.iconPath).delete()
                java.io.File(java.io.File(ctx.filesDir, "camera_protect"), "${clone.instanceId}.jpg").delete()
            }
            postMsg("已移除分身记录：${clone.displayName}")
        }
    }

    fun saveAndSyncEnv(clone: CloneInstanceEntity, env: CloneEnvConfigEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = repo.saveAndSyncEnvConfig(clone, env)
            postMsg(res.getOrElse { "配置已保存到本地（分身安装后自动生效）：${it.message}" })
        }
    }

    fun toggleAppLockMaster(enabled: Boolean) {
        AppLockPreferences.setEnabled(ctx, enabled)
        _appLockEnabled.value = enabled
        if (enabled) AppLockService.start(ctx) else AppLockService.stop(ctx)
        postMsg(if (enabled) "应用锁守护服务已开启" else "应用锁已关闭")
    }

    fun toggleLockedPackage(pkg: String, name: String, locked: Boolean, hideNotif: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!locked && !hideNotif) {
                repo.privacyDao.removeLockedApp(pkg)
            } else {
                repo.privacyDao.upsertLockedApp(LockedAppEntity(pkg, name, hideNotif, locked))
            }
        }
    }

    fun setCamouflageMode(mode: CamouflageMode) {
        CamouflageManager.applyMode(ctx, mode)
        _camoMode.value = mode
        postMsg("桌面图标已切换为「${mode.title}」（部分桌面需几秒刷新）")
    }

    fun importVaultFile(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val item = VaultCryptoManager.encryptImportUri(ctx, uri)
                repo.privacyDao.upsertVaultItem(item)
                item.originalName
            }.onSuccess {
                postMsg("已使用 AES-256-GCM 加密入库：$it")
            }.onFailure {
                postMsg("加密导入失败: ${it.message}")
            }
        }
    }

    fun exportVaultFile(item: VaultItemEntity, destUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                VaultCryptoManager.decryptExportToUri(ctx, item, destUri)
            }.onSuccess {
                postMsg("已解密导出：${item.originalName}")
            }.onFailure {
                postMsg("解密导出失败: ${it.message}")
            }
        }
    }

    fun deleteVaultItem(item: VaultItemEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            VaultCryptoManager.permanentDelete(item)
            repo.privacyDao.deleteVaultItem(item)
            postMsg("已永久粉碎加密文件")
        }
    }
}
