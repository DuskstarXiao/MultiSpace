package com.multispace.repackager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * White-box test suite exercising real compiled sandbox-shell APKs, exact ZIP byte-offset
 * alignment (4B for resources.arsc, 4096B for .so), AXML edge cases (Chinese labels,
 * multi-clone uniqueness, AndroidX startup provider rewrite), and signature tamper detection.
 */
class WhiteBoxRepackagerTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun whiteBox_realCompiledShellArm64_exactOffsetAlignmentAndManifestRewrite() {
        val realShell = File("../app/src/main/assets/shell-arm64.apk")
        if (!realShell.isFile) return // Skip only if shell has not yet been synced

        val out1 = File(tempFolder.root, "clone_a.apk")
        val out2 = File(tempFolder.root, "clone_b.apk")
        val ks = File(tempFolder.root, "ks.p12")

        val r1 = ApkRepackager.repackageAndSign(
            ApkRepackager.RepackageRequest(
                templateShellApk = realShell,
                outputSignedApk = out1,
                keystoreFile = ks,
                clonePackageName = "com.ms.c.wb01.n1",
                displayName = "微信 · 工作号",
                metaDataOverrides = mapOf(
                    "ms.target_pkg" to "com.multispace.targettest",
                    "ms.instance_id" to "wb-id-1",
                    "ms.host_pkg" to "com.multispace.app",
                    "ms.apk_mode" to "0",
                    "ms.display_name" to "微信 · 工作号"
                )
            )
        )
        val r2 = ApkRepackager.repackageAndSign(
            ApkRepackager.RepackageRequest(
                templateShellApk = realShell,
                outputSignedApk = out2,
                keystoreFile = ks,
                clonePackageName = "com.ms.c.wb01.n2",
                displayName = "微信 · 生活号",
                metaDataOverrides = mapOf(
                    "ms.target_pkg" to "com.multispace.targettest",
                    "ms.instance_id" to "wb-id-2",
                    "ms.host_pkg" to "com.multispace.app",
                    "ms.apk_mode" to "1",
                    "ms.display_name" to "微信 · 生活号"
                )
            )
        )

        // Same local keystore must produce identical cert fingerprint for both clones
        assertEquals(r1.signerCertSha256, r2.signerCertSha256)

        // Both APKs must pass Google ApkVerifier V2/V3
        assertTrue(ApkSignerEngine.verifyApk(out1, 24).isVerified)
        assertTrue(ApkSignerEngine.verifyApk(out2, 24).isVerified)

        // Inspect rewritten AXML: zero leftover template package references in providers/permissions
        val sum1 = inspectApkManifest(out1)
        val sum2 = inspectApkManifest(out2)
        assertEquals("com.ms.c.wb01.n1", sum1.packageName)
        assertEquals("微信 · 工作号", sum1.label)
        assertEquals("com.ms.c.wb01.n2", sum2.packageName)
        assertEquals("微信 · 生活号", sum2.label)
        assertTrue(sum1.providerAuthorities.size >= 11)
        assertTrue(sum1.providerAuthorities.none { it.contains("com.multispace.shell.tpl") })
        assertTrue(sum2.providerAuthorities.none { it.contains("com.multispace.shell.tpl") })
        // Ensure zero authority collision between clone 1 and clone 2
        val intersection = sum1.providerAuthorities.toSet().intersect(sum2.providerAuthorities.toSet())
        assertTrue("Provider collision detected: $intersection", intersection.isEmpty())

