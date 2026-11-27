package com.multispace.repackager

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.util.Date

/**
 * Generates and persists a local 2048-bit RSA PKCS#12 keystore on device so that every
 * standalone clone shell created by MultiSpace shares a consistent signing identity.
 */
object LocalKeystoreManager {

    private const val KEY_ALIAS = "multispace_clone_key"
    private const val STORE_TYPE = "PKCS12"
    private val DEFAULT_PASS = "ms_local_ks_2026".toCharArray()

    data class SigningMaterial(
        val privateKey: PrivateKey,
        val certificates: List<X509Certificate>,
        val certSha256: String
    )

    private val bcProvider: BouncyCastleProvider by lazy { BouncyCastleProvider() }

    fun getOrCreateKeystore(keystoreFile: File, password: CharArray = DEFAULT_PASS): SigningMaterial {
        if (keystoreFile.isFile && keystoreFile.length() > 0) {
            return loadKeystore(keystoreFile, password)
        }

        keystoreFile.parentFile?.mkdirs()

        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60 * 60 * 1000)
        val notAfter = Date(now + 25L * 365 * 24 * 60 * 60 * 1000)
        val serial = BigInteger(128, SecureRandom())
        val subject = X500Name("CN=MultiSpace Local Clone Signer, O=MultiSpace, L=Local, C=CN")

        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            keyPair.public
        )
        // Pass explicit BouncyCastleProvider instance directly so Android's stripped built-in
        // "BC" provider never intercepts SHA256withRSA or X.509 conversion.
        val contentSigner = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(bcProvider)
            .build(keyPair.private)
        val cert = JcaX509CertificateConverter()
            .setProvider(bcProvider)
            .getCertificate(builder.build(contentSigner))

        val ks = KeyStore.getInstance(STORE_TYPE)
        ks.load(null, password)
        ks.setKeyEntry(KEY_ALIAS, keyPair.private, password, arrayOf(cert))
        keystoreFile.outputStream().use { ks.store(it, password) }

        return SigningMaterial(
            privateKey = keyPair.private,
            certificates = listOf(cert),
            certSha256 = sha256Hex(cert.encoded)
        )
    }

    private fun loadKeystore(keystoreFile: File, password: CharArray): SigningMaterial {
        val ks = KeyStore.getInstance(STORE_TYPE)
        keystoreFile.inputStream().use { ks.load(it, password) }
        val key = ks.getKey(KEY_ALIAS, password) as PrivateKey
        val chain = ks.getCertificateChain(KEY_ALIAS).map { it as X509Certificate }
        return SigningMaterial(
            privateKey = key,
            certificates = chain,
            certSha256 = sha256Hex(chain.first().encoded)
        )
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
