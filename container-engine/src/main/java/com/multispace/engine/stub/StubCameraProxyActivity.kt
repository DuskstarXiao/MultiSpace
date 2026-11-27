package com.multispace.engine.stub

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import com.multispace.engine.VirtualCore
import java.io.ByteArrayOutputStream

/**
 * Container-scoped Camera Privacy Shield Activity (拍照保护 / 自定义相机内容).
 * Intercepts MediaStore.ACTION_IMAGE_CAPTURE inside the clone sandbox and cleanly delivers
 * the user's configured local photo to EXTRA_OUTPUT or result thumbnail data.
 */
class StubCameraProxyActivity : Activity() {

    companion object {
        private const val TAG = "MS_CameraProtect"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val core = VirtualCore.get()
            val customFile = core?.envStore?.cameraProtectImageFile
            val bmp: Bitmap = if (customFile != null && customFile.isFile && customFile.length() > 128) {
                BitmapFactory.decodeFile(customFile.absolutePath) ?: createDefaultPrivacyBitmap()
            } else {
                createDefaultPrivacyBitmap()
            }

            val outUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableExtra(MediaStore.EXTRA_OUTPUT)
            }

            val resultIntent = Intent()
            if (outUri != null) {
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, bos)
                val jpegBytes = bos.toByteArray()
                contentResolver.openOutputStream(outUri, "w")?.use { os ->
                    os.write(jpegBytes)
                    os.flush()
                }
                resultIntent.data = outUri
                Log.i(TAG, "Delivered custom camera protect photo to EXTRA_OUTPUT: $outUri (${jpegBytes.size}B)")
            }

            // Also attach standard thumbnail extra for apps reading data.extras["data"]
            val maxDim = 320f
            val scale = minOf(maxDim / bmp.width.coerceAtLeast(1), maxDim / bmp.height.coerceAtLeast(1), 1f)
            val thumb = Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true
            )
            resultIntent.putExtra("data", thumb)
            if (thumb !== bmp) bmp.recycle()

            val total = core?.envStore?.incrementStat("camera_intercepts", 1) ?: 1
            Log.i(TAG, "Camera Protect interception completed (total=$total)")
            setResult(RESULT_OK, resultIntent)
        } catch (t: Throwable) {
            Log.w(TAG, "Camera protect delivery failed", t)
            setResult(RESULT_CANCELED)
        } finally {
            finish()
        }
    }

    private fun createDefaultPrivacyBitmap(): Bitmap {
        val w = 720
        val h = 960
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#0F172A"))
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") }
        c.drawRoundRect(60f, 240f, w - 60f, 720f, 36f, 36f, cardPaint)
        val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            textSize = 46f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            textSize = 30f
            textAlign = Paint.Align.CENTER
        }
        c.drawText("MultiSpace 拍照保护", w / 2f, 430f, accent)
        c.drawText("已屏蔽实时摄像头画面", w / 2f, 510f, sub)
        c.drawText("可在主控端选择自定义本地替换图", w / 2f, 570f, sub)
        return bmp
    }
}
