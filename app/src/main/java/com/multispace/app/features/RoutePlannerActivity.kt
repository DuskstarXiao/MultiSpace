package com.multispace.app.features

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.multispace.app.core.HostDeviceSnapshot
import com.multispace.app.core.MapLayer
import com.multispace.app.core.MapTileLoader
import com.multispace.app.ui.MsColors
import com.multispace.app.ui.MultiSpaceTheme

/**
 * Full-screen interactive multi-waypoint route planner (线路模拟 · 规划线路自动跑图).
 * Users pan/pinch the Amap/OSM map, drop numbered waypoints, draw a live route polyline,
 * select walking/running/cycling/driving speed & loop mode, and launch continuous auto-run.
 */
class RoutePlannerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_INSTANCE_ID = "instance_id"
        const val EXTRA_CLONE_PKG = "clone_pkg"
        const val EXTRA_CLONE_NAME = "clone_name"
        const val EXTRA_INIT_LAT = "init_lat"
        const val EXTRA_INIT_LNG = "init_lng"
        const val EXTRA_WAYPOINTS_JSON = "waypoints_json"
        const val EXTRA_RESULT_WAYPOINTS_JSON = "result_waypoints_json"
    }

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val instanceId = intent.getStringExtra(EXTRA_INSTANCE_ID).orEmpty()
        val clonePkg = intent.getStringExtra(EXTRA_CLONE_PKG).orEmpty()
        val cloneName = intent.getStringExtra(EXTRA_CLONE_NAME).orEmpty().ifBlank { "当前分身" }
        val initLat = intent.getDoubleExtra(EXTRA_INIT_LAT, 31.230416)
        val initLng = intent.getDoubleExtra(EXTRA_INIT_LNG, 121.473701)
        val savedPoints = RouteSimulatorService.decodeWaypoints(intent.getStringExtra(EXTRA_WAYPOINTS_JSON))

        setContent {
            MultiSpaceTheme {
                val ctx = LocalContext.current
                val routeStatus by RouteSimulatorService.runningState.collectAsState()
                var centerLat by remember { mutableDoubleStateOf(savedPoints.firstOrNull()?.lat ?: initLat) }
                var centerLng by remember { mutableDoubleStateOf(savedPoints.firstOrNull()?.lng ?: initLng) }
                var zoom by remember { mutableIntStateOf(15) }
                var layer by remember { mutableStateOf(MapLayer.AMAP_STANDARD) }
                var mapSize by remember { mutableStateOf(IntSize(1080, 1200)) }

                val waypoints = remember {
                    mutableStateListOf<RouteSimulatorService.RouteWaypoint>().apply {
                        addAll(savedPoints)
                    }
                }
                var speedMps by remember { mutableFloatStateOf(3.2f) }
                var loopMode by remember { mutableStateOf(RouteSimulatorService.LOOP_ROUND_TRIP) }

                val totalMeters = RouteSimulatorService.computeTotalDistanceMeters(
                    waypoints,
                    closedLoop = loopMode == RouteSimulatorService.LOOP_CLOSED
                )
                val etaSec = if (speedMps > 0f) (totalMeters / speedMps).toInt() else 0
                val distDesc = if (totalMeters >= 1000.0) "%.2f km".format(totalMeters / 1000.0) else "${totalMeters.toInt()} m"
                val etaDesc = if (etaSec >= 60) "${etaSec / 60}分${etaSec % 60}秒" else "${etaSec}秒"

                fun returnSavedWaypoints() {
                    setResult(
                        Activity.RESULT_OK,
                        Intent().putExtra(
                            EXTRA_RESULT_WAYPOINTS_JSON,
                            RouteSimulatorService.encodeWaypoints(waypoints)
                        )
                    )
                }

                Box(modifier = Modifier.fillMaxSize().background(MsColors.Canvas)) {
                    // 1. Base interactive map canvas
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { mapSize = it }
                    ) {
                        InteractiveTileMap(
                            latWgs84 = centerLat,
                            lngWgs84 = centerLng,
                            zoom = zoom,
                            layer = layer,
                            interactive = true,
                            onCenterChanged = { nLat, nLng ->
                                centerLat = nLat
                                centerLng = nLng
                            },
                            onZoomChanged = { z -> zoom = z.coerceIn(4, 18) },
                            modifier = Modifier.fillMaxSize()
                        )

                        // 2. Live route polyline + numbered waypoint pins + live runner marker overlay
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val (dispCenterLat, dispCenterLng) = MapTileLoader.wgs84ToDisplay(centerLat, centerLng, layer)
                            val (cPx, cPy) = MapTileLoader.latLngToWorldPixel(dispCenterLat, dispCenterLng, zoom)
                            val halfW = size.width / 2.0
                            val halfH = size.height / 2.0

                            fun toScreen(latWgs: Double, lngWgs: Double): Offset {
                                val (dLat, dLng) = MapTileLoader.wgs84ToDisplay(latWgs, lngWgs, layer)
                                val (px, py) = MapTileLoader.latLngToWorldPixel(dLat, dLng, zoom)
                                return Offset((px - cPx + halfW).toFloat(), (py - cPy + halfH).toFloat())
                            }

                            val screenPts = waypoints.map { toScreen(it.lat, it.lng) }
                            if (screenPts.size >= 2) {
                                for (i in 0 until screenPts.size - 1) {
                                    drawLine(
                                        color = Color(0xFF2563EB),
                                        start = screenPts[i],
                                        end = screenPts[i + 1],
                                        strokeWidth = 9f,
                                        cap = StrokeCap.Round
                                    )
                                }
                                if (loopMode == RouteSimulatorService.LOOP_CLOSED && screenPts.size >= 3) {
                                    drawLine(
                                        color = Color(0xFF0EA5E9),
                                        start = screenPts.last(),
                                        end = screenPts.first(),
                                        strokeWidth = 7f,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
                                    )
                                }
                            }
                            screenPts.forEachIndexed { idx, pt ->
                                val pinColor = when (idx) {
                                    0 -> Color(0xFF10B981)
                                    screenPts.lastIndex -> Color(0xFFE11D48)
                                    else -> Color(0xFF2563EB)
                                }
                                drawCircle(color = Color.White, radius = 18f, center = pt)
                                drawCircle(color = pinColor, radius = 13f, center = pt)
                            }
                            if (routeStatus.active && routeStatus.clonePkg == clonePkg) {
                                val cur = toScreen(routeStatus.currentLat, routeStatus.currentLng)
                                drawCircle(color = Color(0x552563EB), radius = 30f, center = cur)
                                drawCircle(color = Color(0xFF38BDF8), radius = 14f, center = cur)
                            }
                        }
                    }

                    // 3. Fixed center drop crosshair for precise waypoint placement
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(bottom = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MsColors.TextPrimary.copy(alpha = 0.85f)
                        ) {
                            Text(
                                "拖动地图对准下一个航点",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                        Icon(Icons.Default.LocationOn, null, tint = MsColors.Primary, modifier = Modifier.size(36.dp))
                    }

                    // 4. Top header bar
                    Card(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { returnSavedWaypoints(); finish() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                            Column(Modifier.weight(1f)) {
                                Text("线路模拟 · $cloneName", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (waypoints.size >= 2) "已规划 ${waypoints.size} 个航点 · 总里程 $distDesc · 预计 $etaDesc"
                                    else "请添加至少 2 个航点，或点击「一键生成环线」",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MsColors.TextSecondary
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MsColors.PrimarySoft,
                                modifier = Modifier.clickable {
                                    val next = (MapLayer.entries.indexOf(layer) + 1) % MapLayer.entries.size
                                    layer = MapLayer.entries[next]
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Layers, null, tint = MsColors.Primary, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(layer.title, style = MaterialTheme.typography.labelSmall, color = MsColors.Primary)
                                }
                            }
                        }
                    }

                    // 5. Right zoom buttons
                    Surface(
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp, bottom = 110.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White,
                        shadowElevation = 5.dp,
                        border = BorderStroke(1.dp, MsColors.CardBorder)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = { zoom = (zoom + 1).coerceAtMost(18) }) {
                                Icon(Icons.Default.Add, contentDescription = "放大")
                            }
                            HorizontalDivider(modifier = Modifier.width(28.dp), color = MsColors.Divider)
                            IconButton(onClick = { zoom = (zoom - 1).coerceAtLeast(4) }) {
                                Icon(Icons.Default.Remove, contentDescription = "缩小")
                            }
                        }
                    }

                    // 6. Bottom route planning & playback control panel
                    Card(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(14.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 10.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Button(
                                    onClick = {
                                        waypoints.add(
                                            RouteSimulatorService.RouteWaypoint(
                                                centerLat,
                                                centerLng,
                                                "航点${waypoints.size + 1}"
                                            )
                                        )
                                        returnSavedWaypoints()
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1.3f)
                                ) {
                                    Icon(Icons.Default.AddLocationAlt, null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("添加航点 (${waypoints.size})")
                                }
                                OutlinedButton(
                                    onClick = {
                                        waypoints.clear()
                                        val (p1Lat, p1Lng) = centerLat to centerLng
                                        val (p2Lat, p2Lng) = HostDeviceSnapshot.offsetCoordMeters(p1Lat, p1Lng, 350.0, 90.0)
                                        val (p3Lat, p3Lng) = HostDeviceSnapshot.offsetCoordMeters(p2Lat, p2Lng, 350.0, 180.0)
                                        val (p4Lat, p4Lng) = HostDeviceSnapshot.offsetCoordMeters(p3Lat, p3Lng, 350.0, 270.0)
                                        waypoints.add(RouteSimulatorService.RouteWaypoint(p1Lat, p1Lng, "起点"))
                                        waypoints.add(RouteSimulatorService.RouteWaypoint(p2Lat, p2Lng, "东拐点"))
                                        waypoints.add(RouteSimulatorService.RouteWaypoint(p3Lat, p3Lng, "南拐点"))
                                        waypoints.add(RouteSimulatorService.RouteWaypoint(p4Lat, p4Lng, "西拐点"))
                                        loopMode = RouteSimulatorService.LOOP_CLOSED
                                        returnSavedWaypoints()
                                        Toast.makeText(ctx, "已生成 1.4km 环线（4航点）", Toast.LENGTH_SHORT).show()
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.AutoFixHigh, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("一键环线")
                                }
                                IconButton(
                                    onClick = { if (waypoints.isNotEmpty()) waypoints.removeAt(waypoints.lastIndex) },
                                    enabled = waypoints.isNotEmpty()
                                ) { Icon(Icons.Default.Undo, contentDescription = "撤销") }
                                IconButton(
                                    onClick = { waypoints.clear() },
                                    enabled = waypoints.isNotEmpty()
                                ) { Icon(Icons.Default.DeleteSweep, contentDescription = "清空", tint = MsColors.Rose) }
                            }

                            // Speed presets
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "步行 1.5m/s" to 1.5f,
                                    "跑步 3.2m/s" to 3.2f,
                                    "骑行 5.5m/s" to 5.5f,
                                    "驾车 13.8m/s" to 13.8f
                                ).forEach { (label, spd) ->
                                    FilterChip(
                                        selected = speedMps == spd,
                                        onClick = { speedMps = spd },
                                        label = { Text(label) }
                                    )
                                }
                            }

                            // Loop modes
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "循环往返" to RouteSimulatorService.LOOP_ROUND_TRIP,
                                    "闭环绕圈" to RouteSimulatorService.LOOP_CLOSED,
                                    "单程停驻" to RouteSimulatorService.LOOP_ONCE
                                ).forEach { (label, mode) ->
                                    AssistChip(
                                        onClick = { loopMode = mode },
                                        label = {
                                            Text(
                                                if (loopMode == mode) "✓ $label" else label,
                                                color = if (loopMode == mode) MsColors.Primary else MsColors.TextPrimary
                                            )
                                        }
                                    )
                                }
                            }

                            if (!routeStatus.active) {
                                Button(
                                    onClick = {
                                        if (waypoints.size < 2) {
                                            Toast.makeText(ctx, "请先添加至少 2 个航点，或点击「一键环线」", Toast.LENGTH_SHORT).show()
                                            return@Button
                                        }
                                        returnSavedWaypoints()
                                        RouteSimulatorService.startMultiWaypointRoute(
                                            context = ctx,
                                            instanceId = instanceId,
                                            clonePkg = clonePkg,
                                            waypoints = waypoints.toList(),
                                            speedMps = speedMps,
                                            loopMode = loopMode
                                        )
                                        Toast.makeText(ctx, "已启动线路自动跑图 (${speedMps}m/s)", Toast.LENGTH_SHORT).show()
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MsColors.Primary),
                                    modifier = Modifier.fillMaxWidth().height(48.dp)
                                ) {
                                    Icon(Icons.Default.PlayArrow, null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("开始线路模拟自动跑图", fontWeight = FontWeight.SemiBold)
                                }
                            } else {
                                Button(
                                    onClick = { RouteSimulatorService.stopRoute(ctx) },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MsColors.Rose),
                                    modifier = Modifier.fillMaxWidth().height(48.dp)
                                ) {
                                    Icon(Icons.Default.Stop, null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "停止跑图 · 进度 ${(routeStatus.progress * 100).toInt()}% (段 ${routeStatus.currentSegment}/${routeStatus.totalSegments})",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        MapTileLoader.trimMemory()
        super.onDestroy()
    }
}
