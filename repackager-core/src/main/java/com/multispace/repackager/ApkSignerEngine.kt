package com.multispace.repackager

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import java.io.File

/**
 * Wraps Google's official apksig library to apply V1 + V2 + V3 signatures locally on device
 * and verify signature integrity.
 */
object ApkSignerEngine {

    fun signApk(
        alignedInputApk: File,
        signedOutputApk: File,
        signingMaterial: LocalKeystoreManager.SigningMaterial,
        minSdkVersion: Int = 24
    ) {
        signedOutputApk.parentFile?.mkdirs()
        val signerConfig = ApkSigner.SignerConfig.Builder(
            "MULTISPACE",
            signingMaterial.privateKey,
            signingMaterial.certificates
        ).build()

        val signer = ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(alignedInputApk)
            .setOutputApk(signedOutputApk)
            .setMinSdkVersion(minSdkVersion)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()

        signer.sign()
    }

    fun verifyApk(apkFile: File, minSdkVersion: Int = 24): ApkVerifier.Result {
        return ApkVerifier.Builder(apkFile)
            .setMinCheckedPlatformVersion(minSdkVersion)
            .build()
            .verify()
    }
}
