package com.multispace.app.features

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Purely local simulated incoming call feature (no carrier/SMS资质 required).
 */
object FakeCallScheduler {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingRunnable: Runnable? = null

    fun launchNow(context: Context, callerName: String, callerNumber: String, region: String) {
        val callIntent = Intent(context, FakeCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("caller_name", callerName)
            putExtra("caller_number", callerNumber)
            putExtra("caller_region", region)
        }
        context.startActivity(callIntent)
    }

    fun schedule(
        context: Context,
        callerName: String,
        callerNumber: String,
        region: String,
        delaySeconds: Int
    ) {
        if (delaySeconds <= 0) {
            launchNow(context, callerName, callerNumber, region)
            return
        }
        // In-process foreground timer works cleanly across Android 12~15 without BAL restriction
        pendingRunnable?.let { mainHandler.removeCallbacks(it) }
        val appCtx = context.applicationContext
        val r = Runnable {
            runCatching { launchNow(appCtx, callerName, callerNumber, region) }
                .onFailure { postFullScreenCallNotification(appCtx, callerName, callerNumber, region) }
        }
        pendingRunnable = r
        mainHandler.postDelayed(r, delaySeconds * 1000L)

        // Also schedule AlarmManager full-screen notification backup in case process is backgrounded
        val intent = Intent(appCtx, FakeCallReceiver::class.java).apply {
            putExtra("caller_name", callerName)
            putExtra("caller_number", callerNumber)
            putExtra("caller_region", region)
        }
        val pi = PendingIntent.getBroadcast(
            appCtx,
            3001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = System.currentTimeMillis() + delaySeconds * 1000L
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        }
        Toast.makeText(context, "已预约 ${delaySeconds} 秒后模拟来电", Toast.LENGTH_SHORT).show()
    }

    fun postFullScreenCallNotification(
        context: Context,
        callerName: String,
        callerNumber: String,
        region: String
    ) {
        val channelId = "ms_fake_call_channel"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "本地模拟来电", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val callIntent = Intent(context, FakeCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("caller_name", callerName)
            putExtra("caller_number", callerNumber)
            putExtra("caller_region", region)
        }
        val pi = PendingIntent.getActivity(
            context,
            3002,
            callIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle("$callerName 来电")
            .setContentText("$callerNumber · $region")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(pi, true)
            .setAutoCancel(true)
            .build()
        nm.notify(3002, notif)
    }
}

class FakeCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.getStringExtra("caller_name") ?: "老板"
        val number = intent.getStringExtra("caller_number") ?: "138 0013 8000"
        val region = intent.getStringExtra("caller_region") ?: "上海 移动"
        runCatching {
            FakeCallScheduler.launchNow(context, name, number, region)
        }.onFailure {
            FakeCallScheduler.postFullScreenCallNotification(context, name, number, region)
        }
    }
}

class FakeCallActivity : ComponentActivity() {
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra("caller_name") ?: "老板"
        val number = intent.getStringExtra("caller_number") ?: "138 0013 8000"
        val region = intent.getStringExtra("caller_region") ?: "上海 移动"

        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(this, uri)?.apply { play() }
            vibrator = getSystemService(VIBRATOR_SERVICE) as? Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 1000), 0))
            } else {
                vibrator?.vibrate(longArrayOf(0, 800, 1000), 0)
            }
        }

        setContent {
            MaterialTheme {
                var answered by remember { mutableStateOf(false) }
                var seconds by remember { mutableIntStateOf(0) }

                LaunchedEffect(answered) {
                    if (answered) {
                        stopRinging()
                        while (true) {
                            delay(1000L)
                            seconds++
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xFF0F172A), Color(0xFF1E293B), Color(0xFF090D16))
                            )
                        )
                        .padding(horizontal = 32.dp, vertical = 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.Person,
                            contentDescription = null,
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(84.dp)
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(name, color = Color.White, fontSize = 32.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("$number · $region", color = Color(0xFF94A3B8), fontSize = 15.sp)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = if (answered) "%02d:%02d".format(seconds / 60, seconds % 60) else "正在呼入...",
                            color = if (answered) Color(0xFF4ADE80) else Color(0xFF38BDF8),
                            fontSize = 18.sp
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Button(
                            onClick = {
                                stopRinging()
                                finish()
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                            modifier = Modifier.size(76.dp)
                        ) {
                            Icon(Icons.Default.CallEnd, contentDescription = "挂断", tint = Color.White, modifier = Modifier.size(32.dp))
                        }

                        if (!answered) {
                            Button(
                                onClick = { answered = true },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                                modifier = Modifier.size(76.dp)
                            ) {
                                Icon(Icons.Default.Call, contentDescription = "接听", tint = Color.White, modifier = Modifier.size(32.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun stopRinging() {
        runCatching { ringtone?.stop() }
        runCatching { vibrator?.cancel() }
    }

    override fun onDestroy() {
        stopRinging()
        super.onDestroy()
    }
}
