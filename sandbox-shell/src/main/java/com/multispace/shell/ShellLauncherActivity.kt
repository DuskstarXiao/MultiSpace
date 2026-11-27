package com.multispace.shell

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.multispace.engine.VirtualCore
import java.util.concurrent.Executors

/**
 * Lightweight native splash entry point for every standalone clone shell.
 * Boots the target app inside the sandbox process pool and exits cleanly.
 */
class ShellLauncherActivity : Activity() {

    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var statusView: TextView
    private lateinit var retryButton: Button
    private lateinit var progressBar: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(64, 64, 64, 64)
        }

        val title = TextView(this).apply {
            text = applicationInfo.loadLabel(packageManager)
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        progressBar = ProgressBar(this).apply {
            setPadding(0, 32, 0, 32)
        }
        statusView = TextView(this).apply {
            text = "正在初始化隔离沙箱..."
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        }
        retryButton = Button(this).apply {
            text = "重试启动"
            visibility = Button.GONE
            setOnClickListener { bootTarget() }
        }

        root.addView(title)
        root.addView(progressBar)
        root.addView(statusView)
        root.addView(retryButton)
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#0F172A"))
            addView(root)
        }
        setContentView(scroll)

        val core = VirtualCore.get() ?: VirtualCore.initInAttachBaseContext(applicationContext)
        val recentCrash = core.envStore.readLastCrash()
        val crashTs = recentCrash.lineSequence().firstOrNull { it.startsWith("Time:") }
            ?.removePrefix("Time:")?.trim()?.toLongOrNull() ?: 0L
        val crashedJustNow = recentCrash.isNotBlank() && (System.currentTimeMillis() - crashTs) < 45_000L

        if (crashedJustNow) {
            progressBar.visibility = Button.GONE
            retryButton.visibility = Button.VISIBLE
            statusView.gravity = Gravity.START
            statusView.textSize = 11f
            statusView.setTextIsSelectable(true)
            statusView.text = "检测到该分身上次运行发生崩溃（可截图或长按复制以下堆栈）：\n\n${recentCrash.take(3500)}"
            val copyBtn = Button(this).apply {
                text = "复制崩溃堆栈"
                setOnClickListener {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("MultiSpaceCrash", recentCrash))
                    android.widget.Toast.makeText(this@ShellLauncherActivity, "已复制崩溃堆栈到剪贴板", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            root.addView(copyBtn)
            retryButton.text = "清除记录并重试启动"
            retryButton.setOnClickListener {
                core.envStore.clearLastCrash()
                copyBtn.visibility = Button.GONE
                statusView.gravity = Gravity.CENTER
                statusView.textSize = 14f
                bootTarget()
            }
        } else {
            bootTarget()
        }
    }

    private fun bootTarget() {
        retryButton.visibility = Button.GONE
        progressBar.visibility = ProgressBar.VISIBLE
        statusView.text = "正在装载隔离环境与目标应用..."

        executor.execute {
            val core = VirtualCore.get() ?: VirtualCore.initInAttachBaseContext(applicationContext)
            val result = core.launchTargetMainActivity(this)
            runOnUiThread {
                if (result.isSuccess) {
                    finish()
                } else {
                    progressBar.visibility = ProgressBar.GONE
                    retryButton.visibility = Button.VISIBLE
                    statusView.text = "启动失败：\n${result.exceptionOrNull()?.message ?: "未知错误"}\n\n" +
                        "分身包名: $packageName\n目标包名: ${core.targetPackageName.ifBlank { "(未配置)" }}"
                }
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
