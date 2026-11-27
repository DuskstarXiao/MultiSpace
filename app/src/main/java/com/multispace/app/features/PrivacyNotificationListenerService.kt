package com.multispace.app.features

import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.multispace.app.MultiSpaceApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Intercepts notifications from apps/clones flagged with `hideNotification = true`,
 * removes the original sensitive content, and displays a masked placeholder notification.
 */
class PrivacyNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val MASKED_CHANNEL_ID = "ms_masked_notifs"
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg == packageName) return

        CoroutineScope(Dispatchers.IO).launch {
            val match = MultiSpaceApplication.instance.database.privacyDao()
                .getAllLockedApps()
                .firstOrNull { it.packageName == pkg && it.hideNotification }
                ?: return@launch

            cancelNotification(sbn.key)
            postMaskedNotification(match.appName)
        }
    }

    private fun postMaskedNotification(appLabel: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(MASKED_CHANNEL_ID, "隐私消息提醒", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val notif = NotificationCompat.Builder(this, MASKED_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("收到一条新消息")
            .setContentText("来自受保护应用 ($appLabel) · 内容已隐藏")
            .setAutoCancel(true)
            .build()
        nm.notify(appLabel.hashCode(), notif)
    }
}
