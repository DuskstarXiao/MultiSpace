package com.multispace.repackager

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * End-to-end standalone clone shell APK repackager:
 * 1. Strips previous META-INF signatures
 * 2. Rewrites binary AndroidManifest.xml (package, display name, authorities, permissions, meta-data)
 * 3. Replaces launcher icon PNGs with custom icon bytes (if supplied)
 * 4. Applies Android 11+/15+ mandatory alignment (resources.arsc STORED 4-byte aligned, .so STORED 16KB aligned)
 * 5. Signs with V1 + V2 + V3 using apksig
 */
object ApkRepackager {

    data class RepackageRequest(
        val templateShellApk: File,
        val outputSignedApk: File,
        val keystoreFile: File,
        val clonePackageName: String,
        val displayName: String,
        val metaDataOverrides: Map<String, String>,
        val customIconPngBytes: ByteArray? = null,
        val customForegroundPngBytes: ByteArray? = null,
        val onProgress: ((percent: Int, stage: String) -> Unit)? = null
    )

    data class RepackageResult(
        val outputApk: File,
        val clonePackageName: String,
        val signerCertSha256: String,
        val fileSizeBytes: Long
    )

    private val SIGNATURE_META_REGEX = Regex(
        "^META-INF/(MANIFEST\\.MF|.*\\.(SF|RSA|DSA|EC))$",
        RegexOption.IGNORE_CASE
    )

    private val ICON_ENTRY_REGEX = Regex(
        "^res/mipmap-[^/]+/ic_launcher(_round)?\\.png$"
    )

    private val FOREGROUND_ICON_REGEX = Regex(
        "^res/(mipmap|drawable)-[^/]+/ic_launcher_foreground\\.png$"
    )

    fun repackageAndSign(request: RepackageRequest): RepackageResult {
        require(request.templateShellApk.isFile) {
            "Template shell APK not found: ${request.templateShellApk.absolutePath}"
        }
        request.onProgress?.invoke(10, "准备签名密钥")
        val signingMaterial = LocalKeystoreManager.getOrCreateKeystore(request.keystoreFile)

        val unsignedAligned = File(
            request.outputSignedApk.parentFile ?: File("."),
            "${request.outputSignedApk.nameWithoutExtension}.unsigned.apk"
        )
        unsignedAligned.parentFile?.mkdirs()

        try {
            request.onProgress?.invoke(25, "重写清单与资源对齐")
            rewriteAndAlignZip(
                templateApk = request.templateShellApk,
                outputAlignedApk = unsignedAligned,
                request = request
            )

            request.onProgress?.invoke(75, "执行 V1/V2/V3 签名")
            ApkSignerEngine.signApk(
                alignedInputApk = unsignedAligned,
                signedOutputApk = request.outputSignedApk,
                signingMaterial = signingMaterial,
                minSdkVersion = 24
            )
            request.onProgress?.invoke(100, "独立分身壳构建完成")
            return RepackageResult(
                outputApk = request.outputSignedApk,
                clonePackageName = request.clonePackageName,
                signerCertSha256 = signingMaterial.certSha256,
                fileSizeBytes = request.outputSignedApk.length()
            )
        } finally {
            unsignedAligned.delete()
        }
    }

    internal fun rewriteAndAlignZip(
        templateApk: File,
        outputAlignedApk: File,
        request: RepackageRequest
    ) {
        val countingOut = CountingOutputStream(BufferedOutputStream(FileOutputStream(outputAlignedApk)))
        ZipFile(templateApk).use { zf ->
            ZipOutputStream(countingOut).use { zos ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val srcEntry = entries.nextElement()
                    val name = srcEntry.name
                    if (srcEntry.isDirectory || SIGNATURE_META_REGEX.matches(name)) {
                        continue
                    }

                    val data: ByteArray = when {
                        name == "AndroidManifest.xml" -> {
                            val raw = zf.getInputStream(srcEntry).use { it.readBytes() }
                            BinaryAxmlRewriter.rewrite(
                                raw,
                                BinaryAxmlRewriter.RewriteSpec(
                                    newPackageName = request.clonePackageName,
                                    newDisplayName = request.displayName,
                                    metaDataOverrides = request.metaDataOverrides
                                )
                            )
                        }
                        request.customIconPngBytes != null && ICON_ENTRY_REGEX.matches(name) -> {
                            request.customIconPngBytes
                        }
                        request.customForegroundPngBytes != null && FOREGROUND_ICON_REGEX.matches(name) -> {
                            request.customForegroundPngBytes
                        }
                        else -> {
                            zf.getInputStream(srcEntry).use { it.readBytes() }
                        }
                    }

                    val alignBytes = requiredAlignment(name, srcEntry.method)
                    val shouldStore = alignBytes > 0 || srcEntry.method == ZipEntry.STORED

                    val outEntry = ZipEntry(name)
                    outEntry.time = 0L // deterministic timestamps

                    if (shouldStore) {
                        val effectiveAlign = if (alignBytes > 0) alignBytes else 4
                        outEntry.method = ZipEntry.STORED
                        outEntry.size = data.size.toLong()
                        outEntry.compressedSize = data.size.toLong()
                        val crc = CRC32().apply { update(data) }
                        outEntry.crc = crc.value

                        // Flush buffered bytes so countingOut.bytesWritten reflects exact header offset
                        zos.flush()
                        val nameBytesLen = name.toByteArray(Charsets.UTF_8).size
                        // ZIP local file header fixed size = 30 bytes
                        val baseDataOffset = countingOut.bytesWritten + 30L + nameBytesLen
                        val remainder = (baseDataOffset % effectiveAlign).toInt()
                        if (remainder != 0) {
                            val pad = effectiveAlign - remainder
                            outEntry.extra = ByteArray(pad)
                        }
                    } else {
                        outEntry.method = ZipEntry.DEFLATED
                    }

                    zos.putNextEntry(outEntry)
                    zos.write(data)
                    zos.closeEntry()
                }
            }
        }
    }

    private fun requiredAlignment(entryName: String, originalMethod: Int): Int {
        return when {
            // 16KB alignment satisfies both legacy 4KB devices and Android 15/16 16KB page-size devices
            entryName.endsWith(".so") -> 16384
            entryName == "resources.arsc" -> 4
            originalMethod == ZipEntry.STORED -> 4
            else -> 0
        }
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = delegate.flush()
        override fun close() = delegate.close()
    }
}
