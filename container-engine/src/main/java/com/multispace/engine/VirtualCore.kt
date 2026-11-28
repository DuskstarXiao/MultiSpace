package com.multispace.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.multispace.engine.compat.AndroidVersionCompat
import com.multispace.engine.hook.HCallbackHook
import com.multispace.engine.hook.InstrumentationHook
import com.multispace.engine.hook.LibcoreOsHook
import com.multispace.engine.host.VirtualEnvStore
import com.multispace.engine.host.VirtualPackageParser
import com.multispace.engine.host.VirtualProcessManager
import com.multispace.engine.proxy.ActivityClientControllerProxy
import com.multispace.engine.proxy.ActivityManagerProxy
import com.multispace.engine.proxy.ActivityTaskManagerProxy
import com.multispace.engine.proxy.ContentServiceProxy
import com.multispace.engine.proxy.LocationManagerProxy
import com.multispace.engine.proxy.NotificationAndWindowProxy
import com.multispace.engine.proxy.PackageManagerProxy
import com.multispace.engine.proxy.StepCounterProxy
import com.multispace.engine.proxy.SystemServicesSanitizerProxy
import com.multispace.engine.proxy.TelephonyAndIdProxy
import com.multispace.engine.proxy.WifiAndDeviceProxy
import com.multispace.protocol.ApkMode
import com.multispace.protocol.CloneConfig
import com.multispace.protocol.HostBridgeContract
import java.io.InputStream
import java.io.OutputStream

/**
 * Unified singleton facade for the standalone clone shell virtualization engine.
 * Initialized inside ShellApplication.attachBaseContext() before any target code runs.
 */
