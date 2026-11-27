package com.multispace.app.features

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multispace.app.MultiSpaceApplication
import com.multispace.app.core.HostBridgeClient
import com.multispace.app.core.XposedModuleInfo
import com.multispace.app.core.XposedModuleScanner
import com.multispace.app.ui.MsColors
import com.multispace.app.ui.MultiSpaceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen Xposed & Sandbox Extension Module Manager.
 * Manages per-clone built-in + external Xposed module APKs (xposedmodule=true + assets/xposed_init)
 * and fetches live XposedBridge execution logs directly from the target clone container.
 */
class XposedModulesActivity : ComponentActivity() {

    companion object {
        const val EXTRA_CLONE_ID = "clone_id"
    }

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialCloneId = intent.getStringExtra(EXTRA_CLONE_ID)
        val repo = MultiSpaceApplication.instance.repository

        setContent {
            MultiSpaceTheme {
                val scope = rememberCoroutineScope()
                val clones by repo.observeClones().collectAsState(initial = emptyList())
                val envConfigs by repo.observeEnvConfigs().collectAsState(initial = emptyList())

                var selectedId by remember(clones) {
                    mutableStateOf(
                        initialCloneId?.takeIf { id -> clones.any { it.instanceId == id } }
                            ?: clones.firstOrNull()?.instanceId
                            ?: ""
                    )
                }
                val selectedClone = clones.firstOrNull { it.instanceId == selectedId } ?: clones.firstOrNull()
                val env = envConfigs.firstOrNull { it.instanceId == selectedClone?.instanceId }
                val enabledSet = remember(env?.xposedModulesCsv) {
                    env?.xposedModulesCsv
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotEmpty() }
                        ?.toSet()
                        ?: emptySet()
                }

                val builtInModules = remember { XposedModuleScanner.builtInModules() }
                var externalModules by remember { mutableStateOf<List<XposedModuleInfo>>(emptyList()) }
                var logOutput by remember { mutableStateOf("点击「拉取模块运行日志」可查看该分身内 XposedBridge.log 实时记录。") }

                fun scanExternal() {
                    scope.launch(Dispatchers.IO) {
                        val list = XposedModuleScanner.scanInstalledExternalModules(this@XposedModulesActivity)
                        withContext(Dispatchers.Main) { externalModules = list }
                    }
                }

                LaunchedEffect(Unit) { scanExternal() }

                fun toggleModule(mod: XposedModuleInfo, checked: Boolean) {
                    val clone = selectedClone ?: return
                    scope.launch(Dispatchers.IO) {
                        val res = repo.setCloneXposedModule(clone, mod.id, checked)
                        withContext(Dispatchers.Main) {
                            val msg = if (res.isSuccess) {
                                "${if (checked) "已启用" else "已停用"}「${mod.name}」（冷启动分身生效）"
                            } else {
                                "配置已保存（分身安装后自动生效）"
                            }
                            Toast.makeText(this@XposedModulesActivity, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                fun fetchLogs() {
                    val clone = selectedClone ?: return
                    scope.launch(Dispatchers.IO) {
                        val res = HostBridgeClient.getXposedLogs(this@XposedModulesActivity, clone.clonePackageName)
                        withContext(Dispatchers.Main) {
                            logOutput = res.getOrElse { "读取日志失败: ${it.message}" }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MsColors.Canvas)
                ) {
                    // Clean top app bar
                    Surface(color = Color.White, shadowElevation = 2.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { finish() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = MsColors.TextPrimary)
                            }
                            Column(Modifier.weight(1f)) {
                                Text("扩展模块与 Xposed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    "免 Root 独立容器作用域管理 · 支持标准 Xposed API",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MsColors.TextSecondary
                                )
                            }
                            IconButton(onClick = { scanExternal(); fetchLogs() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "重新扫描", tint = MsColors.Primary)
                            }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Engine Status Banner
                        item {
                            Card(
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MsColors.VioletSoft),
                                border = BorderStroke(1.dp, MsColors.Violet.copy(alpha = 0.25f))
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MsColors.Violet),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Extension, null, tint = Color.White)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "MultiSpace Xposed 16KB 兼容引擎",
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF4C1D95)
                                        )
                                        Text(
                                            "支持标准 IXposedHookLoadPackage / XC_MethodHook / XposedHelpers，按分身独立开启，不破坏 Android 15/16 16KB 页对齐。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF6D28D9)
                                        )
                                    }
                                }
                            }
                        }

