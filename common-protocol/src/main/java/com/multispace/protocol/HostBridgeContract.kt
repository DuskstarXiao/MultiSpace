package com.multispace.protocol

object HostBridgeContract {
    // Template manifest metadata keys rewritten by repackager-core
    const val META_TARGET_PKG = "ms.target_pkg"
    const val META_INSTANCE_ID = "ms.instance_id"
    const val META_HOST_PKG = "ms.host_pkg"
    const val META_HOST_CERT_SHA256 = "ms.host_cert_sha256"
    const val META_APK_MODE = "ms.apk_mode"
    const val META_DISPLAY_NAME = "ms.display_name"
    const val META_SHELL_VERSION = "ms.shell_version"

    // Bridge ContentProvider authority suffix
    const val BRIDGE_AUTHORITY_SUFFIX = ".ms.bridge"
    fun bridgeAuthority(clonePackage: String): String = "$clonePackage$BRIDGE_AUTHORITY_SUFFIX"

    // IPC call() methods exposed by ShellBridgeProvider
    const val CMD_PING = "ms.cmd.ping"
    const val CMD_SYNC_CONFIG = "ms.cmd.sync_config"
    const val CMD_FORCE_STOP = "ms.cmd.force_stop"
    const val CMD_GET_STATUS = "ms.cmd.get_status"
    const val CMD_CLEAR_DATA = "ms.cmd.clear_data"
    const val CMD_EXPORT_BACKUP = "ms.cmd.export_backup"
    const val CMD_IMPORT_BACKUP = "ms.cmd.import_backup"
    const val CMD_GET_XPOSED_LOGS = "ms.cmd.get_xposed_logs"
    const val CMD_SET_CAMERA_IMAGE = "ms.cmd.set_camera_image"
    const val CMD_GET_LAST_CRASH = "ms.cmd.get_last_crash"

    // IPC Bundle keys
    const val KEY_OK = "ok"
    const val KEY_MESSAGE = "message"
    const val KEY_CONFIG_JSON = "config_json"
    const val KEY_CLEAR_CACHE_ONLY = "clear_cache_only"
    const val KEY_PFD = "pfd"
    const val KEY_RUNNING_PIDS = "running_pids"
    const val KEY_DATA_BYTES = "data_bytes"
    const val KEY_TARGET_PKG = "target_pkg"
    const val KEY_INSTANCE_ID = "instance_id"
    const val KEY_SHELL_VERSION = "shell_version"
    const val KEY_XPOSED_LOGS = "xposed_logs"
    const val KEY_LAST_CRASH = "last_crash"
    const val KEY_ADS_BLOCKED = "ads_blocked"
    const val KEY_CAMERA_INTERCEPTS = "camera_intercepts"
    const val KEY_VIRTUAL_STEPS = "virtual_steps"
    const val KEY_KERNEL_MODE = "kernel_mode"

    // Internal broadcast inside clone processes when config is updated
    const val ACTION_CONFIG_UPDATED = "com.multispace.shell.ACTION_CONFIG_UPDATED"
}
