package com.multispace.app.ui

import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multispace.app.core.HostBridgeClient
import com.multispace.app.core.HostDeviceSnapshot
import com.multispace.protocol.DeviceProfile
import com.multispace.protocol.SandboxKernelMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun KernelSwitchDialog(
    currentMode: SandboxKernelMode,
    onDismiss: () -> Unit,
    onSelect: (SandboxKernelMode) -> Unit
) {
    val recommended = HostDeviceSnapshot.recommendedKernelMode()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("沙箱内核与系统兼容切换", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "当前系统：${Build.BRAND} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
                        if (HostDeviceSnapshot.isHarmonyOrEmuiHost()) " · 检测到鸿蒙/EMUI 特征" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MsColors.TextSecondary
                )
                SandboxKernelMode.entries.forEach { mode ->
                    val selected = mode == currentMode
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSelect(mode) },
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) MsColors.PrimarySoft else MsColors.Canvas
                        ),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MsColors.Primary else MsColors.CardBorder
                        )
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(mode.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                if (mode == recommended) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = MsColors.EmeraldSoft) {
                                        Text(
                                            "推荐",
                                            color = MsColors.Emerald,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(mode.summary, style = MaterialTheme.typography.bodySmall, color = MsColors.TextSecondary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@Composable
fun KernelSwitchCard(
    currentMode: SandboxKernelMode,
    onSelectMode: (SandboxKernelMode) -> Unit
) {
    val recommended = HostDeviceSnapshot.recommendedKernelMode()
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, MsColors.Primary.copy(alpha = 0.25f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.PrimarySoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Memory, null, tint = MsColors.Primary, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("沙箱内核切换（含鸿蒙防闪退 / Android 17 适配）", fontWeight = FontWeight.Bold)
                    Text(
                        "当前激活：${currentMode.title} · 系统 API ${Build.VERSION.SDK_INT}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MsColors.TextSecondary
                    )
                }
            }

            SandboxKernelMode.entries.forEach { mode ->
                val active = mode == currentMode
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onSelectMode(mode) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (active) MsColors.PrimarySoft else MsColors.Canvas,
                    border = BorderStroke(1.dp, if (active) MsColors.Primary else MsColors.CardBorder)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(mode.title, fontWeight = FontWeight.SemiBold, color = if (active) MsColors.PrimaryDark else MsColors.TextPrimary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (mode == recommended) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = MsColors.EmeraldSoft) {
                                        Text("本机推荐", color = MsColors.Emerald, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                    }
                                }
                                if (active) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = MsColors.Primary) {
                                        Text("使用中", color = Color.White, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                    }
                                }
                            }
                        }
                        Text(mode.summary, style = MaterialTheme.typography.bodySmall, color = MsColors.TextSecondary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullDeviceSpoofCard(
    realHost: HostDeviceSnapshot.RealDeviceEnv,
    devEnabled: Boolean,
    onDevEnabledChange: (Boolean) -> Unit,
    brand: String, onBrandChange: (String) -> Unit,
    manufacturer: String, onManufacturerChange: (String) -> Unit,
    model: String, onModelChange: (String) -> Unit,
    deviceCode: String, onDeviceCodeChange: (String) -> Unit,
    product: String, onProductChange: (String) -> Unit,
    board: String, onBoardChange: (String) -> Unit,
    hardware: String, onHardwareChange: (String) -> Unit,
    imei: String, onImeiChange: (String) -> Unit,
    imei2: String, onImei2Change: (String) -> Unit,
    androidId: String, onAndroidIdChange: (String) -> Unit,
    serial: String, onSerialChange: (String) -> Unit,
    macAddress: String, onMacAddressChange: (String) -> Unit,
    simOperator: String, onSimOperatorChange: (String) -> Unit,
    androidRelease: String, onAndroidReleaseChange: (String) -> Unit,
    display: String, onDisplayChange: (String) -> Unit,
    buildId: String, onBuildIdChange: (String) -> Unit,
    incremental: String, onIncrementalChange: (String) -> Unit,
    securityPatch: String, onSecurityPatchChange: (String) -> Unit,
    fingerprint: String, onFingerprintChange: (String) -> Unit,
    onApplyPreset: (DeviceProfile) -> Unit,
    onRandomizeIds: () -> Unit
) {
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
                        Icon(Icons.Default.PhoneAndroid, null, tint = MsColors.Primary, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("全项机型模拟（18+ 硬件与系统标识）", fontWeight = FontWeight.Bold)
                        Text("IMEI · Android ID · MAC · 序列号 · 指纹码 · 版本号 · Android版本", style = MaterialTheme.typography.labelSmall, color = MsColors.TextSecondary)
                    }
                }
                Switch(checked = devEnabled, onCheckedChange = onDevEnabledChange)
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(onClick = onRandomizeIds, label = { Text("随机生成合法 IMEI/ID/序列号/MAC") })
                DeviceProfile.presets().forEach { (title, preset) ->
                    AssistChip(onClick = { onApplyPreset(preset) }, label = { Text(title) })
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = manufacturer, onValueChange = onManufacturerChange, label = { Text("厂商 Manufacturer") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = brand, onValueChange = onBrandChange, label = { Text("品牌 Brand") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = model, onValueChange = onModelChange, label = { Text("型号 Model") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = deviceCode, onValueChange = onDeviceCodeChange, label = { Text("代号 Device") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = product, onValueChange = onProductChange, label = { Text("产品 Product") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = board, onValueChange = onBoardChange, label = { Text("主板 Board") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = hardware, onValueChange = onHardwareChange, label = { Text("硬件 Hardware") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = simOperator, onValueChange = onSimOperatorChange, label = { Text("运营商") }, modifier = Modifier.weight(1f), singleLine = true)
            }

            HorizontalDivider(color = MsColors.Divider)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = imei, onValueChange = onImeiChange, label = { Text("IMEI (卡1)") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = imei2, onValueChange = onImei2Change, label = { Text("IMEI2 / MEID") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = androidId, onValueChange = onAndroidIdChange, label = { Text("Android ID") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = serial, onValueChange = onSerialChange, label = { Text("序列号 Serial") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            OutlinedTextField(value = macAddress, onValueChange = onMacAddressChange, label = { Text("本机 MAC 地址 (同步 /sys/class/net/wlan0)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)

            HorizontalDivider(color = MsColors.Divider)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = androidRelease, onValueChange = onAndroidReleaseChange, label = { Text("Android 版本 (如 15)") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = securityPatch, onValueChange = onSecurityPatchChange, label = { Text("安全补丁日期") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = buildId, onValueChange = onBuildIdChange, label = { Text("构建 ID") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = incremental, onValueChange = onIncrementalChange, label = { Text("内部版本号") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            OutlinedTextField(value = display, onValueChange = onDisplayChange, label = { Text("系统版本号 Display") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = fingerprint, onValueChange = onFingerprintChange, label = { Text("系统指纹码 Fingerprint") }, modifier = Modifier.fillMaxWidth(), maxLines = 2)
        }
    }
}

@Composable
fun WifiProtectCard(
    wifiEnabled: Boolean, onWifiEnabledChange: (Boolean) -> Unit,
    wifiProtect: Boolean, onWifiProtectChange: (Boolean) -> Unit,
    ssid: String, onSsidChange: (String) -> Unit,
    bssid: String, onBssidChange: (String) -> Unit,
    wifiIp: String, onWifiIpChange: (String) -> Unit,
    wifiGateway: String, onWifiGatewayChange: (String) -> Unit,
    wifiNetmask: String, onWifiNetmaskChange: (String) -> Unit,
    wifiDns: String, onWifiDnsChange: (String) -> Unit,
    onFineTuneWifi: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, MsColors.CardBorder)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.SkySoft), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Wifi, null, tint = MsColors.Sky, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("WiFi 保护与自定义 WiFi", fontWeight = FontWeight.Bold)
                        Text("自定义 SSID / BSSID / IP / 默认网关 / DNS，并隔离真实周边热点", style = MaterialTheme.typography.labelSmall, color = MsColors.TextSecondary)
                    }
                }
                Switch(checked = wifiEnabled, onCheckedChange = onWifiEnabledChange)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Wi-Fi 隐私保护模式", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text("拦截真实周边 Wi-Fi 扫描列表与已保存网络，防止借周边热点反推真实位置", style = MaterialTheme.typography.labelSmall, color = MsColors.TextSecondary)
                }
                Switch(checked = wifiProtect, onCheckedChange = onWifiProtectChange)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = ssid, onValueChange = onSsidChange, label = { Text("自定义 Wi-Fi 名称 (SSID)") }, modifier = Modifier.weight(1f), singleLine = true)
                TextButton(onClick = onFineTuneWifi) { Text("微调本机") }
            }
            OutlinedTextField(value = bssid, onValueChange = onBssidChange, label = { Text("路由器 BSSID (MAC)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = wifiIp, onValueChange = onWifiIpChange, label = { Text("内网 IPv4") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = wifiGateway, onValueChange = onWifiGatewayChange, label = { Text("默认网关 Gateway") }, modifier = Modifier.weight(1f), singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = wifiNetmask, onValueChange = onWifiNetmaskChange, label = { Text("子网掩码") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = wifiDns, onValueChange = onWifiDnsChange, label = { Text("DNS 服务器") }, modifier = Modifier.weight(1f), singleLine = true)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CameraStepAdGuardSection(
    runtimeStatus: HostBridgeClient.CloneRuntimeStatus?,
    cameraEnabled: Boolean, onCameraEnabledChange: (Boolean) -> Unit,
    cameraImagePath: String,
    cameraImageLabel: String,
    onPickCameraPhoto: () -> Unit,
    stepEnabled: Boolean, onStepEnabledChange: (Boolean) -> Unit,
    stepMode: String, onStepModeChange: (String) -> Unit,
    stepTargetText: String, onStepTargetTextChange: (String) -> Unit,
    stepMultiplierText: String, onStepMultiplierTextChange: (String) -> Unit,
    adBlockEnabled: Boolean, onAdBlockEnabledChange: (Boolean) -> Unit,
    adBlockSkipSplash: Boolean, onAdBlockSkipSplashChange: (Boolean) -> Unit
) {
    val previewImg by produceState<ImageBitmap?>(initialValue = null, key1 = cameraImagePath) {
        value = if (cameraImagePath.isNotBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val f = File(cameraImagePath)
                    if (f.isFile) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
                }.getOrNull()
            }
        } else null
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Camera Protect Card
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
                            Icon(Icons.Default.CameraAlt, null, tint = MsColors.Rose, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("拍照保护（自定义相机内容）", fontWeight = FontWeight.Bold)
                            Text(
                                "拦截分身内拍照调用并投递本地指定图片 · 已保护 ${runtimeStatus?.cameraInterceptCount ?: 0} 次",
                                style = MaterialTheme.typography.labelSmall,
                                color = MsColors.TextSecondary
                            )
                        }
                    }
                    Switch(checked = cameraEnabled, onCheckedChange = onCameraEnabledChange)
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val bmp = previewImg
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = "已选拍照保护图",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(MsColors.Canvas),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.PhotoLibrary, null, tint = MsColors.TextSecondary)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (cameraImageLabel.isNotBlank()) "当前替换图：$cameraImageLabel" else "未选图（启用后将使用内置隐私护盾图）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MsColors.TextPrimary
                        )
                        OutlinedButton(onClick = onPickCameraPhoto, shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Default.PhotoLibrary, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("从手机相册选择自定义替换图")
                        }
                    }
                }
            }
        }

        // 2. Step Modifier Card
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.EmeraldSoft), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.DirectionsWalk, null, tint = MsColors.Emerald, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("步数修改器（容器内运动计步）", fontWeight = FontWeight.Bold)
                            Text(
                                "通过容器步数传感器代理注入步数 · 当前推送 ${runtimeStatus?.virtualSteps ?: 0} 步",
                                style = MaterialTheme.typography.labelSmall,
                                color = MsColors.TextSecondary
                            )
                        }
                    }
                    Switch(checked = stepEnabled, onCheckedChange = onStepEnabledChange)
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("固定步数" to "FIXED", "倍率放大" to "MULTIPLIER", "自动走路递增" to "AUTO_WALK").forEach { (title, code) ->
                        FilterChip(
                            selected = stepMode == code,
                            onClick = { onStepModeChange(code) },
                            label = { Text(title) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stepTargetText,
                        onValueChange = { onStepTargetTextChange(it.filter(Char::isDigit).take(6)) },
                        label = { Text("目标/基础步数") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    if (stepMode == "MULTIPLIER") {
                        OutlinedTextField(
                            value = stepMultiplierText,
                            onValueChange = onStepMultiplierTextChange,
                            label = { Text("倍率 (如 2.5)") },
                            modifier = Modifier.weight(0.8f),
                            singleLine = true
                        )
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(6666, 10888, 20000, 38888, 52000).forEach { preset ->
                        AssistChip(
                            onClick = {
                                onStepTargetTextChange(preset.toString())
                                onStepEnabledChange(true)
                            },
                            label = { Text("$preset 步") }
                        )
                    }
                }
            }
        }

        // 3. Ad Hygiene / Ad-Block Card
        Card(
            Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.dp, MsColors.CardBorder)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(34.dp).clip(CircleShape).background(MsColors.AmberSoft), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Block, null, tint = MsColors.Amber, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("分身广告净化", fontWeight = FontWeight.Bold)
                            Text(
                                "拦截第三方开屏/插屏广告 SDK 组件 · 已净化 ${runtimeStatus?.adsBlockedCount ?: 0} 次",
                                style = MaterialTheme.typography.labelSmall,
                                color = MsColors.TextSecondary
                            )
                        }
                    }
                    Switch(checked = adBlockEnabled, onCheckedChange = onAdBlockEnabledChange)
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("自动跳过第三方广告 SDK 开屏/插屏页", style = MaterialTheme.typography.bodySmall, color = MsColors.TextSecondary)
                    Switch(checked = adBlockSkipSplash, onCheckedChange = onAdBlockSkipSplashChange)
                }
            }
        }
    }
}
