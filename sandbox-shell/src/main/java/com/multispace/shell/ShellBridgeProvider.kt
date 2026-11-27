package com.multispace.shell

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.multispace.engine.VirtualCore
import com.multispace.protocol.CloneConfig
import com.multispace.protocol.HostBridgeContract
import com.multispace.protocol.SignatureGuard
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Signature-verified IPC bridge allowing the MultiSpace host app to sync virtual location/device
 * settings, inspect sandbox status, force-stop child processes, clear data, and backup/restore.
 */
class ShellBridgeProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return errorBundle("Context unavailable")
        val core = VirtualCore.get() ?: VirtualCore.initInAttachBaseContext(ctx.applicationContext)

        val callingUid = Binder.getCallingUid()
        val authorized = SignatureGuard.verifyCaller(
            context = ctx,
            callingUid = callingUid,
            expectedHostPkg = core.hostPackageName,
            expectedHostCertSha256 = core.hostCertSha256
        )
        if (!authorized) {
            throw SecurityException("Unauthorized IPC caller uid=$callingUid")
        }

        // Clear calling UID identity so ActivityManager.getRunningAppProcesses() and
        // Process.killProcess() operate under THIS clone shell's UID instead of the host app's UID.
        val token = Binder.clearCallingIdentity()
        return try {
            when (method) {
                HostBridgeContract.CMD_PING -> Bundle().apply {
                    putBoolean(HostBridgeContract.KEY_OK, true)
                    putString(HostBridgeContract.KEY_TARGET_PKG, core.targetPackageName)
                    putString(HostBridgeContract.KEY_INSTANCE_ID, core.instanceId)
                    putInt(HostBridgeContract.KEY_SHELL_VERSION, 100)
                }

                HostBridgeContract.CMD_SYNC_CONFIG -> {
                    val json = extras?.getString(HostBridgeContract.KEY_CONFIG_JSON)
                    val cfg = CloneConfig.fromJson(json)
                        ?: return errorBundle("Invalid CloneConfig JSON")
                    core.syncConfig(cfg)
                    okBundle("配置已热同步")
                }

                HostBridgeContract.CMD_FORCE_STOP -> {
                    val killed = core.forceStopSandboxes()
                    okBundle("已停止 $killed 个沙箱进程")
                }

                HostBridgeContract.CMD_GET_STATUS -> Bundle().apply {
                    putBoolean(HostBridgeContract.KEY_OK, true)
                    putIntArray(HostBridgeContract.KEY_RUNNING_PIDS, core.processManager.getRunningSandboxPids())
                    putLong(HostBridgeContract.KEY_DATA_BYTES, core.getDataSizeBytes())
                    putString(HostBridgeContract.KEY_TARGET_PKG, core.targetPackageName)
                    putString(HostBridgeContract.KEY_INSTANCE_ID, core.instanceId)
                    putInt(HostBridgeContract.KEY_ADS_BLOCKED, core.getAdsBlockedCount())
                    putInt(HostBridgeContract.KEY_CAMERA_INTERCEPTS, core.getCameraInterceptCount())
                    putInt(HostBridgeContract.KEY_VIRTUAL_STEPS, core.getCurrentVirtualSteps())
                    putString(HostBridgeContract.KEY_KERNEL_MODE, core.envStore.loadConfig().kernelMode)
                }

                HostBridgeContract.CMD_SET_CAMERA_IMAGE -> {
                    val pfd = extras?.getParcelable<ParcelFileDescriptor>(HostBridgeContract.KEY_PFD)
                        ?: return errorBundle("Missing ParcelFileDescriptor")
                    pfd.use {
                        FileInputStream(it.fileDescriptor).use { fis ->
                            core.envStore.saveCameraProtectImage(fis)
                        }
                    }
                    okBundle("自定义拍照保护图片已同步")
                }

                HostBridgeContract.CMD_CLEAR_DATA -> {
                    val cacheOnly = extras?.getBoolean(HostBridgeContract.KEY_CLEAR_CACHE_ONLY, false) ?: false
                    core.clearTargetData(cacheOnly)
                    okBundle(if (cacheOnly) "缓存已清理" else "分身数据已重置")
                }

                HostBridgeContract.CMD_EXPORT_BACKUP -> {
                    val pfd = extras?.getParcelable<ParcelFileDescriptor>(HostBridgeContract.KEY_PFD)
                        ?: return errorBundle("Missing ParcelFileDescriptor")
                    pfd.use {
                        FileOutputStream(it.fileDescriptor).use { fos ->
                            core.exportBackup(fos)
                        }
                    }
                    okBundle("备份导出完成")
                }

                HostBridgeContract.CMD_IMPORT_BACKUP -> {
                    val pfd = extras?.getParcelable<ParcelFileDescriptor>(HostBridgeContract.KEY_PFD)
                        ?: return errorBundle("Missing ParcelFileDescriptor")
                    pfd.use {
                        FileInputStream(it.fileDescriptor).use { fis ->
                            core.importBackup(fis)
                        }
                    }
                    okBundle("备份恢复完成")
                }

                HostBridgeContract.CMD_GET_XPOSED_LOGS -> Bundle().apply {
                    putBoolean(HostBridgeContract.KEY_OK, true)
                    putString(
                        HostBridgeContract.KEY_XPOSED_LOGS,
                        com.multispace.engine.xposed.ContainerXposedRuntime.readRecentLogs(ctx)
                    )
                }

                HostBridgeContract.CMD_GET_LAST_CRASH -> Bundle().apply {
                    putBoolean(HostBridgeContract.KEY_OK, true)
                    putString(HostBridgeContract.KEY_LAST_CRASH, core.envStore.readLastCrash())
                }

                else -> errorBundle("Unknown method: $method")
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun okBundle(msg: String) = Bundle().apply {
        putBoolean(HostBridgeContract.KEY_OK, true)
        putString(HostBridgeContract.KEY_MESSAGE, msg)
    }

    private fun errorBundle(msg: String) = Bundle().apply {
        putBoolean(HostBridgeContract.KEY_OK, false)
        putString(HostBridgeContract.KEY_MESSAGE, msg)
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}
