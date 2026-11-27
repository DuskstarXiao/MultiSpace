package com.multispace.app.core

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.multispace.protocol.CloneConfig
import com.multispace.protocol.HostBridgeContract

/**
 * Host-side IPC client that invokes commands on a standalone clone shell's ShellBridgeProvider.
 */
object HostBridgeClient {

    data class CloneRuntimeStatus(
        val reachable: Boolean,
        val runningPids: IntArray = IntArray(0),
        val dataBytes: Long = 0L,
        val adsBlockedCount: Int = 0,
        val cameraInterceptCount: Int = 0,
        val virtualSteps: Int = 0,
        val activeKernelMode: String = "STANDARD_V2",
        val message: String = ""
    )

    private fun bridgeUri(clonePkg: String): Uri =
        Uri.parse("content://${HostBridgeContract.bridgeAuthority(clonePkg)}")

    fun ping(context: Context, clonePkg: String): Boolean {
        return runCatching {
            val res = context.contentResolver.call(bridgeUri(clonePkg), HostBridgeContract.CMD_PING, null, null)
            res?.getBoolean(HostBridgeContract.KEY_OK, false) == true
        }.getOrDefault(false)
    }

    fun syncConfig(context: Context, clonePkg: String, config: CloneConfig): Result<String> {
        return runCatching {
            val extras = Bundle().apply {
                putString(HostBridgeContract.KEY_CONFIG_JSON, config.toJson())
            }
            val res = context.contentResolver.call(
                bridgeUri(clonePkg), HostBridgeContract.CMD_SYNC_CONFIG, null, extras
            ) ?: error("分身桥接服务无响应")
            if (!res.getBoolean(HostBridgeContract.KEY_OK, false)) {
                error(res.getString(HostBridgeContract.KEY_MESSAGE) ?: "同步失败")
            }
            res.getString(HostBridgeContract.KEY_MESSAGE) ?: "已同步"
        }
    }

    fun getStatus(context: Context, clonePkg: String): CloneRuntimeStatus {
        return runCatching {
            val res = context.contentResolver.call(
                bridgeUri(clonePkg), HostBridgeContract.CMD_GET_STATUS, null, null
            ) ?: return CloneRuntimeStatus(false, message = "未响应")
            CloneRuntimeStatus(
                reachable = res.getBoolean(HostBridgeContract.KEY_OK, false),
                runningPids = res.getIntArray(HostBridgeContract.KEY_RUNNING_PIDS) ?: IntArray(0),
                dataBytes = res.getLong(HostBridgeContract.KEY_DATA_BYTES, 0L),
                adsBlockedCount = res.getInt(HostBridgeContract.KEY_ADS_BLOCKED, 0),
                cameraInterceptCount = res.getInt(HostBridgeContract.KEY_CAMERA_INTERCEPTS, 0),
                virtualSteps = res.getInt(HostBridgeContract.KEY_VIRTUAL_STEPS, 0),
                activeKernelMode = res.getString(HostBridgeContract.KEY_KERNEL_MODE) ?: "STANDARD_V2"
            )
        }.getOrElse {
            CloneRuntimeStatus(false, message = it.message ?: "不可达")
        }
    }

    fun forceStop(context: Context, clonePkg: String): Result<String> {
        return runCatching {
            val res = context.contentResolver.call(
                bridgeUri(clonePkg), HostBridgeContract.CMD_FORCE_STOP, null, null
            ) ?: error("分身无响应")
            res.getString(HostBridgeContract.KEY_MESSAGE) ?: "已停止"
        }
    }

    fun clearData(context: Context, clonePkg: String, cacheOnly: Boolean): Result<String> {
        return runCatching {
            val extras = Bundle().apply {
                putBoolean(HostBridgeContract.KEY_CLEAR_CACHE_ONLY, cacheOnly)
            }
            val res = context.contentResolver.call(
                bridgeUri(clonePkg), HostBridgeContract.CMD_CLEAR_DATA, null, extras
            ) ?: error("分身无响应")
            res.getString(HostBridgeContract.KEY_MESSAGE) ?: "已清理"
        }
    }

    fun exportBackup(context: Context, clonePkg: String, destUri: Uri): Result<String> {
        return runCatching {
            val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(destUri, "w")
                ?: error("无法打开导出文件")
            pfd.use {
                val extras = Bundle().apply { putParcelable(HostBridgeContract.KEY_PFD, it) }
                val res = context.contentResolver.call(
                    bridgeUri(clonePkg), HostBridgeContract.CMD_EXPORT_BACKUP, null, extras
                ) ?: error("分身无响应")
                if (!res.getBoolean(HostBridgeContract.KEY_OK, false)) {
                    error(res.getString(HostBridgeContract.KEY_MESSAGE) ?: "导出失败")
                }
                res.getString(HostBridgeContract.KEY_MESSAGE) ?: "导出成功"
            }
        }
    }

    fun importBackup(context: Context, clonePkg: String, srcUri: Uri): Result<String> {
        return runCatching {
            val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(srcUri, "r")
                ?: error("无法打开备份文件")
            pfd.use {
                val extras = Bundle().apply { putParcelable(HostBridgeContract.KEY_PFD, it) }
                val res = context.contentResolver.call(
                    bridgeUri(clonePkg), HostBridgeContract.CMD_IMPORT_BACKUP, null, extras
                ) ?: error("分身无响应")
                if (!res.getBoolean(HostBridgeContract.KEY_OK, false)) {
                    error(res.getString(HostBridgeContract.KEY_MESSAGE) ?: "恢复失败")
                }
                res.getString(HostBridgeContract.KEY_MESSAGE) ?: "恢复成功"
            }
        }
    }

    fun getXposedLogs(context: Context, clonePkg: String): Result<String> {
        return runCatching {
            val res = context.contentResolver.call(
                bridgeUri(clonePkg), HostBridgeContract.CMD_GET_XPOSED_LOGS, null, null
            ) ?: error("分身未响应")
            res.getString(HostBridgeContract.KEY_XPOSED_LOGS) ?: "暂无日志"
        }
    }

    fun pushCameraProtectImage(context: Context, clonePkg: String, imageFile: java.io.File): Result<String> {
        return runCatching {
            require(imageFile.isFile) { "自定义拍照保护图片不存在" }
            val pfd = ParcelFileDescriptor.open(imageFile, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd.use {
                val extras = Bundle().apply { putParcelable(HostBridgeContract.KEY_PFD, it) }
                val res = context.contentResolver.call(
                    bridgeUri(clonePkg), HostBridgeContract.CMD_SET_CAMERA_IMAGE, null, extras
                ) ?: error("分身桥接未响应")
                if (!res.getBoolean(HostBridgeContract.KEY_OK, false)) {
                    error(res.getString(HostBridgeContract.KEY_MESSAGE) ?: "拍照图片同步失败")
                }
                res.getString(HostBridgeContract.KEY_MESSAGE) ?: "已同步自定义拍照保护图片"
            }
        }
    }
}
