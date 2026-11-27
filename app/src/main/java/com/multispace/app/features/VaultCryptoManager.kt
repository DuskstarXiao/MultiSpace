package com.multispace.app.features

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.multispace.app.data.VaultItemEntity
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM encrypted file vault.
 * Stores IV (12 bytes) + GCM ciphertext cleanly inside app-private directory.
 */
object VaultCryptoManager {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "multispace_vault_aes256_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    fun encryptImportUri(context: Context, uri: Uri): VaultItemEntity {
        val id = UUID.randomUUID().toString()
        val vaultDir = File(context.filesDir, "privacy_vault").apply { mkdirs() }
        val encFile = File(vaultDir, "$id.msv")

        val meta = queryMeta(context, uri)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv

        var totalBytes = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            encFile.outputStream().use { rawOut ->
                rawOut.write(iv.size)
                rawOut.write(iv)
                CipherOutputStream(rawOut, cipher).use { cos ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        cos.write(buf, 0, n)
                        totalBytes += n
                    }
                }
            }
        } ?: error("无法读取所选文件")

        return VaultItemEntity(
            itemId = id,
            originalName = meta.first,
            mimeType = meta.second,
            encryptedFilePath = encFile.absolutePath,
            sizeBytes = totalBytes
        )
    }

    fun decryptExportToUri(context: Context, item: VaultItemEntity, destUri: Uri) {
        val encFile = File(item.encryptedFilePath)
        require(encFile.isFile) { "加密文件不存在" }

        encFile.inputStream().use { rawIn ->
            val ivLen = rawIn.read()
            require(ivLen in 12..16) { "无效加密文件头" }
            val iv = ByteArray(ivLen)
            rawIn.read(iv)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))

            context.contentResolver.openOutputStream(destUri)?.use { out ->
                CipherInputStream(rawIn, cipher).use { cis ->
                    cis.copyTo(out)
                }
            } ?: error("无法写入导出目标")
        }
    }

    fun permanentDelete(item: VaultItemEntity) {
        File(item.encryptedFilePath).delete()
    }

    private fun queryMeta(context: Context, uri: Uri): Pair<String, String> {
        var name = "secret_${System.currentTimeMillis()}"
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return name to mime
    }
}