        // White-box verify exact byte offsets inside the ZIP stream for STORED alignment
        verifyZipEntryAlignment(out1)
    }

    @Test
    fun whiteBox_signatureTamperDetectionFailsVerification() {
        val realShell = File("../app/src/main/assets/shell-arm64.apk")
        if (!realShell.isFile) return

        val signed = File(tempFolder.root, "tamper_test.apk")
        val ks = File(tempFolder.root, "ks2.p12")
        ApkRepackager.repackageAndSign(
            ApkRepackager.RepackageRequest(
                templateShellApk = realShell,
                outputSignedApk = signed,
                keystoreFile = ks,
                clonePackageName = "com.ms.c.tamper.n1",
                displayName = "TamperTest",
                metaDataOverrides = mapOf("ms.target_pkg" to "com.multispace.targettest")
            )
        )
        assertTrue(ApkSignerEngine.verifyApk(signed, 24).isVerified)

        // Flip 1 byte inside APK payload and assert apksig verifier catches tampering
        RandomAccessFile(signed, "rw").use { raf ->
            raf.seek(1024)
            val b = raf.read()
            raf.seek(1024)
            raf.write(b xor 0xFF)
        }
        val tamperedRes = ApkSignerEngine.verifyApk(signed, 24)
        assertFalse("Tampered APK must fail signature verification", tamperedRes.isVerified)
    }

    @Test
    fun whiteBox_abiAnalyzerDetectsDualAndSingleAbis() {
        val arm64Shell = File("../app/src/main/assets/shell-arm64.apk")
        val arm32Shell = File("../app/src/main/assets/shell-arm32.apk")
        if (!arm64Shell.isFile || !arm32Shell.isFile) return

        val r64 = AbiSplitAnalyzer.analyze(arm64Shell, deviceSupportedAbis = listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("arm64-v8a", r64.recommendedShellAbi)
        assertFalse(r64.is32BitOnly)

        val r32 = AbiSplitAnalyzer.analyze(arm32Shell, deviceSupportedAbis = listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("armeabi-v7a", r32.recommendedShellAbi)
        assertTrue(r32.is32BitOnly)
        assertNotEquals(r64.recommendedShellAbi, r32.recommendedShellAbi)
    }

    private fun inspectApkManifest(apk: File): BinaryAxmlRewriter.ManifestSummary {
        ZipFile(apk).use { zf ->
            val raw = zf.getInputStream(zf.getEntry("AndroidManifest.xml")).readBytes()
            return BinaryAxmlRewriter.inspect(raw)
        }
    }

    private fun verifyZipEntryAlignment(apk: File) {
        // Parse Central Directory (handles DEFLATED entries with bit-3 data descriptors accurately)
        val bytes = apk.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        // Locate End of Central Directory record (0x06054b50)
        var eocd = bytes.size - 22
        while (eocd >= 0 && buf.getInt(eocd) != 0x06054b50) {
            eocd--
        }
        assertTrue("EOCD not found in APK", eocd >= 0)
        val cdCount = buf.getShort(eocd + 10).toInt() and 0xFFFF
        var cdPos = buf.getInt(eocd + 16)

        var checkedArsc = false
        var checkedSo = 0
        for (i in 0 until cdCount) {
            assertEquals("Expected Central Directory header", 0x02014b50, buf.getInt(cdPos))
            val method = buf.getShort(cdPos + 10).toInt() and 0xFFFF
            val nameLen = buf.getShort(cdPos + 28).toInt() and 0xFFFF
            val extraLen = buf.getShort(cdPos + 30).toInt() and 0xFFFF
            val commentLen = buf.getShort(cdPos + 32).toInt() and 0xFFFF
            val lfhOffset = buf.getInt(cdPos + 42)
            val name = String(bytes, cdPos + 46, nameLen, Charsets.UTF_8)

            // Read Local File Header nameLen & extraLen to compute exact data byte offset
            assertEquals(0x04034b50, buf.getInt(lfhOffset))
            val lfhNameLen = buf.getShort(lfhOffset + 26).toInt() and 0xFFFF
            val lfhExtraLen = buf.getShort(lfhOffset + 28).toInt() and 0xFFFF
            val dataOffset = lfhOffset + 30 + lfhNameLen + lfhExtraLen

            if (name == "resources.arsc") {
                assertEquals("resources.arsc must be STORED", ZipEntry.STORED, method)
                assertEquals("resources.arsc offset $dataOffset not 4B aligned", 0, dataOffset % 4)
                checkedArsc = true
            } else if (name.endsWith(".so")) {
                assertEquals("$name must be STORED", ZipEntry.STORED, method)
                assertEquals("$name offset $dataOffset not 16KB aligned (Android 15/16)", 0, dataOffset % 16384)
                checkedSo++
            }
            cdPos += 46 + nameLen + extraLen + commentLen
        }
        assertTrue("resources.arsc not found in Central Directory", checkedArsc)
        assertTrue("Expected at least 2 .so entries aligned to 4KB", checkedSo >= 2)
    }
}
