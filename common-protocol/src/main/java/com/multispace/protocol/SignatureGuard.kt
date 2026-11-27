package com.multispace.protocol

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * Cryptographic IPC gatekeeper ensuring that only the trusted host manager app
 * (verified by package name + signing certificate SHA-256) can invoke privileged
 * commands on a standalone clone shell's BridgeProvider.
 */
object SignatureGuard {

    fun getSelfCertSha256(context: Context): String {
        return getPackageCertSha256(context, context.packageName) ?: ""
    }

    @Suppress("DEPRECATION")
    fun getPackageCertSha256(context: Context, packageName: String): String? {
        return try {
            val pm = context.packageManager
            val certBytes: ByteArray = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo ?: return null
                val signers = if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
                signers.firstOrNull()?.toByteArray() ?: return null
            } else {
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray() ?: return null
            }
            sha256Hex(certBytes)
        } catch (_: Throwable) {
            null
        }
    }

    fun isAuthorizedHostCaller(
        callerPackage: String?,
        callerCertSha256: String?,
        expectedHostPkg: String?,
        expectedHostCertSha256: String?
    ): Boolean {
        if (callerPackage.isNullOrBlank() || callerCertSha256.isNullOrBlank()) return false
        if (expectedHostPkg.isNullOrBlank() || expectedHostCertSha256.isNullOrBlank()) return false
        return callerPackage == expectedHostPkg &&
            callerCertSha256.equals(expectedHostCertSha256, ignoreCase = true)
    }

    fun verifyCaller(
        context: Context,
        callingUid: Int,
        expectedHostPkg: String?,
        expectedHostCertSha256: String?
    ): Boolean {
        // Same-UID calls (from this exact clone shell's own processes) are always permitted
        if (callingUid == android.os.Process.myUid()) return true
        val packages = context.packageManager.getPackagesForUid(callingUid) ?: return false

        // Strictly require pinned host manager package name + host signing certificate SHA-256.
        // Never allow arbitrary sibling clones signed by the same local clone keystore.
        for (pkg in packages) {
            val callerCert = getPackageCertSha256(context, pkg) ?: continue
            if (isAuthorizedHostCaller(pkg, callerCert, expectedHostPkg, expectedHostCertSha256)) {
                return true
            }
        }
        return false
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