                        if (selectedClone == null) {
                            item {
                                Card(
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White)
                                ) {
                                    Text(
                                        "请先在「分身空间」创建至少一个分身，再为其分配 Xposed 模块作用域。",
                                        modifier = Modifier.padding(16.dp),
                                        color = MsColors.TextSecondary
                                    )
                                }
                            }
                        } else {
                            // Clone Scope Selector
                            item {
                                Text("选择目标分身作用域（已启用 ${enabledSet.size} 项）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    clones.forEach { clone ->
                                        FilterChip(
                                            selected = clone.instanceId == selectedClone.instanceId,
                                            onClick = { selectedId = clone.instanceId },
                                            label = { Text(clone.displayName) }
                                        )
                                    }
                                }
                            }

                            // Built-in Modules
                            item {
                                Text("内置免 Root 模块（即开即用）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            }
                            items(builtInModules, key = { it.id }) { mod ->
                                ModuleCard(
                                    mod = mod,
                                    checked = enabledSet.contains(mod.id),
                                    onCheckedChange = { toggleModule(mod, it) }
                                )
                            }

                            // External Installed Xposed Module APKs
                            item {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "本机已安装外部 Xposed 模块 (${externalModules.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (externalModules.isEmpty()) {
                                item {
                                    Card(
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = Color.White),
                                        border = BorderStroke(1.dp, MsColors.CardBorder)
                                    ) {
                                        Text(
                                            "暂未检测到第三方 Xposed 模块 APK。在手机安装任意声明 xposedmodule=true 与 assets/xposed_init 的模块后，点击右上角刷新即可自动识别并按分身勾选加载。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MsColors.TextSecondary,
                                            modifier = Modifier.padding(14.dp)
                                        )
                                    }
                                }
                            } else {
                                items(externalModules, key = { it.id }) { mod ->
                                    ModuleCard(
                                        mod = mod,
                                        checked = enabledSet.contains(mod.id),
                                        onCheckedChange = { toggleModule(mod, it) }
                                    )
                                }
                            }

                            // Live Xposed Log Viewer + Relaunch button
                            item {
                                Card(
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    border = BorderStroke(1.dp, MsColors.CardBorder)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Terminal, null, tint = MsColors.Primary)
                                            Spacer(Modifier.width(8.dp))
                                            Text("分身内 Xposed 运行日志", fontWeight = FontWeight.Bold)
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = { fetchLogs() },
                                                modifier = Modifier.weight(1f)
                                            ) { Text("拉取模块运行日志") }
                                            Button(
                                                onClick = {
                                                    scope.launch(Dispatchers.IO) {
                                                        HostBridgeClient.forceStop(this@XposedModulesActivity, selectedClone.clonePackageName)
                                                        kotlinx.coroutines.delay(350L)
                                                        repo.launchClone(selectedClone)
                                                    }
                                                },
                                                enabled = selectedClone.isInstalled,
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("重启分身生效")
                                            }
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = Color(0xFF0F172A),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = logOutput,
                                                color = Color(0xFF86EFAC),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                lineHeight = 16.sp,
                                                modifier = Modifier.padding(12.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            item { Spacer(Modifier.height(24.dp)) }
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun ModuleCard(
    mod: XposedModuleInfo,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val bmp: ImageBitmap? = remember(mod.id) {
        mod.icon?.let { d ->
            runCatching {
                val b = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                d.setBounds(0, 0, 72, 72)
                d.draw(c)
                b.asImageBitmap()
            }.getOrNull()
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, if (checked) MsColors.Violet.copy(alpha = 0.5f) else MsColors.CardBorder)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (bmp != null) {
                Image(bitmap = bmp, contentDescription = null, modifier = Modifier.size(42.dp).clip(RoundedCornerShape(10.dp)))
            } else {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (checked) MsColors.VioletSoft else MsColors.PrimarySoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Extension,
                        contentDescription = null,
                        tint = if (checked) MsColors.Violet else MsColors.Primary
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(mod.name, fontWeight = FontWeight.SemiBold, color = MsColors.TextPrimary)
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (mod.isBuiltIn) MsColors.EmeraldSoft else MsColors.SkySoft
                    ) {
                        Text(
                            mod.version,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (mod.isBuiltIn) MsColors.Emerald else MsColors.Sky,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(mod.description, style = MaterialTheme.typography.bodySmall, color = MsColors.TextSecondary)
            }
            Spacer(Modifier.width(8.dp))
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}
