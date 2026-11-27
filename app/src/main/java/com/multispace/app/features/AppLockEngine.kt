package com.multispace.app.features

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.accessibility.AccessibilityEvent
import androidx.core.app.ServiceCompat
import androidx.activity.compose.setContent
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.multispace.app.MultiSpaceApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

object AppLockPreferences {
    private const val PREFS = "ms_applock_prefs"
    private const val KEY_PIN = "pin_code"
    private const val KEY_ENABLED = "lock_enabled"
    private const val KEY_GRACE_MS = "grace_ms"

    private val unlockedUntil = ConcurrentHashMap<String, Long>()

    fun getPin(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PIN, "1234") ?: "1234"

    fun setPin(context: Context, pin: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PIN, pin).apply()
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getGraceMs(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_GRACE_MS, 60_000L)

    fun setGraceMs(context: Context, ms: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_GRACE_MS, ms).apply()
    }

    fun markUnlocked(context: Context, pkg: String) {
        unlockedUntil[pkg] = System.currentTimeMillis() + getGraceMs(context)
    }

    fun isTemporarilyUnlocked(pkg: String): Boolean {
        val exp = unlockedUntil[pkg] ?: return false
        return System.currentTimeMillis() < exp
    }

    fun triggerLockIfNeeded(context: Context, foregroundPkg: String) {
        if (!isEnabled(context)) return
        if (foregroundPkg == context.packageName) return
        if (isTemporarilyUnlocked(foregroundPkg)) return

        CoroutineScope(Dispatchers.IO).launch {
            val locked = MultiSpaceApplication.instance.database.privacyDao()
                .getAllLockedApps()
                .any { it.packageName == foregroundPkg && it.locked }
            if (locked) {
                val intent = Intent(context, LockOverlayActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("locked_pkg", foregroundPkg)
                }
                context.startActivity(intent)
            }
        }
    }
}

/** Foreground monitor polling UsageStatsManager when AccessibilityService is not enabled. */
class AppLockService : Service() {
    companion object {
        private const val CHANNEL_ID = "ms_applock_channel"
        private const val NOTIF_ID = 2001

        fun start(context: Context) {
            val intent = Intent(context, AppLockService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AppLockService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var lastForegroundPkg: String? = null

    override fun onCreate() {
        super.onCreate()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), fgsType)
        monitorJob = scope.launch {
            val usm = getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager ?: return@launch
            while (isActive) {
                val now = System.currentTimeMillis()
                val events = usm.queryEvents(now - 2500L, now)
                val ev = UsageEvents.Event()
                var topPkg: String? = null
                while (events.hasNextEvent()) {
                    events.getNextEvent(ev)
                    if (ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                        topPkg = ev.packageName
                    }
                }
                if (topPkg != null && topPkg != lastForegroundPkg) {
                    lastForegroundPkg = topPkg
                    AppLockPreferences.triggerLockIfNeeded(this@AppLockService, topPkg)
                }
                delay(700L)
            }
        }
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "应用锁守护服务", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("MultiSpace 应用锁已开启")
            .setContentText("正在守护已加锁的应用与分身")
            .setOngoing(true)
            .build()
    }
}

/** Optional low-latency AccessibilityService accelerator for AppLock. */
class AppLockAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            AppLockPreferences.triggerLockIfNeeded(this, pkg)
        }
    }

    override fun onInterrupt() {}
}

/** PIN + BiometricPrompt authentication activity for AppLock. */
class LockOverlayActivity : FragmentActivity() {

    private var lockedPkg: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lockedPkg = intent.getStringExtra("locked_pkg").orEmpty()
        val expectedPin = AppLockPreferences.getPin(this)

        setContent {
            MaterialTheme {
                var input by remember { mutableStateOf("") }
                var errorMsg by remember { mutableStateOf<String?>(null) }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0F172A))
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(52.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text("应用已锁定", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                    Text(lockedPkg, color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(24.dp))
                    Text(
                        "● ".repeat(input.length) + "○ ".repeat((expectedPin.length - input.length).coerceAtLeast(0)),
                        color = Color(0xFF38BDF8),
                        style = MaterialTheme.typography.headlineMedium
                    )
                    if (errorMsg != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(errorMsg!!, color = Color(0xFFF87171))
                    }
                    Spacer(Modifier.height(24.dp))

                    val rows = listOf(
                        listOf("1", "2", "3"),
                        listOf("4", "5", "6"),
                        listOf("7", "8", "9"),
                        listOf("BIO", "0", "DEL")
                    )
                    rows.forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { key ->
                                FilledTonalButton(
                                    onClick = {
                                        errorMsg = null
                                        when (key) {
                                            "DEL" -> if (input.isNotEmpty()) input = input.dropLast(1)
                                            "BIO" -> promptBiometric()
                                            else -> {
                                                input += key
                                                if (input.length == expectedPin.length) {
                                                    if (input == expectedPin) {
                                                        unlockAndClose()
                                                    } else {
                                                        errorMsg = "PIN 码错误，请重试"
                                                        input = ""
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    shape = CircleShape,
                                    modifier = Modifier.size(68.dp)
                                ) {
                                    when (key) {
                                        "DEL" -> Icon(Icons.Default.Backspace, contentDescription = "删除")
                                        "BIO" -> Icon(Icons.Default.Fingerprint, contentDescription = "指纹")
                                        else -> Text(key, style = MaterialTheme.typography.titleLarge)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }

                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = { goHome() }) {
                        Text("返回桌面", color = Color(0xFFCBD5E1))
                    }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                goHome()
            }
        })
        promptBiometric()
    }

    private fun promptBiometric() {
        runCatching {
            val executor = ContextCompat.getMainExecutor(this)
            val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlockAndClose()
                }
            })
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("身份验证")
                .setSubtitle("验证指纹或人脸以解锁应用")
                .setNegativeButtonText("使用 PIN 码")
                .build()
            prompt.authenticate(info)
        }
    }

    private fun unlockAndClose() {
        AppLockPreferences.markUnlocked(this, lockedPkg)
        finish()
    }

    private fun goHome() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        startActivity(home)
        finish()
    }
}
