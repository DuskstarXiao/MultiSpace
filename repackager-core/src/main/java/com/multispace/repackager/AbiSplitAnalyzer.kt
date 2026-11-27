package com.multispace.repackager

import java.io.File
import java.util.zip.ZipFile

/**
 * Inspects a target app's base APK and optional Split APKs to determine ABI compatibility
 * and select the matching standalone shell template (arm64-v8a vs armeabi-v7a).
 */
object AbiSplitAnalyzer {

    data class ApkAbiReport(
        val supportedAbis: Set<String>,
        val recommendedShellAbi: String,
        val hasNativeLibs: Boolean,
        val splitCount: Int,
        val is32BitOnly: Boolean
    )

    fun analyze(
        baseApk: File,
        splitApks: List<File> = emptyList(),
        deviceSupportedAbis: List<String> = listOf("arm64-v8a", "armeabi-v7a")
    ): ApkAbiReport {
        val foundAbis = linkedSetOf<String>()
        val allApks = buildList {
            add(baseApk)
            addAll(splitApks)
        }

        for (apk in allApks) {
            if (!apk.isFile) continue
            runCatching {
                ZipFile(apk).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val name = entries.nextElement().name
                        if (name.startsWith("lib/") && name.endsWith(".so")) {
                            val parts = name.split('/')
                            if (parts.size >= 3) {
                                foundAbis.add(parts[1])
                            }
                        }
                    }
                }
            }
        }

        val hasNative = foundAbis.isNotEmpty()
        val has64 = "arm64-v8a" in foundAbis
        val has32 = "armeabi-v7a" in foundAbis
        val is32Only = hasNative && !has64 && has32

        val preferred = when {
            !hasNative -> deviceSupportedAbis.firstOrNull { it == "arm64-v8a" || it == "armeabi-v7a" }
                ?: "arm64-v8a"
            has64 && "arm64-v8a" in deviceSupportedAbis -> "arm64-v8a"
            has32 && "armeabi-v7a" in deviceSupportedAbis -> "armeabi-v7a"
            else -> foundAbis.first()
        }

        return ApkAbiReport(
            supportedAbis = foundAbis,
            recommendedShellAbi = preferred,
            hasNativeLibs = hasNative,
            splitCount = splitApks.size,
            is32BitOnly = is32Only
        )
    }
}