class VirtualCore private constructor(
    val hostContext: Context
) {
    val envStore: VirtualEnvStore = VirtualEnvStore(hostContext)
    val packageParser: VirtualPackageParser = VirtualPackageParser(hostContext, envStore)
    val processManager: VirtualProcessManager = VirtualProcessManager(hostContext)

    @Volatile
    var targetPackageName: String = ""
        private set

    @Volatile
    var instanceId: String = ""
        private set

    @Volatile
    var hostPackageName: String = ""
        private set

    @Volatile
    var hostCertSha256: String = ""
        private set

    @Volatile
    var apkMode: ApkMode = ApkMode.REFERENCE
        private set

    val shellPackageName: String get() = hostContext.packageName

    fun isTargetConfigured(): Boolean = targetPackageName.isNotBlank()

    fun loadManifestMetadata() {
        runCatching {
            val ai = hostContext.packageManager.getApplicationInfo(
                hostContext.packageName,
                PackageManager.GET_META_DATA
            )
            val meta: Bundle = ai.metaData ?: return
            targetPackageName = meta.getString(HostBridgeContract.META_TARGET_PKG).orEmpty()
            instanceId = meta.getString(HostBridgeContract.META_INSTANCE_ID).orEmpty()
            hostPackageName = meta.getString(HostBridgeContract.META_HOST_PKG).orEmpty()
            hostCertSha256 = meta.getString(HostBridgeContract.META_HOST_CERT_SHA256).orEmpty()
            val modeStr = meta.getString(HostBridgeContract.META_APK_MODE)
            apkMode = ApkMode.fromCode(modeStr?.toIntOrNull() ?: ApkMode.REFERENCE.code)

            // Persist initial profile if not yet written to disk
            if (!envStore.configFile.isFile && targetPackageName.isNotBlank()) {
                envStore.saveConfig(
                    CloneConfig(
                        instanceId = instanceId,
                        hostPackage = hostPackageName,
                        clonePackage = hostContext.packageName,
                        targetPackage = targetPackageName,
                        displayName = meta.getString(HostBridgeContract.META_DISPLAY_NAME).orEmpty(),
                        apkMode = apkMode.code
                    )
                )
            }
        }.onFailure {
            Log.e(TAG, "Failed reading shell manifest metadata", it)
        }
    }

    fun installAllHooks() {
        // 1. Install chaining crash diagnostic recorder & exempt Android 9~17 Hidden API restrictions
        installCrashRecorder()
        AndroidVersionCompat.bypassHiddenApi()

        // 2. Initialize Native ByteHook IO & SystemProperty engine
        NativeEngine.init()
        configureIoRules()

        // 3. Apply persisted virtual device profile (Java Build + Native properties)
        val cfg = envStore.loadConfig()
        WifiAndDeviceProxy.applyDeviceProfile(cfg)

        // 4. Install Java POSIX IO proxy + Framework Binder/Handler/Instrumentation hooks
        LibcoreOsHook.install()
        ActivityManagerProxy.install()
        ActivityTaskManagerProxy.install()
        ActivityClientControllerProxy.install()
        PackageManagerProxy.install(hostContext)
        LocationManagerProxy.install()
        WifiAndDeviceProxy.installWifiHook()
        TelephonyAndIdProxy.install()
        StepCounterProxy.install(hostContext)
        NotificationAndWindowProxy.install()
        ContentServiceProxy.install()
        SystemServicesSanitizerProxy.install()
        HCallbackHook.install()
        InstrumentationHook.install()

        Log.i(TAG, "All container hooks installed for target=$targetPackageName (shell=$shellPackageName)")
    }

    private fun installCrashRecorder() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val proc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    android.app.Application.getProcessName()
                } else {
                    shellPackageName
                }
                val sw = java.io.StringWriter()
                throwable.printStackTrace(java.io.PrintWriter(sw))
                val report = buildString {
                    appendLine("Time: ${System.currentTimeMillis()}")
                    appendLine("Device: ${Build.BRAND} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    appendLine("Target: $targetPackageName | Shell: $shellPackageName | Proc: $proc")
                    appendLine("Thread: ${thread.name}")
                    appendLine(sw.toString())
                }
                envStore.saveLastCrash(report)
                Log.e(TAG, "Recorded sandbox crash in $proc for $targetPackageName", throwable)
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    fun onApplicationCreate() {
        configureWebViewDataDirSuffix()
        registerConfigSyncReceiver()
    }

    private fun configureWebViewDataDirSuffix() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        runCatching {
            val procName = android.app.Application.getProcessName().orEmpty()
            val rawSuffix = if (procName.contains(':')) {
                procName.substringAfter(':')
            } else {
                "main"
            }
            val safeSuffix = "${shellPackageName}_${rawSuffix}".replace(Regex("[^a-zA-Z0-9._-]"), "_")
            android.webkit.WebView.setDataDirectorySuffix(safeSuffix)
            Log.i(TAG, "Configured isolated WebView data directory suffix: $safeSuffix")
        }
    }

    fun prepareCurrentTarget(): VirtualPackageParser.PreparedTargetApp? {
        if (targetPackageName.isBlank()) return null
        return packageParser.prepareTarget(targetPackageName, apkMode)
    }

    fun launchTargetMainActivity(launcherContext: Context): Result<Unit> {
        return runCatching {
            require(targetPackageName.isNotBlank()) { "未配置目标应用包名，请通过 MultiSpace 主程序创建分身。" }
            val prepared = packageParser.prepareTarget(targetPackageName, apkMode)
            val launchClass = prepared.launchActivityClass
                ?: error("无法解析目标应用 $targetPackageName 的启动 Activity")
            val actInfo = packageParser.findActivityInfo(launchClass)
                ?: error("未找到 ActivityInfo: $launchClass")

            val targetIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setClassName(targetPackageName, launchClass)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val stubIntent = processManager.wrapActivityIntent(targetIntent, actInfo)
            launcherContext.startActivity(stubIntent)
        }
    }

    fun syncConfig(config: CloneConfig) {
        envStore.saveConfig(config)
        WifiAndDeviceProxy.applyDeviceProfile(config)
        LocationManagerProxy.onConfigReloaded(this)
        val notify = Intent(HostBridgeContract.ACTION_CONFIG_UPDATED).apply {
            setPackage(shellPackageName)
        }
        hostContext.sendBroadcast(notify)
    }

    fun forceStopSandboxes(): Int = processManager.forceStopAllSandboxes()

    fun getDataSizeBytes(): Long =
        if (targetPackageName.isBlank()) 0L else envStore.computeDataSizeBytes(targetPackageName)

    fun getAdsBlockedCount(): Int = envStore.getStat("ads_blocked")
    fun getCameraInterceptCount(): Int = envStore.getStat("camera_intercepts")
    fun getCurrentVirtualSteps(): Int = envStore.getStat("virtual_steps")

    fun clearTargetData(cacheOnly: Boolean) {
        if (targetPackageName.isBlank()) return
        forceStopSandboxes()
        envStore.clearTargetData(targetPackageName, cacheOnly)
    }

    fun exportBackup(out: OutputStream) {
        if (targetPackageName.isBlank()) return
        forceStopSandboxes()
        envStore.exportBackupZip(targetPackageName, out)
    }

    fun importBackup(input: InputStream) {
        if (targetPackageName.isBlank()) return
        forceStopSandboxes()
        envStore.importBackupZip(targetPackageName, input)
    }

    private fun configureIoRules() {
        if (targetPackageName.isBlank()) return
        val rules = envStore.buildRedirectRules(targetPackageName)
        NativeEngine.clearRules()
        // Prevent recursive redirection on the shell's own sandbox paths (incl. non-zero userId profiles)
        NativeEngine.addWhitelist("/data/data/$shellPackageName")
        NativeEngine.addWhitelist("/data/user/0/$shellPackageName")
        NativeEngine.addWhitelist(envStore.rootDir.absolutePath)
        for ((src, dst) in rules) {
            NativeEngine.addRedirectRule(src, dst)
        }
        LibcoreOsHook.setRules(rules)
    }

    private fun registerConfigSyncReceiver() {
        val filter = IntentFilter(HostBridgeContract.ACTION_CONFIG_UPDATED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val latest = envStore.reloadFromDisk()
                WifiAndDeviceProxy.applyDeviceProfile(latest)
                LocationManagerProxy.onConfigReloaded(this@VirtualCore)
                configureIoRules()
                Log.i(TAG, "Hot-reloaded clone config in process ${android.os.Process.myPid()}")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hostContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            hostContext.registerReceiver(receiver, filter)
        }
    }

    companion object {
        private const val TAG = "MS_VirtualCore"

        @Volatile
        private var instance: VirtualCore? = null

        @JvmStatic
        fun get(): VirtualCore? = instance

        @JvmStatic
        fun initInAttachBaseContext(appContext: Context): VirtualCore {
            return instance ?: synchronized(this) {
                instance ?: VirtualCore(appContext).also { core ->
                    instance = core
                    core.loadManifestMetadata()
                    core.installAllHooks()
                }
            }
        }
    }
}
