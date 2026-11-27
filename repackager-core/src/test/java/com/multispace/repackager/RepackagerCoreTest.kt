package com.multispace.repackager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class RepackagerCoreTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun testAxmlRewriterAndFullRepackageSigningAndAlignment() {
        val sampleAxml = buildSyntheticAxml(
            pkg = "com.multispace.shell.tpl",
            providerAuth = "com.multispace.shell.tpl.stub.p0;com.multispace.shell.tpl.ms.bridge",
            permName = "com.multispace.shell.tpl.DYNAMIC_RECEIVER",
            metaTarget = "placeholder_target",
            metaInstance = "placeholder_id"
        )

        // Build a synthetic template APK containing AXML, resources.arsc, a .so, and a launcher icon
        val templateApk = tempFolder.newFile("template.apk")
        ZipOutputStream(FileOutputStream(templateApk)).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(sampleAxml)
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("resources.arsc"))
            zos.write(ByteArray(128) { it.toByte() })
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("lib/arm64-v8a/libms_iohook.so"))
            zos.write(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()) + ByteArray(64))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("res/mipmap-xxhdpi/ic_launcher.png"))
            zos.write(byteArrayOf(1, 2, 3, 4))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("META-INF/CERT.SF"))
            zos.write("old-sig".toByteArray())
            zos.closeEntry()
        }

        // Verify AbiSplitAnalyzer
        val abiReport = AbiSplitAnalyzer.analyze(templateApk)
        assertTrue(abiReport.hasNativeLibs)
        assertEquals("arm64-v8a", abiReport.recommendedShellAbi)
        assertFalse(abiReport.is32BitOnly)

        val customIcon = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val outApk = File(tempFolder.root, "clone_signed.apk")
        val keystore = File(tempFolder.root, "local.p12")

        val res = ApkRepackager.repackageAndSign(
            ApkRepackager.RepackageRequest(
                templateShellApk = templateApk,
                outputSignedApk = outApk,
                keystoreFile = keystore,
                clonePackageName = "com.ms.c.demo.n1",
                displayName = "演示分身 1",
                metaDataOverrides = mapOf(
                    "ms.target_pkg" to "com.multispace.targettest",
                    "ms.instance_id" to "inst-001"
                ),
                customIconPngBytes = customIcon
            )
        )

        assertTrue(res.outputApk.isFile)
        assertTrue(res.signerCertSha256.length == 64)

        // Verify V1/V2/V3 APK signature using Google's official ApkVerifier
        val verifyResult = ApkSignerEngine.verifyApk(outApk, minSdkVersion = 24)
        assertTrue("APK verification failed: ${verifyResult.errors}", verifyResult.isVerified)
        assertTrue(verifyResult.isVerifiedUsingV2Scheme)
        assertTrue(verifyResult.isVerifiedUsingV3Scheme)

        // Verify rewritten AndroidManifest.xml and replaced icon & alignment
        ZipFile(outApk).use { zf ->
            val manifestBytes = zf.getInputStream(zf.getEntry("AndroidManifest.xml")).readBytes()
            val summary = BinaryAxmlRewriter.inspect(manifestBytes)
            assertEquals("com.ms.c.demo.n1", summary.packageName)
            assertEquals("演示分身 1", summary.label)
            assertEquals(
                listOf("com.ms.c.demo.n1.stub.p0;com.ms.c.demo.n1.ms.bridge"),
                summary.providerAuthorities
            )
            assertTrue("com.ms.c.demo.n1.DYNAMIC_RECEIVER" in summary.permissions)
            assertEquals("com.multispace.targettest", summary.metaData["ms.target_pkg"])
            assertEquals("inst-001", summary.metaData["ms.instance_id"])

            val iconBytes = zf.getInputStream(zf.getEntry("res/mipmap-xxhdpi/ic_launcher.png")).readBytes()
            assertTrue(customIcon.contentEquals(iconBytes))
            assertEquals(ZipEntry.STORED, zf.getEntry("resources.arsc").method)
            assertEquals(ZipEntry.STORED, zf.getEntry("lib/arm64-v8a/libms_iohook.so").method)
        }
    }

    /** Constructs a spec-compliant minimal binary AXML file for unit testing. */
    private fun buildSyntheticAxml(
        pkg: String,
        providerAuth: String,
        permName: String,
        metaTarget: String,
        metaInstance: String
    ): ByteArray {
        val strings = listOf(
            "manifest", "package", pkg,
            "permission", "name", permName,
            "application", "label",
            "provider", "authorities", providerAuth,
            "meta-data", "value",
            "ms.target_pkg", metaTarget,
            "ms.instance_id", metaInstance
        )
        fun idx(s: String) = strings.indexOf(s)

        val strData = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        strings.forEachIndexed { i, s ->
            offsets[i] = strData.size()
            val utf8 = s.toByteArray(Charsets.UTF_8)
            strData.write(s.length)
            strData.write(utf8.size)
            strData.write(utf8)
            strData.write(0)
        }
        while (strData.size() % 4 != 0) strData.write(0)

        val spHeaderSize = 28
        val stringsStart = spHeaderSize + strings.size * 4
        val spSize = stringsStart + strData.size()
        val spBuf = ByteBuffer.allocate(spSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(0x0001)
            putShort(spHeaderSize.toShort())
            putInt(spSize)
            putInt(strings.size)
            putInt(0)
            putInt(1 shl 8) // UTF-8
            putInt(stringsStart)
            putInt(0)
            offsets.forEach { putInt(it) }
            put(strData.toByteArray())
        }

        val body = ByteArrayOutputStream()
        fun emitStart(tag: String, attrs: List<Triple<String, Byte, Int>>) {
            val size = 16 + 20 + attrs.size * 20
            val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
            b.putShort(0x0102); b.putShort(16); b.putInt(size)
            b.putInt(1); b.putInt(-1)
            b.putInt(-1); b.putInt(idx(tag))
            b.putShort(20); b.putShort(20); b.putShort(attrs.size.toShort())
            b.putShort(0); b.putShort(0); b.putShort(0)
            for ((aName, aType, aData) in attrs) {
                b.putInt(-1)
                b.putInt(idx(aName))
                b.putInt(if (aType == 0x03.toByte()) aData else -1)
                b.putShort(8); b.put(0); b.put(aType); b.putInt(aData)
            }
            body.write(b.array())
        }

        emitStart("manifest", listOf(Triple("package", 0x03, idx(pkg))))
        emitStart("permission", listOf(Triple("name", 0x03, idx(permName))))
        // Application label starts as a TYPE_REFERENCE (@0x7f100001) to test ref->string rewrite!
        emitStart("application", listOf(Triple("label", 0x01, 0x7f100001)))
        emitStart("provider", listOf(Triple("authorities", 0x03, idx(providerAuth))))
        emitStart("meta-data", listOf(Triple("name", 0x03, idx("ms.target_pkg")), Triple("value", 0x03, idx(metaTarget))))
        emitStart("meta-data", listOf(Triple("name", 0x03, idx("ms.instance_id")), Triple("value", 0x03, idx(metaInstance))))

        val bodyBytes = body.toByteArray()
        val total = 8 + spSize + bodyBytes.size
        val out = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(0x0003); out.putShort(8); out.putInt(total)
        out.put(spBuf.array())
        out.put(bodyBytes)
        return out.array()
    }
}
