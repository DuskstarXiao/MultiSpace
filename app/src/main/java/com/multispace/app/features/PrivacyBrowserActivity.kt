package com.multispace.app.features

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.multispace.app.ui.MultiSpaceTheme
import kotlinx.coroutines.delay

/**
 * Built-in zero-trace Privacy Browser running in isolated `:browser` process.
 * Defers WebView cold-init until after first frame to prevent InputDispatcher ANRs,
 * and destroys cookies, storage, cache, and history automatically on exit.
 */
class PrivacyBrowserActivity : ComponentActivity() {

    private var webViewRef: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialUrl = intent.getStringExtra("url") ?: "https://m.baidu.com"

        setContent {
            MultiSpaceTheme {
                var urlInput by remember { mutableStateOf(initialUrl) }
                var progress by remember { mutableIntStateOf(0) }
                var webViewReady by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    delay(150L)
                    webViewReady = true
                }

                fun navigate(raw: String) {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) return
                    val target = when {
                        trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
                        trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
                        else -> "https://m.baidu.com/s?word=${android.net.Uri.encode(trimmed)}"
                    }
                    urlInput = target
                    webViewRef?.loadUrl(target)
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFF3F6FB))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White)
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(onClick = { finish() }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color(0xFF0F172A))
                        }
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            singleLine = true,
                            placeholder = { Text("输入网址或无痕搜索") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { navigate(urlInput) }),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = {
                            wipeTraces()
                            Toast.makeText(this@PrivacyBrowserActivity, "已焚毁全部浏览痕迹与 Cookie", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.DeleteForever, contentDescription = "一键焚毁", tint = Color(0xFFE11D48))
                        }
                    }

                    if (progress in 1..99) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth().height(3.dp)
                        )
                    }

                    if (!webViewReady) {
                        Box(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = Color(0xFF38BDF8))
                                Spacer(Modifier.height(10.dp))
                                Text("正在启动独立无痕内核...", color = Color(0xFF94A3B8))
                            }
                        }
                    } else {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                    @Suppress("DEPRECATION")
                                    settings.saveFormData = false
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            if (!url.isNullOrBlank()) urlInput = url
                                        }
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            progress = newProgress
                                        }
                                    }
                                    loadUrl(initialUrl)
                                    webViewRef = this
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White)
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { if (webViewRef?.canGoBack() == true) webViewRef?.goBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "后退", tint = Color(0xFF0F172A))
                        }
                        IconButton(onClick = { if (webViewRef?.canGoForward() == true) webViewRef?.goForward() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "前进", tint = Color(0xFF0F172A))
                        }
                        IconButton(onClick = { webViewRef?.reload() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = Color(0xFF0F172A))
                        }
                    }
                }
            }
        }
    }

    private fun wipeTraces() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            webViewRef?.clearCache(true)
            webViewRef?.clearHistory()
            webViewRef?.clearFormData()
        }
    }

    override fun onDestroy() {
        wipeTraces()
        webViewRef?.destroy()
        webViewRef = null
        super.onDestroy()
        if (isFinishing) {
            // Reclaim isolated :browser process memory & guarantee zero residual Chromium state
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                android.os.Process.killProcess(android.os.Process.myPid())
            }, 250L)
        }
    }
}
