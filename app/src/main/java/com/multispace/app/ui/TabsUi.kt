package com.multispace.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multispace.app.core.CloneFactory
import com.multispace.app.core.CoordTransform
import com.multispace.app.core.HostBridgeClient
import com.multispace.app.core.HostDeviceSnapshot
import com.multispace.app.core.InstalledAppInfo
import com.multispace.app.core.MapLayer
import com.multispace.app.data.CloneEnvConfigEntity
import com.multispace.app.data.CloneInstanceEntity
import com.multispace.app.data.VaultItemEntity
import com.multispace.app.features.AppLockPreferences
import com.multispace.app.features.CamouflageManager
import com.multispace.app.features.CamouflageMode
import com.multispace.app.features.FakeCallScheduler
import com.multispace.app.features.FloatingBallService
import com.multispace.app.features.InteractiveTileMap
import com.multispace.app.features.PrivacyBrowserActivity
import com.multispace.app.features.PrivateNotesActivity
import com.multispace.app.features.RouteSimulatorService
import com.multispace.app.features.XposedModulesActivity
import com.multispace.protocol.ApkMode
import com.multispace.protocol.DeviceProfile
import com.multispace.protocol.SandboxKernelMode
import com.multispace.protocol.SignatureGuard
import java.io.File

// =========================================================================
// TAB 1: 分身空间（旗舰级轻盈视觉 + 5 宫格快捷入口 + 1 键创建 + 卡片直达地图/摇杆/Xposed）
// =========================================================================
@Composable
fun ClonesTab(
    vm: MultiSpaceViewModel,
    onOpenMapForClone: (CloneInstanceEntity) -> Unit,
    onOpenRouteForClone: (CloneInstanceEntity) -> Unit,
    onOpenEnvForClone: (CloneInstanceEntity?, String) -> Unit,
    onJumpToPrivacy: () -> Unit,
    onRequestBackupExport: (CloneInstanceEntity) -> Unit,
    onRequestBackupImport: (CloneInstanceEntity) -> Unit
) {
    val ctx = LocalContext.current
    val clones by vm.clones.collectAsState()
    val envConfigs by vm.envConfigs.collectAsState()
    val statuses by vm.runtimeStatuses.collectAsState()
    val progress by vm.creationProgress.collectAsState()
    var showCreateDialog by remember { mutableStateOf(false) }
    var showKernelDialog by remember { mutableStateOf(false) }
    var managingClone by remember { mutableStateOf<CloneInstanceEntity?>(null) }

    val activeCount = statuses.values.count { it.runningPids.isNotEmpty() }
    val preferredKernel by vm.preferredKernelMode.collectAsState()
    val activeKernelMode = envConfigs.firstOrNull()?.kernelMode?.let { SandboxKernelMode.fromId(it) }
        ?: preferredKernel

    Box(modifier = Modifier.fillMaxSize().background(MsColors.Canvas)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Flagship Royal-Blue Gradient Hero Header
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(bottomStart = 26.dp, bottomEnd = 26.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF1D4ED8), Color(0xFF2563EB), Color(0xFF0EA5E9))
                            )
                        )
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    "MultiSpace 多开空间",
                                    color = Color.White,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "16KB 独立 Release 壳 · 零广告 · 支持 Xposed 与地图选点",
                                    color = Color.White.copy(alpha = 0.85f),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.18f)
                            ) {
                                IconButton(onClick = { vm.refreshClonesAndStatuses() }) {
                                    Icon(Icons.Default.Refresh, contentDescription = "刷新状态", tint = Color.White)
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HeroPill("分身总数 ${clones.size}")
                            HeroPill("运行中 $activeCount")
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = Color.White.copy(alpha = 0.28f),
                                modifier = Modifier.clickable { showKernelDialog = true }
                            ) {
                                Text(
                                    text = "${activeKernelMode.shortBadge} ▾",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Flagship 2x4 (8-Core Capability) Quick-Action Matrix — all major features visible at 1 glance
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, MsColors.CardBorder),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            QuickBadgeItem("地图选点", Icons.Default.Map, MsColors.Emerald, MsColors.EmeraldSoft) {
                                val first = clones.firstOrNull()
                                if (first != null) onOpenMapForClone(first)
                                else Toast.makeText(ctx, "请先添加一个分身", Toast.LENGTH_SHORT).show()
                            }
                            QuickBadgeItem("线路模拟", Icons.Default.Route, MsColors.Primary, MsColors.PrimarySoft) {
                                val first = clones.firstOrNull()
                                if (first != null) onOpenRouteForClone(first)
                                else Toast.makeText(ctx, "请先添加一个分身", Toast.LENGTH_SHORT).show()
                            }
                            QuickBadgeItem("全项机型", Icons.Default.PhoneAndroid, MsColors.Violet, MsColors.VioletSoft) {
                                onOpenEnvForClone(clones.firstOrNull(), "DEVICE")
                            }
                            QuickBadgeItem("WiFi保护", Icons.Default.Wifi, MsColors.Sky, MsColors.SkySoft) {
                                onOpenEnvForClone(clones.firstOrNull(), "WIFI")
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            QuickBadgeItem("拍照保护", Icons.Default.CameraAlt, MsColors.Rose, MsColors.RoseSoft) {
                                onOpenEnvForClone(clones.firstOrNull(), "GUARD")
                            }
                            QuickBadgeItem("步数修改", Icons.Default.DirectionsWalk, MsColors.Emerald, MsColors.EmeraldSoft) {
                                onOpenEnvForClone(clones.firstOrNull(), "GUARD")
                            }
                            QuickBadgeItem("广告净化", Icons.Default.Block, MsColors.Amber, MsColors.AmberSoft) {
                                onOpenEnvForClone(clones.firstOrNull(), "GUARD")
                            }
                            QuickBadgeItem("Xposed", Icons.Default.Extension, MsColors.Violet, MsColors.VioletSoft) {
                                ctx.startActivity(Intent(ctx, XposedModulesActivity::class.java))
                            }
                        }
                    }
                }
            }

            // 3. Prominent Add Clone Banner
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clickable {
                            vm.scanInstalledApps()
                            showCreateDialog = true
                        },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MsColors.PrimarySoft),
                    border = BorderStroke(1.dp, MsColors.Primary.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MsColors.Primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (clones.isEmpty()) "添加第一个分身" else "添加新分身",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MsColors.PrimaryDark
                            )
                            Text(
                                "一键秒建独立分身 · 默认 1:1 克隆当前手机真实环境",
                                style = MaterialTheme.typography.bodySmall,
                                color = MsColors.TextSecondary
                            )
                        }
                    }
                }
            }

            if (progress.active) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, MsColors.CardBorder)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                            Text("${progress.stage} (${progress.percent}%)", fontWeight = FontWeight.SemiBold, color = MsColors.Primary)
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { progress.percent / 100f },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                            )
                        }
                    }
                }
            }

            if (clones.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, MsColors.CardBorder)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 44.dp, horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier.size(64.dp).clip(CircleShape).background(MsColors.PrimarySoft),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Layers, null, modifier = Modifier.size(34.dp), tint = MsColors.Primary)
                            }
                            Spacer(Modifier.height(12.dp))
                            Text("还没有创建分身", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "点击上方「添加第一个分身」选择任意应用，一键拥有独立数据、真实本机环境、高德地图选点与 Xposed 模块支持",
                                style = MaterialTheme.typography.bodySmall,
                                color = MsColors.TextSecondary
                            )
                        }
                    }
                }
            } else {
                items(clones, key = { it.instanceId }) { clone ->
                    val env = envConfigs.firstOrNull { it.instanceId == clone.instanceId }
                    Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                        CloneCard(
                            clone = clone,
                            env = env,
                            status = statuses[clone.clonePackageName],
                            onLaunch = { vm.launchClone(clone) },
                            onOpenMap = { onOpenMapForClone(clone) },
                            onOpenJoystick = {
                                if (Settings.canDrawOverlays(ctx)) {
                                    FloatingBallService.start(ctx, joystickClonePkg = clone.clonePackageName)
                                    vm.launchClone(clone)
                                } else {
                                    ctx.startActivity(
                                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            },
                            onOpenXposed = {
                                ctx.startActivity(
                                    Intent(ctx, XposedModulesActivity::class.java)
                                        .putExtra(XposedModulesActivity.EXTRA_CLONE_ID, clone.instanceId)
                                )
                            },
                            onForceStop = { vm.forceStopClone(clone) },
                            onOpenMore = { managingClone = clone }
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                vm.scanInstalledApps()
                showCreateDialog = true
            },
            containerColor = MsColors.Primary,
            contentColor = Color.White,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "创建分身")
        }
    }

    if (showCreateDialog) {
        CreateCloneDialog(
            vm = vm,
            onDismiss = { showCreateDialog = false },
            onConfirm = { app, name, badge, mode, fineTune ->
                showCreateDialog = false
                vm.createClone(app, name, badge, mode, fineTuneOnHost = fineTune)
            }
        )
    }

    if (showKernelDialog) {
        KernelSwitchDialog(
            currentMode = activeKernelMode,
            onDismiss = { showKernelDialog = false },
            onSelect = { mode ->
                showKernelDialog = false
                vm.applyKernelMode(mode, targetClone = null)
            }
        )
    }

    managingClone?.let { clone ->
        AlertDialog(
            onDismissRequest = { managingClone = null },
            title = { Text("管理「${clone.displayName}」", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "壳包名：${clone.clonePackageName}\n原包名：${clone.targetPackageName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MsColors.TextSecondary
                    )
                    HorizontalDivider(color = MsColors.Divider)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { managingClone = null; onOpenEnvForClone(clone, "ALL") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Tune, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("全项配置")
                        }
                        OutlinedButton(
                            onClick = { managingClone = null; onOpenRouteForClone(clone) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Route, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("线路跑图")
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { managingClone = null; vm.pinCloneShortcut(clone) },
                            enabled = clone.isInstalled,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.AddToHomeScreen, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("桌面图标")
                        }
                        OutlinedButton(
                            onClick = { managingClone = null; vm.forceStopClone(clone) },
                            enabled = clone.isInstalled,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Stop, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("强停进程")
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { managingClone = null; onRequestBackupExport(clone) },
                            enabled = clone.isInstalled,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Backup, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导出备份")
                        }
                        OutlinedButton(
                            onClick = { managingClone = null; onRequestBackupImport(clone) },
                            enabled = clone.isInstalled,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Restore, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("导入恢复")
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { managingClone = null; vm.applyRealDeviceMirror(clone) },
                            modifier = Modifier.weight(1f)
                        ) { Text("还原为本机环境") }
                        OutlinedButton(
                            onClick = { managingClone = null; vm.deleteCloneRecord(clone) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Delete, null, tint = MsColors.Rose, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("卸载分身", color = MsColors.Rose)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { managingClone = null }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun HeroPill(text: String) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.White.copy(alpha = 0.20f)
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun QuickBadgeItem(
    title: String,
    icon: ImageVector,
    tint: Color,
    bg: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(44.dp).clip(CircleShape).background(bg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(title, style = MaterialTheme.typography.labelSmall, color = MsColors.TextPrimary, maxLines = 1)
    }
}

@Composable
private fun StatusBadge(text: String, fg: Color, bg: Color) {
    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
        Text(
            text = text,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private val cloneIconMemCache = ConcurrentHashMap<String, ImageBitmap>()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CloneCard(
    clone: CloneInstanceEntity,
    env: CloneEnvConfigEntity?,
    status: HostBridgeClient.CloneRuntimeStatus?,
    onLaunch: () -> Unit,
    onOpenMap: () -> Unit,
    onOpenJoystick: () -> Unit,
    onOpenXposed: () -> Unit,
    onForceStop: () -> Unit,
    onOpenMore: () -> Unit
) {
    val iconBmp by produceState<ImageBitmap?>(initialValue = cloneIconMemCache[clone.iconPath], key1 = clone.iconPath) {
        if (value == null && clone.iconPath.isNotBlank()) {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(clone.iconPath)
                    if (f.isFile) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
                }.getOrNull()
            }
            if (loaded != null) {
                cloneIconMemCache[clone.iconPath] = loaded
                value = loaded
            }
        }
    }
    val runningCount = status?.runningPids?.size ?: 0
    val sizeKb = (status?.dataBytes ?: 0L) / 1024L
    val modCount = env?.xposedModulesCsv?.split(',')?.count { it.isNotBlank() } ?: 0
    val (envLabel, envFg, envBg) = when {
        env == null || (!env.mockLocationEnabled && !env.deviceMockEnabled && !env.wifiMockEnabled) ->
            Triple("克隆本机", MsColors.Primary, MsColors.PrimarySoft)
        env.envMode == "FINETUNE" ->
            Triple("本机微调", MsColors.Violet, MsColors.VioletSoft)
        else ->
            Triple("自定义环境", MsColors.Amber, MsColors.AmberSoft)
    }

    Card(
        modifier = Modifier.fillMaxWidth().clickable(enabled = clone.isInstalled, onClick = onLaunch),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, MsColors.CardBorder),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val bmp = iconBmp
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MsColors.PrimarySoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Layers, contentDescription = null, tint = MsColors.Primary)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        clone.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MsColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!clone.isInstalled) {
                            StatusBadge("待确认安装", MsColors.Amber, MsColors.AmberSoft)
                        } else if (runningCount > 0) {
                            StatusBadge("● 运行中($runningCount)", MsColors.Emerald, MsColors.EmeraldSoft)
                        } else {
                            StatusBadge("已休眠 · ${sizeKb}KB", MsColors.TextSecondary, MsColors.Canvas)
                        }
                        StatusBadge(envLabel, envFg, envBg)
                        if (env?.mockLocationEnabled == true) {
                            StatusBadge("定位已开", MsColors.Sky, MsColors.SkySoft)
                        }
                        if (env?.wifiProtectEnabled == true || env?.wifiMockEnabled == true) {
                            StatusBadge("WiFi保护", MsColors.Sky, MsColors.SkySoft)
                        }
                        if (env?.cameraProtectEnabled == true) {
                            StatusBadge("拍照保护", MsColors.Rose, MsColors.RoseSoft)
                        }
                        if (env?.stepMockEnabled == true) {
                            StatusBadge("步数${env.stepTargetCount}", MsColors.Emerald, MsColors.EmeraldSoft)
                        }
                        if (env?.adBlockEnabled == true) {
                            StatusBadge("去广告", MsColors.Amber, MsColors.AmberSoft)
                        }
                        if (modCount > 0) {
                            StatusBadge("Xposed($modCount)", MsColors.Violet, MsColors.VioletSoft)
                        }
                    }
                }
                if (runningCount > 0) {
                    IconButton(onClick = onForceStop) {
                        Icon(Icons.Default.Stop, contentDescription = "强停", tint = MsColors.Rose)
                    }
                }
                Button(
                    onClick = onLaunch,
                    enabled = clone.isInstalled,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MsColors.Primary)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text("启动", fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MsColors.Divider)
            Spacer(Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onOpenMap) {
                    Icon(Icons.Default.LocationOn, null, modifier = Modifier.size(16.dp), tint = MsColors.Emerald)
                    Spacer(Modifier.width(3.dp))
                    Text("地图定位", color = MsColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onOpenJoystick, enabled = clone.isInstalled) {
                    Icon(Icons.Default.Gamepad, null, modifier = Modifier.size(16.dp), tint = MsColors.Sky)
                    Spacer(Modifier.width(3.dp))
                    Text("摇杆", color = MsColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onOpenXposed) {
                    Icon(Icons.Default.Extension, null, modifier = Modifier.size(16.dp), tint = MsColors.Violet)
                    Spacer(Modifier.width(3.dp))
                    Text("Xposed", color = MsColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onOpenMore) {
                    Icon(Icons.Default.MoreHoriz, null, modifier = Modifier.size(16.dp), tint = MsColors.TextSecondary)
                    Spacer(Modifier.width(3.dp))
                    Text("管理", color = MsColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private fun drawableToImageBitmap(drawable: android.graphics.drawable.Drawable): ImageBitmap? {
    return runCatching {
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, 96, 96)
        drawable.draw(canvas)
        bmp.asImageBitmap()
    }.getOrNull()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateCloneDialog(
    vm: MultiSpaceViewModel,
    onDismiss: () -> Unit,
    onConfirm: (InstalledAppInfo, String, String, ApkMode, Boolean) -> Unit
) {
    val apps by vm.installedApps.collectAsState()
    val existingClones by vm.clones.collectAsState()
    val scanning by vm.scanningApps.collectAsState()
    var search by remember { mutableStateOf("") }
    var includeSystem by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var customName by remember { mutableStateOf("") }
    var badge by remember { mutableStateOf("1") }
    var apkMode by remember { mutableStateOf(ApkMode.REFERENCE) }
    var fineTuneOnHost by remember { mutableStateOf(false) }

    val filtered = remember(apps, search) {
        if (search.isBlank()) apps
        else apps.filter {
            it.label.contains(search, ignoreCase = true) ||
                it.packageName.contains(search, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (selected == null) "选择要多开的应用" else "自定义分身配置",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (selected == null) {
                Column(modifier = Modifier.height(430.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            label = { Text("搜索应用名或包名") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = includeSystem,
                            onClick = {
                                includeSystem = !includeSystem
                                vm.scanInstalledApps(includeSystem)
                            },
                            label = { Text("系统") }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "点右侧「速建」直接克隆本机环境，点应用行可自定义名称/微调策略",
                        style = MaterialTheme.typography.labelSmall,
                        color = MsColors.TextSecondary
                    )
                    Spacer(Modifier.height(8.dp))
                    if (scanning) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(filtered, key = { it.packageName }) { app ->
                                val appIcon = remember(app.packageName) { drawableToImageBitmap(app.icon) }
                                val nextIdx = CloneFactory.allocateNextSequence(
                                    app.packageName,
                                    existingClones.filter { it.targetPackageName == app.packageName }.map { it.clonePackageName }
                                )
                                Card(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        selected = app
                                        customName = "${app.label} 分身$nextIdx"
                                        badge = nextIdx.toString()
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = MsColors.Canvas),
                                    border = BorderStroke(1.dp, MsColors.CardBorder)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (appIcon != null) {
                                            Image(
                                                bitmap = appIcon,
                                                contentDescription = null,
                                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                                            )
                                            Spacer(Modifier.width(10.dp))
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(app.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "${app.abiReport.recommendedShellAbi}${if (app.abiReport.splitCount > 0) " · ${app.abiReport.splitCount} Splits" else ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MsColors.TextSecondary
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                onConfirm(app, "${app.label} 分身$nextIdx", nextIdx.toString(), ApkMode.REFERENCE, false)
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                        ) {
                                            Text("速建", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val app = selected!!
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("目标：${app.label} (${app.packageName})", style = MaterialTheme.typography.bodySmall, color = MsColors.TextSecondary)
                    Text(
                        "自动匹配 16KB 壳架构：${app.abiReport.recommendedShellAbi}" +
                            if (app.abiReport.is32BitOnly) "（纯32位应用）" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = MsColors.Primary
                    )
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text("分身桌面显示名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = badge,
                        onValueChange = { badge = it.take(2) },
                        label = { Text("图标角标（如 1 / 工，留空无角标）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("初始运行环境策略", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !fineTuneOnHost,
                            onClick = { fineTuneOnHost = false },
                            label = { Text("完整克隆本机环境(默认)") }
                        )
                        FilterChip(
                            selected = fineTuneOnHost,
                            onClick = { fineTuneOnHost = true },
                            label = { Text("基于本机微调(独立ID/MAC)") }
                        )
                    }
                    Text("目标包装载模式", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = apkMode == ApkMode.REFERENCE,
                            onClick = { apkMode = ApkMode.REFERENCE },
                            label = { Text("零拷贝引用(极速省空间)") }
                        )
                        FilterChip(
                            selected = apkMode == ApkMode.COPY,
                            onClick = { apkMode = ApkMode.COPY },
                            label = { Text("复制独立副本") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (selected != null) {
                Button(onClick = { onConfirm(selected!!, customName, badge, apkMode, fineTuneOnHost) }) {
                    Text("打包并安装")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { if (selected != null) selected = null else onDismiss() }) {
                Text(if (selected != null) "重选应用" else "取消")
            }
        }
    )
}

// =========================================================================
// TAB 2: 定位与全能防护中心（地图选点 · 多航点线路模拟 · 18项全机型 · WiFi保护 · 拍照保护 · 步数修改 · 广告净化）
// =========================================================================
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnvLocationTab(
    vm: MultiSpaceViewModel,
    onOpenMapPicker: (CloneInstanceEntity) -> Unit,
    onOpenRoutePlanner: (CloneInstanceEntity) -> Unit,
    onPickCameraPhoto: (CloneInstanceEntity) -> Unit
) {
    val ctx = LocalContext.current
    val clones by vm.clones.collectAsState()
    val envList by vm.envConfigs.collectAsState()
    val statuses by vm.runtimeStatuses.collectAsState()
    val realHost by vm.realHostEnv.collectAsState()
    val externalSelectedId by vm.selectedEnvCloneId.collectAsState()
    val activeSection by vm.selectedEnvSection.collectAsState()
    val routeStatus by RouteSimulatorService.runningState.collectAsState()

    var selectedId by remember(clones, externalSelectedId) {
        mutableStateOf(
            externalSelectedId?.takeIf { id -> clones.any { it.instanceId == id } }
                ?: clones.firstOrNull()?.instanceId
                ?: ""
        )
    }
    val selectedClone = clones.firstOrNull { it.instanceId == selectedId } ?: clones.firstOrNull()
    val savedEnv = envList.firstOrNull { it.instanceId == selectedClone?.instanceId }
        ?: remember(selectedClone?.instanceId, realHost) {
            CloneEnvConfigEntity(
                instanceId = selectedClone?.instanceId.orEmpty(),
                envMode = "MIRROR",
                mockLatWgs84 = realHost.latWgs84,
                mockLngWgs84 = realHost.lngWgs84,
                mockAltitude = realHost.altitude,
                fakeBrand = realHost.brand,
                fakeManufacturer = realHost.manufacturer,
                fakeModel = realHost.model,
                fakeDevice = realHost.device,
                fakeProduct = realHost.product,
                fakeBoard = realHost.board,
                fakeHardware = realHost.hardware,
                fakeFingerprint = realHost.fingerprint,
                fakeDisplay = realHost.display,
                fakeBuildId = realHost.buildId,
                fakeBuildType = realHost.buildType,
                fakeBuildTags = realHost.buildTags,
                fakeAndroidRelease = realHost.androidRelease,
                fakeIncremental = realHost.incremental,
                fakeSecurityPatch = realHost.securityPatch,
                fakeAndroidId = realHost.androidId,
                fakeImei = realHost.imei,
                fakeImei2 = realHost.imei2,
                fakeSerial = realHost.serial,
                fakeMacAddress = realHost.macAddress,
                fakeSimOperator = realHost.simOperatorName,
                fakeWifiSsid = realHost.wifiSsid,
                fakeWifiBssid = realHost.wifiBssid,
                fakeWifiIp = realHost.wifiIp,
                fakeWifiGateway = realHost.wifiGateway,
                fakeWifiNetmask = realHost.wifiNetmask,
                fakeWifiDns = realHost.wifiDns
            )
        }

    var envMode by remember(savedEnv) { mutableStateOf(savedEnv.envMode) }
    var locEnabled by remember(savedEnv) { mutableStateOf(savedEnv.mockLocationEnabled) }
    var latText by remember(savedEnv) { mutableStateOf("%.6f".format(savedEnv.mockLatWgs84)) }
    var lngText by remember(savedEnv) { mutableStateOf("%.6f".format(savedEnv.mockLngWgs84)) }
    var locLabel by remember(savedEnv) { mutableStateOf(savedEnv.mockLocationLabel) }

    var devEnabled by remember(savedEnv) { mutableStateOf(savedEnv.deviceMockEnabled) }
    var brand by remember(savedEnv) { mutableStateOf(savedEnv.fakeBrand.ifBlank { realHost.brand }) }
    var manufacturer by remember(savedEnv) { mutableStateOf(savedEnv.fakeManufacturer.ifBlank { realHost.manufacturer }) }
    var model by remember(savedEnv) { mutableStateOf(savedEnv.fakeModel.ifBlank { realHost.model }) }
    var deviceCode by remember(savedEnv) { mutableStateOf(savedEnv.fakeDevice.ifBlank { realHost.device }) }
    var product by remember(savedEnv) { mutableStateOf(savedEnv.fakeProduct.ifBlank { realHost.product }) }
    var board by remember(savedEnv) { mutableStateOf(savedEnv.fakeBoard.ifBlank { realHost.board }) }
    var hardware by remember(savedEnv) { mutableStateOf(savedEnv.fakeHardware.ifBlank { realHost.hardware }) }
    var fingerprint by remember(savedEnv) { mutableStateOf(savedEnv.fakeFingerprint.ifBlank { realHost.fingerprint }) }
    var display by remember(savedEnv) { mutableStateOf(savedEnv.fakeDisplay.ifBlank { realHost.display }) }
    var buildId by remember(savedEnv) { mutableStateOf(savedEnv.fakeBuildId.ifBlank { realHost.buildId }) }
    var androidRelease by remember(savedEnv) { mutableStateOf(savedEnv.fakeAndroidRelease.ifBlank { realHost.androidRelease }) }
    var incremental by remember(savedEnv) { mutableStateOf(savedEnv.fakeIncremental.ifBlank { realHost.incremental }) }
    var securityPatch by remember(savedEnv) { mutableStateOf(savedEnv.fakeSecurityPatch.ifBlank { realHost.securityPatch }) }
    var androidId by remember(savedEnv) { mutableStateOf(savedEnv.fakeAndroidId.ifBlank { realHost.androidId }) }
    var imei by remember(savedEnv) { mutableStateOf(savedEnv.fakeImei.ifBlank { realHost.imei }) }
    var imei2 by remember(savedEnv) { mutableStateOf(savedEnv.fakeImei2.ifBlank { realHost.imei2 }) }
    var serial by remember(savedEnv) { mutableStateOf(savedEnv.fakeSerial.ifBlank { realHost.serial }) }
    var macAddress by remember(savedEnv) { mutableStateOf(savedEnv.fakeMacAddress.ifBlank { realHost.macAddress }) }
    var simOperator by remember(savedEnv) { mutableStateOf(savedEnv.fakeSimOperator.ifBlank { realHost.simOperatorName }) }

    var wifiEnabled by remember(savedEnv) { mutableStateOf(savedEnv.wifiMockEnabled) }
    var wifiProtect by remember(savedEnv) { mutableStateOf(savedEnv.wifiProtectEnabled) }
    var ssid by remember(savedEnv) { mutableStateOf(savedEnv.fakeWifiSsid.ifBlank { realHost.wifiSsid }) }
    var bssid by remember(savedEnv) { mutableStateOf(savedEnv.fakeWifiBssid.ifBlank { realHost.wifiBssid }) }
    var wifiIp by remember(savedEnv) { mutableStateOf(savedEnv.fakeWifiIp.ifBlank { realHost.wifiIp }) }
    var wifiGateway by remember(savedEnv) { mutableStateOf(savedEnv.fakeWifiGateway.ifBlank { realHost.wifiGateway }) }
    var wifiNetmask by remember(savedEnv) { mutableStateOf(savedEnv.fakeWifiNetmask.ifBlank { realHost.wifiNetmask }) }
    var wifiDns by remember(savedEnv) { mutableStateOf(savedEnv.fakeWifiDns.ifBlank { realHost.wifiDns }) }

    var cameraEnabled by remember(savedEnv) { mutableStateOf(savedEnv.cameraProtectEnabled) }
    var stepEnabled by remember(savedEnv) { mutableStateOf(savedEnv.stepMockEnabled) }
    var stepMode by remember(savedEnv) { mutableStateOf(savedEnv.stepMode.ifBlank { "FIXED" }) }
    var stepTargetText by remember(savedEnv) { mutableStateOf(savedEnv.stepTargetCount.toString()) }
    var stepMultiplierText by remember(savedEnv) { mutableStateOf(savedEnv.stepMultiplier.toString()) }
    var adBlockEnabled by remember(savedEnv) { mutableStateOf(savedEnv.adBlockEnabled) }
    var adBlockSkipSplash by remember(savedEnv) { mutableStateOf(savedEnv.adBlockSkipSplash) }

    val curLatNum = latText.toDoubleOrNull() ?: realHost.latWgs84
    val curLngNum = lngText.toDoubleOrNull() ?: realHost.lngWgs84

    fun nudgeMeters(meters: Double, bearing: Double, desc: String) {
        val (nLat, nLng) = HostDeviceSnapshot.offsetCoordMeters(curLatNum, curLngNum, meters, bearing)
        latText = "%.6f".format(nLat)
        lngText = "%.6f".format(nLng)
        locLabel = "基于当前微调 ($desc)"
        locEnabled = true
        envMode = "FINETUNE"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MsColors.Canvas)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("定位 · 线路 · 全项环境与防护", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        if (selectedClone == null) {
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, MsColors.CardBorder)
            ) {
                Text("请先在「分身空间」创建至少一个分身，再配置定位、线路、18项机型、WiFi/拍照保护、步数或广告净化。", modifier = Modifier.padding(18.dp), color = MsColors.TextSecondary)
            }
            return
        }

        // Clone Selector Chips
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            clones.forEach { clone ->
                FilterChip(
                    selected = clone.instanceId == selectedClone.instanceId,
                    onClick = {
                        selectedId = clone.instanceId
                        vm.selectCloneForEnv(clone.instanceId)
                    },
                    label = { Text(clone.displayName) }
                )
            }
        }

        // Feature Sub-Section Filter Chips (instant navigation from Home 8-feature matrix!)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                "全部" to "ALL",
                "定位与线路" to "LOCATION",
                "18项机型" to "DEVICE",
                "WiFi保护" to "WIFI",
                "拍照·步数·广告" to "GUARD"
            ).forEach { (title, key) ->
                FilterChip(
                    selected = activeSection == key,
                    onClick = { vm.selectEnvSection(key) },
                    label = { Text(title) }
                )
            }
        }

        val showLoc = activeSection == "ALL" || activeSection == "LOCATION"
        val showDevice = activeSection == "ALL" || activeSection == "DEVICE"
        val showWifi = activeSection == "ALL" || activeSection == "WIFI"
        val showGuard = activeSection == "ALL" || activeSection == "GUARD"

        // 1. Live Amap Tile Preview + Multi-Waypoint Route Planner + Joystick
        if (showLoc) {
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, MsColors.CardBorder),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.EmeraldSoft), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Map, null, tint = MsColors.Emerald, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("高德/OSM 实景选点与线路模拟", fontWeight = FontWeight.Bold)
                                Text(locLabel, style = MaterialTheme.typography.labelSmall, color = MsColors.TextSecondary, maxLines = 1)
                            }
                        }
                        Switch(checked = locEnabled, onCheckedChange = { locEnabled = it })
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onOpenMapPicker(selectedClone) }
                    ) {
                        InteractiveTileMap(
                            latWgs84 = curLatNum,
                            lngWgs84 = curLngNum,
                            zoom = 14,
                            layer = MapLayer.AMAP_STANDARD,
                            interactive = false,
                            modifier = Modifier.fillMaxSize()
                        )
                        Icon(
                            Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = MsColors.Rose,
                            modifier = Modifier.align(Alignment.Center).padding(bottom = 24.dp).size(36.dp)
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MsColors.TextPrimary.copy(alpha = 0.78f),
                            modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                        ) {
                            Text(
                                "WGS84: $latText, $lngText · 点击全屏选点",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onOpenMapPicker(selectedClone) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Map, null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("全屏地图选点")
                        }
                        Button(
                            onClick = { onOpenRoutePlanner(selectedClone) },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MsColors.Emerald),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Route, null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (routeStatus.active) "跑图中 ${(routeStatus.progress * 100).toInt()}%" else "规划线路跑图")
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistChip(onClick = { nudgeMeters(50.0, 0.0, "北 +50m") }, label = { Text("北+50m") })
                        AssistChip(onClick = { nudgeMeters(50.0, 180.0, "南 +50m") }, label = { Text("南+50m") })
                        AssistChip(onClick = { nudgeMeters(50.0, 270.0, "西 +50m") }, label = { Text("西+50m") })
                        AssistChip(onClick = { nudgeMeters(50.0, 90.0, "东 +50m") }, label = { Text("东+50m") })
                        AssistChip(
                            onClick = {
                                Toast.makeText(ctx, "正在读取设备当前真实位置...", Toast.LENGTH_SHORT).show()
                                HostDeviceSnapshot.requestFreshRealLocation(ctx) { rLat, rLng, real, prov ->
                                    latText = "%.6f".format(rLat)
                                    lngText = "%.6f".format(rLng)
                                    locLabel = if (real) "本机当前真实位置 ($prov)" else "参考默认位置"
                                    locEnabled = true
                                    vm.refreshRealHostEnv()
                                }
                            },
                            label = { Text("本机位置") }
                        )
                        AssistChip(
                            onClick = {
                                if (Settings.canDrawOverlays(ctx)) {
                                    FloatingBallService.start(ctx, joystickClonePkg = selectedClone.clonePackageName)
                                } else {
                                    ctx.startActivity(
                                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            },
                            label = { Text("开启摇杆微调") }
                        )
                    }
                }
            }
        }

        // 2. Real Host Snapshot + One-Tap Mirror / Fine-Tune + Full 18-Field Device Spoofing
        if (showDevice) {
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, MsColors.Primary.copy(alpha = 0.25f))
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("本机真实环境快照（一键克隆或微调）", fontWeight = FontWeight.Bold)
                        TextButton(onClick = { vm.refreshRealHostEnv() }) { Text("重新采样") }
                    }
                    Surface(shape = RoundedCornerShape(12.dp), color = MsColors.Canvas, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "厂商/型号: ${realHost.manufacturer} ${realHost.brand} ${realHost.model} (${realHost.device})\n" +
                                "Android ${realHost.androidRelease} · 补丁 ${realHost.securityPatch} · 序列号 ${realHost.serial}\n" +
                                "ANDROID_ID: ${realHost.androidId} · MAC: ${realHost.macAddress}\n" +
                                "Wi-Fi: ${realHost.wifiSsid} · IP ${realHost.wifiIp} · 网关 ${realHost.wifiGateway}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MsColors.TextPrimary,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.applyRealDeviceMirror(selectedClone) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("一键克隆本机") }
                        OutlinedButton(
                            onClick = { vm.applyRealDeviceFineTune(selectedClone, gpsOffsetMeters = 50.0, enableLoc = locEnabled) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text("基于本机微调") }
                    }
                }
            }

            FullDeviceSpoofCard(
                realHost = realHost,
                devEnabled = devEnabled, onDevEnabledChange = { devEnabled = it },
                brand = brand, onBrandChange = { brand = it },
                manufacturer = manufacturer, onManufacturerChange = { manufacturer = it },
                model = model, onModelChange = { model = it },
                deviceCode = deviceCode, onDeviceCodeChange = { deviceCode = it },
                product = product, onProductChange = { product = it },
                board = board, onBoardChange = { board = it },
                hardware = hardware, onHardwareChange = { hardware = it },
                imei = imei, onImeiChange = { imei = it },
                imei2 = imei2, onImei2Change = { imei2 = it },
                androidId = androidId, onAndroidIdChange = { androidId = it },
                serial = serial, onSerialChange = { serial = it },
                macAddress = macAddress, onMacAddressChange = { macAddress = it },
                simOperator = simOperator, onSimOperatorChange = { simOperator = it },
                androidRelease = androidRelease, onAndroidReleaseChange = { androidRelease = it },
                display = display, onDisplayChange = { display = it },
                buildId = buildId, onBuildIdChange = { buildId = it },
                incremental = incremental, onIncrementalChange = { incremental = it },
                securityPatch = securityPatch, onSecurityPatchChange = { securityPatch = it },
                fingerprint = fingerprint, onFingerprintChange = { fingerprint = it },
                onApplyPreset = { p ->
                    devEnabled = true; envMode = "CUSTOM"
                    brand = p.brand; manufacturer = p.manufacturer; model = p.model
                    deviceCode = p.device; product = p.product; board = p.board; hardware = p.hardware
                    fingerprint = p.fingerprint; display = p.display; buildId = p.buildId
                    androidRelease = p.androidRelease; incremental = p.incremental; securityPatch = p.securityPatch
                    simOperator = p.simOperatorName
                    imei = HostDeviceSnapshot.generateRandomLuhnImei()
                    imei2 = HostDeviceSnapshot.generateRandomLuhnImei()
                    androidId = HostDeviceSnapshot.tweakHexTail(realHost.androidId, 8)
                    serial = HostDeviceSnapshot.tweakSerialTail(realHost.serial)
                    macAddress = HostDeviceSnapshot.tweakBssidTail(realHost.macAddress)
                },
                onRandomizeIds = {
                    devEnabled = true; envMode = "FINETUNE"
                    imei = HostDeviceSnapshot.generateRandomLuhnImei()
                    imei2 = HostDeviceSnapshot.generateRandomLuhnImei()
                    androidId = HostDeviceSnapshot.tweakHexTail(realHost.androidId, 6)
                    serial = HostDeviceSnapshot.tweakSerialTail(realHost.serial)
                    macAddress = HostDeviceSnapshot.tweakBssidTail(realHost.macAddress)
                }
            )
        }

        // 3. Wi-Fi Protect & Custom Wi-Fi (SSID / BSSID / IP / Gateway / Netmask / DNS)
        if (showWifi) {
            WifiProtectCard(
                wifiEnabled = wifiEnabled, onWifiEnabledChange = { wifiEnabled = it },
                wifiProtect = wifiProtect, onWifiProtectChange = { wifiProtect = it },
                ssid = ssid, onSsidChange = { ssid = it },
                bssid = bssid, onBssidChange = { bssid = it },
                wifiIp = wifiIp, onWifiIpChange = { wifiIp = it },
                wifiGateway = wifiGateway, onWifiGatewayChange = { wifiGateway = it },
                wifiNetmask = wifiNetmask, onWifiNetmaskChange = { wifiNetmask = it },
                wifiDns = wifiDns, onWifiDnsChange = { wifiDns = it },
                onFineTuneWifi = {
                    wifiEnabled = true; wifiProtect = true; envMode = "FINETUNE"
                    ssid = realHost.wifiSsid
                    bssid = HostDeviceSnapshot.tweakBssidTail(realHost.wifiBssid)
                    wifiIp = HostDeviceSnapshot.tweakLanIp(realHost.wifiIp)
                    wifiGateway = realHost.wifiGateway
                    wifiNetmask = realHost.wifiNetmask
                    wifiDns = realHost.wifiDns
                }
            )
        }

        // 4. Camera Protect + Step Modifier + Ad Hygiene
        if (showGuard) {
            CameraStepAdGuardSection(
                runtimeStatus = statuses[selectedClone.clonePackageName],
                cameraEnabled = cameraEnabled, onCameraEnabledChange = { cameraEnabled = it },
                cameraImagePath = savedEnv.cameraImagePath,
                cameraImageLabel = savedEnv.cameraImageLabel,
                onPickCameraPhoto = { onPickCameraPhoto(selectedClone) },
                stepEnabled = stepEnabled, onStepEnabledChange = { stepEnabled = it },
                stepMode = stepMode, onStepModeChange = { stepMode = it },
                stepTargetText = stepTargetText, onStepTargetTextChange = { stepTargetText = it },
                stepMultiplierText = stepMultiplierText, onStepMultiplierTextChange = { stepMultiplierText = it },
                adBlockEnabled = adBlockEnabled, onAdBlockEnabledChange = { adBlockEnabled = it },
                adBlockSkipSplash = adBlockSkipSplash, onAdBlockSkipSplashChange = { adBlockSkipSplash = it }
            )
        }

        Button(
            onClick = {
                vm.saveAndSyncEnv(
                    clone = selectedClone,
                    env = savedEnv.copy(
                        instanceId = selectedClone.instanceId,
                        envMode = envMode,
                        mockLocationEnabled = locEnabled,
                        mockLatWgs84 = latText.toDoubleOrNull() ?: savedEnv.mockLatWgs84,
                        mockLngWgs84 = lngText.toDoubleOrNull() ?: savedEnv.mockLngWgs84,
                        mockLocationLabel = locLabel,
                        deviceMockEnabled = devEnabled,
                        fakeBrand = brand,
                        fakeManufacturer = manufacturer.ifBlank { brand },
                        fakeModel = model,
                        fakeDevice = deviceCode,
                        fakeProduct = product.ifBlank { deviceCode },
                        fakeBoard = board,
                        fakeHardware = hardware,
                        fakeFingerprint = fingerprint,
                        fakeDisplay = display,
                        fakeBuildId = buildId,
                        fakeBuildType = realHost.buildType,
                        fakeBuildTags = realHost.buildTags,
                        fakeAndroidRelease = androidRelease,
                        fakeIncremental = incremental,
                        fakeSecurityPatch = securityPatch,
                        fakeAndroidId = androidId,
                        fakeImei = imei,
                        fakeImei2 = imei2,
                        fakeSerial = serial,
                        fakeMacAddress = macAddress,
                        fakeSimOperator = simOperator,
                        wifiMockEnabled = wifiEnabled,
                        wifiProtectEnabled = wifiProtect,
                        fakeWifiSsid = ssid,
                        fakeWifiBssid = bssid,
                        fakeWifiIp = wifiIp,
                        fakeWifiGateway = wifiGateway,
                        fakeWifiNetmask = wifiNetmask,
                        fakeWifiDns = wifiDns,
                        cameraProtectEnabled = cameraEnabled,
                        stepMockEnabled = stepEnabled,
                        stepMode = stepMode,
                        stepTargetCount = stepTargetText.toIntOrNull()?.coerceIn(0, 200000) ?: 8888,
                        stepMultiplier = stepMultiplierText.toFloatOrNull()?.coerceIn(0.5f, 20f) ?: 2.0f,
                        adBlockEnabled = adBlockEnabled,
                        adBlockSkipSplash = adBlockSkipSplash
                    )
                )
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Text("保存全部配置并热同步到「${selectedClone.displayName}」", fontWeight = FontWeight.SemiBold)
        }
    }
}

// =========================================================================
// TAB 3: 隐私保护（应用锁 / 通知隐藏 / 桌面计算器伪装 / AES-256 保险箱）
// =========================================================================
@Composable
fun PrivacyTab(
    vm: MultiSpaceViewModel,
    onRequestVaultImport: () -> Unit,
    onRequestVaultExport: (VaultItemEntity) -> Unit
) {
    val ctx = LocalContext.current
    val clones by vm.clones.collectAsState()
    val lockedApps by vm.lockedApps.collectAsState()
    val vaultItems by vm.vaultItems.collectAsState()
    val appLockEnabled by vm.appLockEnabled.collectAsState()
    val camoMode by vm.camoMode.collectAsState()

    var pinText by remember { mutableStateOf(AppLockPreferences.getPin(ctx)) }
    var secretText by remember { mutableStateOf(CamouflageManager.getSecretCode(ctx)) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MsColors.Canvas)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("隐私安全套件", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // 1. AppLock & Notification Hider
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.PrimarySoft), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Lock, null, tint = MsColors.Primary, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("应用锁与通知隐藏", fontWeight = FontWeight.Bold)
                    }
                    Switch(checked = appLockEnabled, onCheckedChange = { vm.toggleAppLockMaster(it) })
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = pinText,
                        onValueChange = { pinText = it.filter(Char::isDigit).take(6) },
                        label = { Text("解锁 PIN 码 (支持指纹)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = { AppLockPreferences.setPin(ctx, pinText.ifBlank { "1234" }) }) {
                        Text("更新 PIN")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("使用情况权限") }
                    OutlinedButton(onClick = {
                        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("通知读取权限") }
                }

                if (clones.isNotEmpty()) {
                    HorizontalDivider(color = MsColors.Divider)
                    Text("分身加锁与消息脱敏开关", style = MaterialTheme.typography.labelMedium, color = MsColors.TextSecondary)
                    clones.forEach { clone ->
                        val entry = lockedApps.firstOrNull { it.packageName == clone.clonePackageName }
                        val isLocked = entry?.locked == true
                        val hideNotif = entry?.hideNotification == true
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(clone.displayName, modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                vm.toggleLockedPackage(clone.clonePackageName, clone.displayName, isLocked, !hideNotif)
                            }) {
                                Icon(
                                    Icons.Default.NotificationsOff,
                                    contentDescription = "隐藏通知",
                                    tint = if (hideNotif) MsColors.Primary else MsColors.TextSecondary
                                )
                            }
                            Switch(
                                checked = isLocked,
                                onCheckedChange = {
                                    vm.toggleLockedPackage(clone.clonePackageName, clone.displayName, it, hideNotif)
                                }
                            )
                        }
                    }
                }
            }
        }

        // 2. Desktop Camouflage
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.VioletSoft), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Security, null, tint = MsColors.Violet, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("桌面图标伪装与计算器暗号入口", fontWeight = FontWeight.Bold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = secretText,
                        onValueChange = { secretText = it.filter(Char::isDigit).take(8) },
                        label = { Text("计算器解锁暗号 (输入后按 =)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = { CamouflageManager.setSecretCode(ctx, secretText) }) { Text("保存") }
                }
                CamouflageMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { vm.setCamouflageMode(mode) }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(mode.title, fontWeight = FontWeight.SemiBold)
                            Text(mode.desc, style = MaterialTheme.typography.bodySmall, color = MsColors.TextSecondary)
                        }
                        if (camoMode == mode) {
                            StatusBadge("当前使用", MsColors.Primary, MsColors.PrimarySoft)
                        }
                    }
                }
            }
        }

        // 3. Hardware Keystore AES-256-GCM Encrypted Vault
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.RoseSoft), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.FolderZip, null, tint = MsColors.Rose, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("AES-256 保险箱 (${vaultItems.size})", fontWeight = FontWeight.Bold)
                    }
                    Button(onClick = onRequestVaultImport) { Text("加密导入") }
                }
                if (vaultItems.isEmpty()) {
                    Text(
                        "支持导入图片、视频与私密文档，使用硬件 Keystore + AES-256-GCM 实时加密存储。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MsColors.TextSecondary
                    )
                } else {
                    vaultItems.forEach { item ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(item.originalName, fontWeight = FontWeight.Medium)
                                Text("${item.mimeType} · ${item.sizeBytes / 1024} KB", style = MaterialTheme.typography.labelSmall, color = MsColors.TextSecondary)
                            }
                            IconButton(onClick = { onRequestVaultExport(item) }) {
                                Icon(Icons.Default.FileDownload, contentDescription = "解密导出", tint = MsColors.Primary)
                            }
                            IconButton(onClick = { vm.deleteVaultItem(item) }) {
                                Icon(Icons.Default.Delete, contentDescription = "粉碎删除", tint = MsColors.Rose)
                            }
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// TAB 4: 工具箱与内核诊断（Xposed 模块 / 无痕浏览器 / 私密记事本 / 清缓存 / 模拟来电 / 悬浮球）
// =========================================================================
@Composable
fun ToolkitTab(vm: MultiSpaceViewModel) {
    val ctx = LocalContext.current
    val envList by vm.envConfigs.collectAsState()
    val preferredKernel by vm.preferredKernelMode.collectAsState()
    val currentKernel = envList.firstOrNull()?.kernelMode?.let { SandboxKernelMode.fromId(it) }
        ?: preferredKernel
    var callerName by remember { mutableStateOf("王总 (紧急会议)") }
    var callerNumber by remember { mutableStateOf("138 0013 8000") }
    var callerRegion by remember { mutableStateOf("上海 移动") }
    var delaySec by remember { mutableIntStateOf(5) }
    var floatingOn by remember { mutableStateOf(FloatingBallService.isRunning) }

    val selfCert = remember { SignatureGuard.getSelfCertSha256(ctx) }
    val shizukuOk = remember { CloneFactory.isShizukuReady() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MsColors.Canvas)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("实用工具箱与沙箱内核", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        // Sandbox Kernel Switcher (16KB Standard / HarmonyOS Anti-Crash / Android 15-17 Next)
        KernelSwitchCard(
            currentMode = currentKernel,
            onSelectMode = { mode -> vm.applyKernelMode(mode, targetClone = null) }
        )

        // 4-Tile Utility Grid
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                QuickBadgeItem("Xposed模块", Icons.Default.Extension, MsColors.Violet, MsColors.VioletSoft) {
                    ctx.startActivity(Intent(ctx, XposedModulesActivity::class.java))
                }
                QuickBadgeItem("隐私浏览器", Icons.Default.Public, MsColors.Sky, MsColors.SkySoft) {
                    ctx.startActivity(Intent(ctx, PrivacyBrowserActivity::class.java))
                }
                QuickBadgeItem("私密记事本", Icons.Default.EditNote, MsColors.Amber, MsColors.AmberSoft) {
                    ctx.startActivity(Intent(ctx, PrivateNotesActivity::class.java))
                }
                QuickBadgeItem("一键清缓存", Icons.Default.CleaningServices, MsColors.Emerald, MsColors.EmeraldSoft) {
                    vm.cleanAllCaches()
                }
            }
        }

        // Local Simulated Call
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.EmeraldSoft), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Call, null, tint = MsColors.Emerald, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("本地模拟来电 (纯本地免运营商)", fontWeight = FontWeight.Bold)
                }
                OutlinedTextField(value = callerName, onValueChange = { callerName = it }, label = { Text("来电人称呼") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = callerNumber, onValueChange = { callerNumber = it }, label = { Text("显示号码") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = callerRegion, onValueChange = { callerRegion = it }, label = { Text("归属地") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 30).forEach { sec ->
                        FilterChip(
                            selected = delaySec == sec,
                            onClick = { delaySec = sec },
                            label = { Text("${sec}秒后响铃") }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { FakeCallScheduler.launchNow(ctx, callerName, callerNumber, callerRegion) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("立即呼入") }
                    Button(
                        onClick = { FakeCallScheduler.schedule(ctx, callerName, callerNumber, callerRegion, delaySec) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("定时呼入 (${delaySec}s)") }
                }
            }
        }

        // Floating Quick Ball & Virtual Joystick
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("桌面悬浮球与虚拟摇杆", fontWeight = FontWeight.Bold)
                    Text("随时一键切换分身或在任意分身内实时摇杆漫游", style = MaterialTheme.typography.bodySmall, color = MsColors.TextSecondary)
                }
                Switch(
                    checked = floatingOn,
                    onCheckedChange = { enable ->
                        if (enable) {
                            if (Settings.canDrawOverlays(ctx)) {
                                floatingOn = FloatingBallService.start(ctx)
                            } else {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        } else {
                            FloatingBallService.stop(ctx)
                            floatingOn = false
                        }
                    }
                )
            }
        }

        // Sandbox Core & System Diagnostics
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("沙箱内核与设备诊断", fontWeight = FontWeight.Bold)
                Text("当前设备：${Build.BRAND} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", style = MaterialTheme.typography.bodySmall)
                Text("沙箱内核：16KB 页对齐非调试 Release 独立壳 + ByteHook/ELF GOT 双引擎 + Xposed 兼容层", style = MaterialTheme.typography.bodySmall)
                Text("Shizuku 静默安装：${if (shizukuOk) "已连接授权" else "未激活（使用前台 FileProvider 安装）"}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "主控签名 SHA-256：${selfCert.take(24)}...",
                    style = MaterialTheme.typography.labelSmall,
                    color = MsColors.TextSecondary
                )
            }
        }
    }
}
