package com.multispace.app.core

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.widget.Toast
import com.multispace.app.MultiSpaceApplication
import com.multispace.app.data.CloneEnvConfigEntity
import com.multispace.app.data.CloneInstanceEntity
import com.multispace.protocol.ApkMode
import com.multispace.protocol.HostBridgeContract
import com.multispace.protocol.SignatureGuard
import com.multispace.repackager.ApkRepackager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * Orchestrates standalone clone creation:
 * 1. Selects arm64 or arm32 shell template from assets/
 * 2. Renders custom/badged launcher icon PNG
 * 3. Runs ApkRepackager (AXML rewrite + 16KB ZipAlign + V1/V2/V3 apksig signing)
 * 4. Launches system PackageInstaller Session API (or detects Shizuku availability)
 */
object CloneFactory {

    data class CreateCloneParams(
        val app: InstalledAppInfo,
        val displayName: String,
        val badgeText: String,
        val apkMode: ApkMode,
        val sequenceNumber: Int
    )

    private val SEQ_SUFFIX_REGEX = Regex("\\.n(\\d+)$")

    fun generateClonePackageName(targetPkg: String, sequence: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(targetPkg.toByteArray())
            .take(4)
            .joinToString("") { "%02x".format(it) }
        return "com.ms.c.a$digest.n$sequence"
    }

    /**
     * Allocates a collision-free clone sequence number greater than any existing record
     * (and skipping any clone package already installed on the device).
     */
    fun allocateNextSequence(
        targetPkg: String,
        existingClonePackages: Collection<String>,
        isPackageInstalled: (String) -> Boolean = { false }
    ): Int {
        val usedPackages = existingClonePackages.toHashSet()
        val maxExistingSeq = existingClonePackages.mapNotNull { pkg ->
            SEQ_SUFFIX_REGEX.find(pkg)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }.maxOrNull() ?: 0
        var candidate = (maxExistingSeq + 1).coerceAtLeast(1)
        while (candidate < 10_000) {
            val pkg = generateClonePackageName(targetPkg, candidate)
            if (pkg !in usedPackages && !isPackageInstalled(pkg)) {
                return candidate
            }
            candidate++
        }
        return candidate
    }

    fun renderBadgedIconPng(drawable: Drawable, badgeText: String): ByteArray {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)

            if (badgeText.isNotBlank()) {
                val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#2563EB")
                }
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 42f
                    textAlign = Paint.Align.CENTER
                    isFakeBoldText = true
                }
                val r = RectF(size * 0.56f, size * 0.58f, size * 0.96f, size * 0.96f)
                canvas.drawRoundRect(r, 24f, 24f, badgePaint)
                val label = badgeText.take(2)
                val baseline = r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, r.centerX(), baseline, textPaint)
            }

            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
            return bos.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    fun buildAndInstallClone(
        context: Context,
        params: CreateCloneParams,
        onProgress: (Int, String) -> Unit
    ): Result<CloneInstanceEntity> {
        return runCatching {
            val abi = if (params.app.abiReport.recommendedShellAbi == "armeabi-v7a") {
                "armeabi-v7a"
            } else {
                "arm64-v8a"
            }
            val assetName = if (abi == "armeabi-v7a") "shell-arm32.apk" else "shell-arm64.apk"

            onProgress(5, "提取 $abi 独立壳模板")
            val workDir = File(context.cacheDir, "clone_build").apply { mkdirs() }
            val templateFile = File(workDir, assetName)
            context.assets.open(assetName).use { input ->
                templateFile.outputStream().use { input.copyTo(it) }
            }

            val instanceId = UUID.randomUUID().toString()
            val clonePkg = generateClonePackageName(params.app.packageName, params.sequenceNumber)
            val hostCert = SignatureGuard.getSelfCertSha256(context)
            val iconPng = renderBadgedIconPng(params.app.icon, params.badgeText)

            val iconDir = File(context.filesDir, "clone_icons").apply { mkdirs() }
            val savedIcon = File(iconDir, "$instanceId.png").apply { writeBytes(iconPng) }

            val keystoreFile = File(context.filesDir, "multispace_local_signer.p12")
            val outputApk = File(workDir, "$clonePkg.apk")

            val meta = mapOf(
                HostBridgeContract.META_TARGET_PKG to params.app.packageName,
                HostBridgeContract.META_INSTANCE_ID to instanceId,
                HostBridgeContract.META_HOST_PKG to context.packageName,
                HostBridgeContract.META_HOST_CERT_SHA256 to hostCert,
                HostBridgeContract.META_APK_MODE to params.apkMode.code.toString(),
                HostBridgeContract.META_DISPLAY_NAME to params.displayName
            )

            ApkRepackager.repackageAndSign(
                ApkRepackager.RepackageRequest(
                    templateShellApk = templateFile,
                    outputSignedApk = outputApk,
                    keystoreFile = keystoreFile,
                    clonePackageName = clonePkg,
                    displayName = params.displayName,
                    metaDataOverrides = meta,
                    customIconPngBytes = iconPng,
                    onProgress = onProgress
                )
            )

            // Launch foreground FileProvider APK installer (works reliably across Android 7~15 without BAL blocks)
            installApkViaForegroundIntent(context, outputApk)

            CloneInstanceEntity(
                instanceId = instanceId,
                clonePackageName = clonePkg,
                targetPackageName = params.app.packageName,
                displayName = params.displayName,
                iconPath = savedIcon.absolutePath,
                targetAbi = abi,
                apkMode = params.apkMode.code,
                shellCoreVersion = 100,
                isInstalled = false
            )
        }
    }

    fun installApkViaForegroundIntent(context: Context, apkFile: File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    fun installApkViaSession(context: Context, apkFile: File, clonePkg: String) {
        val installer = context.packageManager.packageInstaller
        val sessionParams = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        sessionParams.setAppPackageName(clonePkg)
        val sessionId = installer.createSession(sessionParams)
        installer.openSession(sessionId).use { session ->
            session.openWrite("clone.apk", 0, apkFile.length()).use { out ->
                apkFile.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                putExtra("clone_pkg", clonePkg)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pi = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
            session.commit(pi.intentSender)
        }
    }

    fun uninstallClone(context: Context, clonePkg: String) {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$clonePkg")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun isShizukuReady(): Boolean {
        return runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val clonePkg = intent.getStringExtra("clone_pkg").orEmpty()
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = androidx.core.content.IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java
                )
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, "独立分身安装成功！", Toast.LENGTH_SHORT).show()
                if (clonePkg.isNotBlank()) {
                    val pending = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            MultiSpaceApplication.instance.repository.onClonePackageInstalled(clonePkg)
                        } finally {
                            pending.finish()
                        }
                    }
                }
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "安装取消或失败"
                Toast.makeText(context, "分身安装未完成: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}

class PackageChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        if (!pkg.startsWith("com.ms.c.")) return
        val action = intent.action ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = MultiSpaceApplication.instance.repository
                when (action) {
                    Intent.ACTION_PACKAGE_ADDED -> repo.onClonePackageInstalled(pkg)
                    Intent.ACTION_PACKAGE_REMOVED -> {
                        val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                        if (!replacing) repo.cloneDao.setInstalled(pkg, false)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
