package com.multispace.engine.host

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Process
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages stub process slot allocation (:p0 .. :p9) and wraps/unwraps target Intents
 * into declared StubActivity / StubService / StubProvider components.
 */
class VirtualProcessManager(private val context: Context) {

    companion object {
        const val MAX_STUB_SLOTS = 10
        const val EXTRA_TARGET_INTENT = "ms.stub.target_intent"
        const val EXTRA_TARGET_PKG = "ms.stub.target_pkg"
        const val EXTRA_TARGET_ACTIVITY_CLASS = "ms.stub.target_act_class"
        const val EXTRA_TARGET_ACTIVITY_INFO = "ms.stub.target_act_info"
        const val EXTRA_STUB_SLOT = "ms.stub.slot"

        const val STUB_ACTIVITY_PREFIX = "com.multispace.engine.stub.StubActivity\$P"
        const val STUB_DIALOG_PREFIX = "com.multispace.engine.stub.StubDialogActivity\$P"
        const val STUB_SERVICE_PREFIX = "com.multispace.engine.stub.StubService\$P"
    }

    private val processSlots = ConcurrentHashMap<String, Int>()

    /**
     * Deterministic cross-process stub slot allocation (:p0 .. :p9):
     * - Target app's main process ALWAYS maps to slot 0 (:p0)
     * - Secondary target processes (:push, :tools, :remote, etc.) hash deterministically
     *   into slots 1..9 so every process inside the clone agrees on the exact same slot.
     */
    fun allocateSlot(processName: String?, targetPkg: String? = null): Int {
        val key = processName?.takeIf { it.isNotBlank() } ?: return 0
        if (key == "default" || (targetPkg != null && key == targetPkg)) {
            return 0
        }
        return processSlots.computeIfAbsent(key) {
            ((key.hashCode() and 0x7FFFFFFF) % (MAX_STUB_SLOTS - 1)) + 1
        }
    }

    fun wrapActivityIntent(
        targetIntent: Intent,
        targetActivityInfo: ActivityInfo
    ): Intent {
        val slot = allocateSlot(targetActivityInfo.processName, targetActivityInfo.packageName)
        val isTranslucent = isDialogOrTranslucentTheme(targetActivityInfo.theme)
        val stubClassName = (if (isTranslucent) STUB_DIALOG_PREFIX else STUB_ACTIVITY_PREFIX) + slot

        // Strip oversized ApplicationInfo.metaData from the parceled copy to avoid
        // TransactionTooLargeException when starting Activities in large commercial apps.
        val slimInfo = ActivityInfo(targetActivityInfo).apply {
            applicationInfo = android.content.pm.ApplicationInfo(targetActivityInfo.applicationInfo).apply {
                metaData = null
            }
            metaData = null
        }

        return Intent().apply {
            component = ComponentName(context.packageName, stubClassName)
            flags = targetIntent.flags
            putExtra(EXTRA_TARGET_INTENT, targetIntent)
            putExtra(EXTRA_TARGET_PKG, targetActivityInfo.packageName)
            putExtra(EXTRA_TARGET_ACTIVITY_CLASS, targetActivityInfo.name)
            putExtra(EXTRA_TARGET_ACTIVITY_INFO, slimInfo)
            putExtra(EXTRA_STUB_SLOT, slot)
        }
    }

    fun wrapServiceIntent(
        targetIntent: Intent,
        targetPkg: String,
        targetServiceClass: String,
        processName: String?
    ): Intent {
        val slot = allocateSlot(processName, targetPkg)
        val stubClass = STUB_SERVICE_PREFIX + slot
        return Intent().apply {
            component = ComponentName(context.packageName, stubClass)
            putExtra(EXTRA_TARGET_INTENT, targetIntent)
            putExtra(EXTRA_TARGET_PKG, targetPkg)
            putExtra("ms.stub.target_service", targetServiceClass)
            putExtra(EXTRA_STUB_SLOT, slot)
        }
    }

    fun getRunningSandboxPids(): IntArray {
        val myPkg = context.packageName
        val myPid = Process.myPid()
        val pids = linkedSetOf<Int>()

        // 1. Primary: ActivityManager returns all processes belonging to THIS shell's UID.
        //    Note: ActivityManagerProxy may disguise processName to targetPkg, so match any
        //    same-UID sibling pid != myPid whose processName is either "$myPkg:*" or targetPkg.
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.runningAppProcesses?.forEach { proc ->
            if (proc.pid != myPid && proc.uid == Process.myUid()) {
                pids.add(proc.pid)
            }
        }

        // 2. Direct /proc fallback (immune to Binder proxies and works identically on Android 7~15)
        runCatching {
            val procDir = java.io.File("/proc")
            procDir.listFiles()?.forEach { entry ->
                val pid = entry.name.toIntOrNull() ?: return@forEach
                if (pid == myPid) return@forEach
                val cmdFile = java.io.File(entry, "cmdline")
                if (cmdFile.canRead()) {
                    val cmd = runCatching { cmdFile.readText(Charsets.UTF_8).substringBefore('\u0000') }.getOrDefault("")
                    if (cmd.startsWith("$myPkg:")) {
                        pids.add(pid)
                    }
                }
            }
        }

        return pids.toIntArray()
    }

    fun forceStopAllSandboxes(): Int {
        val pids = getRunningSandboxPids()
        for (pid in pids) {
            runCatching { Process.killProcess(pid) }
        }
        return pids.size
    }

    private fun isDialogOrTranslucentTheme(themeRes: Int): Boolean {
        return themeRes == android.R.style.Theme_Translucent ||
            themeRes == android.R.style.Theme_Translucent_NoTitleBar ||
            themeRes == android.R.style.Theme_Dialog ||
            themeRes == android.R.style.Theme_DeviceDefault_Dialog ||
            themeRes == android.R.style.Theme_Material_Dialog
    }
}
