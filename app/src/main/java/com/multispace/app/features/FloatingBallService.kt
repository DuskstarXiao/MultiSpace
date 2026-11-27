package com.multispace.app.features

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.multispace.app.MultiSpaceApplication
import com.multispace.app.core.HostDeviceSnapshot
import com.multispace.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Draggable SYSTEM_ALERT_WINDOW quick-switcher orb allowing instant switching
 * between active clones and the MultiSpace host manager.
 */
class FloatingBallService : Service() {

    companion object {
        private const val CHANNEL_ID = "ms_floating_ball"
        private const val NOTIF_ID = 2003
        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, joystickClonePkg: String? = null): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            val intent = Intent(context, FloatingBallService::class.java).apply {
                if (!joystickClonePkg.isNullOrBlank()) {
                    putExtra("joystick_clone_pkg", joystickClonePkg)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            return true
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBallService::class.java))
        }
    }

    private lateinit var wm: WindowManager
    private var rootView: LinearLayout? = null
    private var menuPanel: LinearLayout? = null
    private var joystickPanel: LinearLayout? = null
    private var joystickCoordLabel: TextView? = null
    private var joystickStepLabel: TextView? = null
    private var activeJoystickClonePkg: String? = null
    private val stepChoicesMeters = listOf(10.0, 30.0, 100.0)
    private var stepChoiceIndex = 1 // default 30m
    private var holdMoveJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), fgsType)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        attachOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val targetClone = intent?.getStringExtra("joystick_clone_pkg")
        if (!targetClone.isNullOrBlank()) {
            activeJoystickClonePkg = targetClone
            joystickPanel?.visibility = View.VISIBLE
            menuPanel?.visibility = View.GONE
            refreshJoystickLabel()
        }
        return START_STICKY
    }

    private fun attachOverlay() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 420
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val orb = TextView(this).apply {
            text = "MS"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2563EB"))
                setStroke(dp(2), Color.parseColor("#38BDF8"))
            }
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#EE0F172A"))
                setStroke(dp(1), Color.parseColor("#334155"))
            }
        }
        menuPanel = panel

        var downX = 0f
        var downY = 0f
        var initX = 0
        var initY = 0
        val tapSlop = dp(6)
        orb.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    initX = params.x; initY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (event.rawX - downX).toInt()
                    params.y = initY + (event.rawY - downY).toInt()
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (abs(event.rawX - downX) < tapSlop && abs(event.rawY - downY) < tapSlop) {
                        togglePanel()
                    }
                    true
                }
                else -> false
            }
        }

        container.addView(orb)
        container.addView(panel)
        val joy = buildJoystickPad()
        joystickPanel = joy
        container.addView(joy)
        rootView = container
        runCatching { wm.addView(container, params) }
    }

    private fun buildJoystickPad(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(156), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#EE0F172A"))
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
        }
        val title = TextView(this).apply {
            text = "摇杆 · ${stepChoicesMeters[stepChoiceIndex].toInt()}m ▾"
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#1E293B"))
            }
            setOnClickListener {
                stepChoiceIndex = (stepChoiceIndex + 1) % stepChoicesMeters.size
                text = "摇杆 · ${stepChoicesMeters[stepChoiceIndex].toInt()}m ▾"
            }
        }
        joystickStepLabel = title
        val coords = TextView(this).apply {
            text = "待绑定分身"
            textSize = 10f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(6))
        }
        joystickCoordLabel = coords

        fun dirBtn(label: String, bearingDeg: Double): TextView = TextView(this).apply {
            text = label
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(36)).apply {
                setMargins(dp(3), dp(2), dp(3), dp(2))
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#1E293B"))
            }
            setOnTouchListener { v, ev ->
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        v.alpha = 0.65f
                        holdMoveJob?.cancel()
                        holdMoveJob = scope.launch {
                            while (isActive) {
                                nudgeLocationBearing(bearingDeg)
                                delay(320L)
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.alpha = 1f
                        holdMoveJob?.cancel()
                        holdMoveJob = null
                        true
                    }
                    else -> false
                }
            }
        }

        val midRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(2))
            addView(dirBtn("←", 270.0))
            addView(TextView(this@FloatingBallService).apply {
                text = "×"
                textSize = 14f
                setTextColor(Color.parseColor("#F87171"))
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                    setMargins(dp(3), dp(2), dp(3), dp(2))
                }
                setOnClickListener {
                    holdMoveJob?.cancel()
                    box.visibility = View.GONE
                }
            })
            addView(dirBtn("→", 90.0))
        }

        box.addView(title)
        box.addView(coords)
        box.addView(dirBtn("↑", 0.0))
        box.addView(midRow)
        box.addView(dirBtn("↓", 180.0))
        return box
    }

    private fun refreshJoystickLabel() {
        val pkg = activeJoystickClonePkg ?: return
        scope.launch {
            val repo = MultiSpaceApplication.instance.repository
            val clone = repo.cloneDao.findByClonePackage(pkg) ?: return@launch
            val env = repo.cloneDao.getEnvConfig(clone.instanceId)
            withContext(Dispatchers.Main) {
                joystickCoordLabel?.text = if (env != null) {
                    "${clone.displayName}\n%.5f, %.5f".format(env.mockLatWgs84, env.mockLngWgs84)
                } else {
                    clone.displayName
                }
            }
        }
    }

    private suspend fun nudgeLocationBearing(bearingDeg: Double) {
        val repo = MultiSpaceApplication.instance.repository
        val targetPkg = activeJoystickClonePkg
            ?: repo.cloneDao.getAllClones().firstOrNull { it.isInstalled }?.clonePackageName
            ?: return
        activeJoystickClonePkg = targetPkg
        val clone = repo.cloneDao.findByClonePackage(targetPkg) ?: return
        val oldEnv = repo.cloneDao.getEnvConfig(clone.instanceId)
            ?: com.multispace.app.data.CloneEnvConfigEntity(instanceId = clone.instanceId)
        val stepMeters = stepChoicesMeters[stepChoiceIndex]
        val (newLat, newLng) = HostDeviceSnapshot.offsetCoordMeters(
            oldEnv.mockLatWgs84,
            oldEnv.mockLngWgs84,
            stepMeters,
            bearingDeg
        )
        val updated = oldEnv.copy(
            mockLocationEnabled = true,
            mockLatWgs84 = newLat,
            mockLngWgs84 = newLng,
            mockLocationLabel = "摇杆漫游 (%.5f, %.5f)".format(newLat, newLng)
        )
        repo.saveAndSyncEnvConfig(
            clone = clone,
            env = updated,
            speedMps = (stepMeters / 1.5).toFloat(),
            bearing = bearingDeg.toFloat()
        )
        withContext(Dispatchers.Main) {
            joystickCoordLabel?.text = "${clone.displayName}\n%.5f, %.5f".format(newLat, newLng)
        }
    }

    private fun togglePanel() {
        val panel = menuPanel ?: return
        if (panel.visibility == View.VISIBLE) {
            panel.visibility = View.GONE
            return
        }
        panel.removeAllViews()
        scope.launch {
            val clones = MultiSpaceApplication.instance.database.cloneDao()
                .getAllClones()
                .filter { it.isInstalled }
                .take(5)
            withContext(Dispatchers.Main) {
                addMenuButton(panel, "打开 MultiSpace 主页") {
                    startActivity(Intent(this@FloatingBallService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    panel.visibility = View.GONE
                }
                addMenuButton(panel, if (joystickPanel?.visibility == View.VISIBLE) "隐藏虚拟摇杆" else "显示虚拟摇杆") {
                    val jp = joystickPanel
                    if (jp != null) {
                        jp.visibility = if (jp.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        if (jp.visibility == View.VISIBLE) refreshJoystickLabel()
                    }
                    panel.visibility = View.GONE
                }
                clones.forEach { clone ->
                    addMenuButton(panel, "启动: ${clone.displayName}") {
                        packageManager.getLaunchIntentForPackage(clone.clonePackageName)?.let {
                            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(it)
                        }
                        panel.visibility = View.GONE
                    }
                }
                panel.visibility = View.VISIBLE
            }
        }
    }

    private fun addMenuButton(parent: LinearLayout, title: String, onClick: () -> Unit) {
        val tv = TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(16, 14, 16, 14)
            setOnClickListener { onClick() }
        }
        parent.addView(tv)
    }

    override fun onDestroy() {
        isRunning = false
        holdMoveJob?.cancel()
        rootView?.let { runCatching { wm.removeView(it) } }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "悬浮快捷球", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("MultiSpace 悬浮快捷球")
            .setContentText("点击悬浮球可一键切换独立分身")
            .setOngoing(true)
            .build()
    }
}
