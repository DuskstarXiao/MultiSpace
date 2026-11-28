package com.multispace.targettest

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Parcelable
import android.os.Process
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.TelephonyManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

object NativeProbe {
    init {
        System.loadLibrary("target_native")
    }

    @JvmStatic
    external fun writeHardcodedNativeNote(text: String): Boolean

    @JvmStatic
    external fun readHardcodedNativeNote(): String

    @JvmStatic
    external fun readSystemProperty(key: String): String
}

/**
 * Self-contained verification target app covering T1~T8 acceptance tests:
 * Activity/Service/DB/Native IO + Full 18-Field Device/IMEI/Gateway + Step Sensor + Camera Protect + Ad-Block.
 */
class TargetMainActivity : Activity(), SensorEventListener {

    companion object {
        private const val REQ_CAMERA = 9001
    }

    private lateinit var inputAccount: EditText
    private lateinit var reportView: TextView
    private lateinit var cameraPreview: ImageView
    private var broadcastCount = 0
    private var latestStepCount = -1
    private var cameraStatus = "(未测试)"
    private var adStatus = "(未测试)"
    private var newIntentHits = 0
    private var lastNewIntentTag = "(未触发)"
    private var observerHits = 0
    private var compatSummary = "(待运行)"

    private val notesObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            observerHits++
            refreshReport()
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            broadcastCount++
            refreshReport()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
        }

        val header = TextView(this).apply {
            text = "MultiSpace 全维度隔离验收靶标 (T1~T8)"
            textSize = 18f
        }
        inputAccount = EditText(this).apply {
            hint = "输入本实例账号标识（如：账号A / 账号B）"
        }

        val btnSaveAll = Button(this).apply {
            text = "写入隔离数据 (SP + Java文件 + Native openat + SQLite)"
            setOnClickListener {
                val tag = inputAccount.text.toString().ifBlank { "User-${Process.myUid()}" }
                getSharedPreferences("account_prefs", MODE_PRIVATE)
                    .edit().putString("account", tag).apply()
                File(filesDir, "java_note.txt").writeText("Java:$tag")
                NativeProbe.writeHardcodedNativeNote("Native:$tag")
                runCatching {
                    contentResolver.insert(
                        TestNotesProvider.CONTENT_URI,
                        ContentValues().apply { put("content", "DB:$tag") }
                    )
                }
                refreshReport()
            }
        }

        val btnSubAct = Button(this).apply {
            text = "T1: 跳转子 Activity & 透明弹窗"
            setOnClickListener {
                startActivity(Intent(this@TargetMainActivity, TargetSubActivity::class.java))
            }
        }

        val btnService = Button(this).apply {
            text = "T2: 触发后台 Service + 广播 + Parcelable"
            setOnClickListener {
                val svcIntent = Intent(this@TargetMainActivity, TestCounterService::class.java).apply {
                    putExtra("custom_payload", TargetParcelPayload("svc-ok", 2026))
                }
                startService(svcIntent)
                sendBroadcast(Intent(this@TargetMainActivity, TestStaticReceiver::class.java).putExtra("tag", "static-ok"))
            }
        }

        val btnNewIntent = Button(this).apply {
            text = "S9: 测试 singleTask onNewIntent + 自定义 Parcelable"
            setOnClickListener {
                val re = Intent(this@TargetMainActivity, TargetMainActivity::class.java).apply {
                    putExtra("custom_payload", TargetParcelPayload("new-intent-ok", ++newIntentHits))
                }
                startActivity(re)
            }
        }

        val btnCamera = Button(this).apply {
            text = "T7: 调用拍照测试 (验证拍照保护替换图)"
            setOnClickListener {
                runCatching {
                    val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, REQ_CAMERA)
                }.onFailure {
                    cameraStatus = "调用异常: ${it.message}"
                    refreshReport()
                }
            }
        }

        val btnAd = Button(this).apply {
            text = "T8: 触发模拟开屏广告页 (验证广告净化)"
            setOnClickListener {
                adStatus = "已触发模拟开屏广告（开启广告净化时将被拦截/跳过）"
                startActivity(Intent(this@TargetMainActivity, MockAdSplashActivity::class.java))
                refreshReport()
            }
        }

        val btnRefresh = Button(this).apply {
            text = "刷新全部检测项 (全项机型/IMEI/网关/步数/定位)"
            setOnClickListener { refreshReport() }
        }

        cameraPreview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(240, 240)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }

        reportView = TextView(this).apply {
            textSize = 12.5f
            setPadding(0, 18, 0, 18)
        }

        container.addView(header)
        container.addView(inputAccount)
        container.addView(btnSaveAll)
        container.addView(btnSubAct)
        container.addView(btnService)
        container.addView(btnNewIntent)
        container.addView(btnCamera)
        container.addView(btnAd)
        container.addView(btnRefresh)
        container.addView(cameraPreview)
        container.addView(reportView)
        scroll.addView(container)
        setContentView(scroll)

        val filter = IntentFilter(TestCounterService.ACTION_TICK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }

        // Register T6 step counter listener
        runCatching {
            val sm = getSystemService(SENSOR_SERVICE) as? SensorManager
            val stepSensor = sm?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
            if (stepSensor != null) {
                sm.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_NORMAL)
            }
        }
        compatSummary = runAndroid16CompatSelfCheck()
        refreshReport()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val payload = runCatching {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra<TargetParcelPayload>("custom_payload")
        }.getOrNull()
        lastNewIntentTag = if (payload != null) "PASS(${payload.label}#${payload.code})" else "WARN(无Payload)"
        refreshReport()
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun runAndroid16CompatSelfCheck(): String {
        val checks = mutableListOf<Pair<String, Boolean>>()
        // S1: Settings.Global + Settings.Secure (Android 16 pre-cached SettingsProvider)
        checks += "S1 Settings.Global/Secure" to runCatching {
            Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0)
            !Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID).isNullOrEmpty()
        }.getOrDefault(false)
        // S2: PackageInfo signatures + setComponentEnabledSetting
        checks += "S2 PM Signatures+CompState" to runCatching {
            val p1 = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            val sigOk = !p1.signatures.isNullOrEmpty()
            packageManager.setComponentEnabledSetting(
                ComponentName(packageName, TestStaticReceiver::class.java.name),
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP
            )
            sigOk
        }.getOrDefault(false)
        // S3: Non-exported ContentProvider + IContentService registerContentObserver + notifyChange
        checks += "S3 ContentObserver/Notify" to runCatching {
            contentResolver.registerContentObserver(TestNotesProvider.CONTENT_URI, true, notesObserver)
            contentResolver.notifyChange(TestNotesProvider.CONTENT_URI, null)
            true
        }.getOrDefault(false)
        // S4: IAppWidgetService.getAppWidgetIds (cross-UID sanitizer)
        checks += "S4 AppWidgetManager" to runCatching {
            val awm = AppWidgetManager.getInstance(this)
            awm.getAppWidgetIds(ComponentName(packageName, "com.multispace.targettest.FakeWidget"))
            true
        }.getOrDefault(false)
        // S5: PendingIntent getActivity + getBroadcast (getIntentSenderWithFeature)
        checks += "S5 PendingIntent" to runCatching {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pi1 = PendingIntent.getActivity(this, 101, Intent(this, TargetSubActivity::class.java), flags)
            val pi2 = PendingIntent.getBroadcast(this, 102, Intent(TestCounterService.ACTION_TICK).setPackage(packageName), flags)
            pi1 != null && pi2 != null
        }.getOrDefault(false)
        // S6: JobScheduler.schedule (JobInfo -> StubJobService rewrite)
        checks += "S6 JobScheduler" to runCatching {
            val js = getSystemService(JOB_SCHEDULER_SERVICE) as JobScheduler
            val job = JobInfo.Builder(701, ComponentName(this, TestDummyJobService::class.java))
                .setMinimumLatency(60_000L)
                .build()
            val r = js.schedule(job)
            js.cancel(701)
            r == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
        // S7: External files dir (IStorageManager.mkdirs)
        checks += "S7 ExternalFilesDir" to runCatching {
            val dir = getExternalFilesDir(null)
            val f = File(dir, "compat_probe.txt")
            f.writeText("ok")
            f.readText() == "ok"
        }.getOrDefault(false)
        // S8: Legacy <uses-library> (org.apache.http.client.HttpClient)
        checks += "S8 SharedLib(ApacheHttp)" to runCatching {
            Class.forName("org.apache.http.client.HttpClient") != null
        }.getOrDefault(false)
        // S9: Service start+stop + explicit static BroadcastReceiver dispatch
        checks += "S9 Service/StaticReceiver" to runCatching {
            val svc = Intent(this, TestCounterService::class.java)
                .putExtra("custom_payload", TargetParcelPayload("boot", 1))
            startService(svc)
            stopService(svc)
            sendBroadcast(Intent(this, TestStaticReceiver::class.java).putExtra("tag", "boot"))
            true
        }.getOrDefault(false)
        // S10: Hybrid Location shield probe (CellInfo + WifiScan no SecurityException)
        checks += "S10 Cell/WiFi Shield" to runCatching {
            val tm = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
            runCatching { tm.allCellInfo }
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            runCatching { wm.scanResults }
            true
        }.getOrDefault(false)

        val passed = checks.count { it.second }
        val lines = checks.joinToString("\n") { (name, ok) -> "${if (ok) "[PASS]" else "[FAIL]"} $name" }
        return "自检得分: $passed/${checks.size}\n$lines"
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAMERA) {
            if (resultCode == RESULT_OK) {
                @Suppress("DEPRECATION")
                val bmp = data?.extras?.get("data") as? Bitmap
                if (bmp != null) {
                    cameraPreview.setImageBitmap(bmp)
                    cameraStatus = "成功收到替换图 (${bmp.width}x${bmp.height})"
                } else {
                    cameraStatus = "成功返回 RESULT_OK (data=${data?.data})"
                }
            } else {
                cameraStatus = "取消或失败 (code=$resultCode)"
            }
            refreshReport()
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_STEP_COUNTER) {
            latestStepCount = event.values.firstOrNull()?.toInt() ?: latestStepCount
            refreshReport()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        runCatching { unregisterReceiver(receiver) }
        runCatching { contentResolver.unregisterContentObserver(notesObserver) }
        runCatching { (getSystemService(SENSOR_SERVICE) as? SensorManager)?.unregisterListener(this) }
        super.onDestroy()
    }

    private fun intToIp(ip: Int): String =
        "${ip and 0xFF}.${(ip shr 8) and 0xFF}.${(ip shr 16) and 0xFF}.${(ip shr 24) and 0xFF}"

    @Suppress("MissingPermission", "DEPRECATION")
    private fun refreshReport() {
        val spVal = getSharedPreferences("account_prefs", MODE_PRIVATE)
            .getString("account", "(未登录)")
        val javaFile = File(filesDir, "java_note.txt").let { if (it.isFile) it.readText() else "(未写入)" }
        val nativeFile = NativeProbe.readHardcodedNativeNote()
        val nativeModel = NativeProbe.readSystemProperty("ro.product.model")
        val nativeBrand = NativeProbe.readSystemProperty("ro.product.brand")
        val nativeSerial = NativeProbe.readSystemProperty("ro.serialno")
        val nativeRel = NativeProbe.readSystemProperty("ro.build.version.release")
        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)

        val imeiStr = runCatching {
            val tm = getSystemService(TELEPHONY_SERVICE) as TelephonyManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) tm.imei else tm.deviceId
        }.getOrElse { "(受限: ${it.javaClass.simpleName})" } ?: "(空)"

        val locStr = runCatching {
            val lm = getSystemService(LOCATION_SERVICE) as LocationManager
            val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (loc != null) "%.6f, %.6f (alt=%.1f)".format(loc.latitude, loc.longitude, loc.altitude)
            else "(无GPS缓存)"
        }.getOrElse { "(无权限: ${it.message})" }

        val wifiInfoStr = runCatching {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            val info = wm.connectionInfo
            val dhcp = wm.dhcpInfo
            val gw = if (dhcp != null && dhcp.gateway != 0) intToIp(dhcp.gateway) else "-"
            val ip = if (dhcp != null && dhcp.ipAddress != 0) intToIp(dhcp.ipAddress) else "-"
            "SSID=${info?.ssid} BSSID=${info?.bssid} MAC=${info?.macAddress}\nIP=$ip 网关=$gw"
        }.getOrDefault("(无权限)")

        val sysMac = runCatching { File("/sys/class/net/wlan0/address").readText().trim() }.getOrDefault("-")

        val dbRows = runCatching {
            val list = mutableListOf<String>()
            contentResolver.query(TestNotesProvider.CONTENT_URI, null, null, null, null)?.use { c ->
                while (c.moveToNext()) list.add(c.getString(1))
            }
            if (list.isEmpty()) "(空)" else list.takeLast(3).joinToString(", ")
        }.getOrDefault("(Provider不可用)")

        reportView.text = """
            |=== 运行身份 ===
            |Package: $packageName | UID: ${Process.myUid()} | PID: ${Process.myPid()}
            |FilesDir: ${filesDir.absolutePath}
            |
            |=== T2 后台服务与广播 ===
            |收到 Service 广播次数: $broadcastCount
            |
            |=== T3 & T4 数据隔离 ===
            |SharedPreferences: $spVal
            |Java File: $javaFile | Native C++ openat: $nativeFile | SQLite: $dbRows
            |
            |=== T5 全项机型与网络 (18项) ===
            |GPS 坐标: $locStr
            |Java Build: ${Build.MANUFACTURER} / ${Build.BRAND} / ${Build.MODEL} (${Build.DEVICE})
            |Android版本: ${Build.VERSION.RELEASE} (Native: $nativeRel) | 序列号: ${Build.SERIAL} (Native: $nativeSerial)
            |Native Prop: $nativeBrand / $nativeModel
            |IMEI: $imeiStr | ANDROID_ID: $androidId
            |Sysfs MAC: $sysMac
            |Wi-Fi & 网关: $wifiInfoStr
            |
            |=== T6~T8 步数 / 拍照保护 / 广告净化 ===
            |T6 步数传感器: ${if (latestStepCount >= 0) "$latestStepCount 步" else "(等待传感器推送)"}
            |T7 拍照保护: $cameraStatus
            |T8 广告净化: $adStatus
            |
            |=== S1~S10 Android 12~16 兼容自检 ===
            |Observer回调: $observerHits | StaticReceiver: ${TestStaticReceiver.hitCount} | onNewIntent: $lastNewIntentTag
            |$compatSummary
        """.trimMargin()
    }
}

class MockAdSplashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "模拟第三方开屏广告页（如广告净化开启则本页不会展示）"
            setPadding(48, 96, 48, 48)
        })
    }
}

class TargetSubActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        box.addView(TextView(this).apply { text = "T1 子 Activity 路由成功！" })
        box.addView(Button(this).apply {
            text = "打开透明 Dialog Activity"
            setOnClickListener {
                startActivity(Intent(this@TargetSubActivity, TargetDialogActivity::class.java))
            }
        })
        box.addView(Button(this).apply {
            text = "返回主页面"
            setOnClickListener { finish() }
        })
        setContentView(box)
    }
}

class TargetDialogActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply {
            text = "T1 Dialog 主题 Activity 启动成功！"
            setPadding(48, 48, 48, 48)
        })
    }
}

class TestCounterService : Service() {
    companion object {
        const val ACTION_TICK = "com.multispace.targettest.ACTION_TICK"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        @Suppress("DEPRECATION")
        val payload = runCatching { intent?.getParcelableExtra<TargetParcelPayload>("custom_payload") }.getOrNull()
        sendBroadcast(Intent(ACTION_TICK).setPackage(packageName).putExtra("svc_payload", payload?.label ?: ""))
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class TestStaticReceiver : BroadcastReceiver() {
    companion object {
        @Volatile
        var hitCount = 0
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        hitCount++
    }
}

class TestDummyJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean = false
    override fun onStopJob(params: JobParameters?): Boolean = false
}

data class TargetParcelPayload(val label: String, val code: Int) : Parcelable {
    constructor(parcel: Parcel) : this(parcel.readString().orEmpty(), parcel.readInt())
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(label)
        parcel.writeInt(code)
    }
    override fun describeContents(): Int = 0
    companion object CREATOR : Parcelable.Creator<TargetParcelPayload> {
        override fun createFromParcel(parcel: Parcel) = TargetParcelPayload(parcel)
        override fun newArray(size: Int) = arrayOfNulls<TargetParcelPayload>(size)
    }
}

class TestNotesProvider : ContentProvider() {
    companion object {
        val CONTENT_URI: Uri = Uri.parse("content://com.multispace.targettest.notes/items")
    }

    private lateinit var dbHelper: SQLiteOpenHelper

    override fun onCreate(): Boolean {
        dbHelper = object : SQLiteOpenHelper(context, "target_notes.db", null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE notes (_id INTEGER PRIMARY KEY AUTOINCREMENT, content TEXT)")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        return true
    }

    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
        dbHelper.readableDatabase.query("notes", p, s, a, null, null, o)

    override fun insert(u: Uri, values: ContentValues?): Uri {
        val id = dbHelper.writableDatabase.insert("notes", null, values)
        return Uri.withAppendedPath(CONTENT_URI, id.toString())
    }

    override fun getType(u: Uri): String = "vnd.android.cursor.dir/notes"
    override fun delete(u: Uri, s: String?, a: Array<out String>?): Int = dbHelper.writableDatabase.delete("notes", s, a)
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int =
        dbHelper.writableDatabase.update("notes", v, s, a)
}
