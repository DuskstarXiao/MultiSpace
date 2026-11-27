package com.multispace.app.features

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.multispace.app.core.CoordTransform
import com.multispace.app.core.HostDeviceSnapshot
import com.multispace.app.core.MapLayer
import com.multispace.app.core.MapTileLoader
import com.multispace.app.ui.MsColors
import com.multispace.app.ui.MultiSpaceTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Full-screen interactive tile map picker supporting Amap Standard (GCJ-02), Amap Satellite,
 * and OpenStreetMap (WGS-84), real current-device GPS acquisition, landmark search,
 * directional fine-tuning, and one-tap launch into Floating Joystick roaming.
 */
class MapPickerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_INIT_LAT = "init_lat"
        const val EXTRA_INIT_LNG = "init_lng"
        const val EXTRA_INIT_LABEL = "init_label"
        const val EXTRA_CLONE_NAME = "clone_name"
        const val EXTRA_RESULT_LAT = "result_lat"
        const val EXTRA_RESULT_LNG = "result_lng"
        const val EXTRA_RESULT_LABEL = "result_label"
        const val EXTRA_START_JOYSTICK = "start_joystick"
    }

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initLat = intent.getDoubleExtra(EXTRA_INIT_LAT, 31.230416)
        val initLng = intent.getDoubleExtra(EXTRA_INIT_LNG, 121.473701)
        val initLabel = intent.getStringExtra(EXTRA_INIT_LABEL).orEmpty().ifBlank { "已选位置" }
        val cloneName = intent.getStringExtra(EXTRA_CLONE_NAME).orEmpty()

        setContent {
            MultiSpaceTheme {
                val ctx = LocalContext.current
                var latWgs by remember { mutableDoubleStateOf(initLat) }
                var lngWgs by remember { mutableDoubleStateOf(initLng) }
                var label by remember { mutableStateOf(initLabel) }
                var zoom by remember { mutableIntStateOf(15) }
                var layer by remember { mutableStateOf(MapLayer.AMAP_STANDARD) }
                var searchQuery by remember { mutableStateOf("") }
                var showResults by remember { mutableStateOf(false) }
                var onlinePois by remember { mutableStateOf<List<CoordTransform.GeoPoint>>(emptyList()) }
                var searchingOnline by remember { mutableStateOf(false) }

                val (gcjLat, gcjLng) = remember(latWgs, lngWgs) {
                    CoordTransform.wgs84ToGcj02(latWgs, lngWgs)
                }

                // Debounced online geocoding merged with instant local landmarks
                LaunchedEffect(searchQuery, showResults) {
                    val q = searchQuery.trim()
                    if (!showResults || q.length < 2 || q.split(",", "，", " ").mapNotNull { it.toDoubleOrNull() }.size >= 2) {
                        onlinePois = emptyList()
                        searchingOnline = false
                        return@LaunchedEffect
                    }
                    delay(380L)
                    searchingOnline = true
                    onlinePois = withContext(Dispatchers.IO) { CoordTransform.searchOnlinePois(q) }
                    searchingOnline = false
                }

                val filteredPois = remember(searchQuery, onlinePois) {
                    val q = searchQuery.trim()
                    val local = if (q.isEmpty()) {
                        CoordTransform.SEARCH_POIS.take(8)
                    } else {
                        CoordTransform.SEARCH_POIS.filter { it.name.contains(q, ignoreCase = true) }
                    }
                    (local + onlinePois).distinctBy { "${it.name}_${"%.4f".format(it.latWgs84)}" }
                }

                fun returnSelection(startJoystick: Boolean) {
                    setResult(
                        Activity.RESULT_OK,
                        Intent().apply {
                            putExtra(EXTRA_RESULT_LAT, latWgs)
                            putExtra(EXTRA_RESULT_LNG, lngWgs)
                            putExtra(EXTRA_RESULT_LABEL, label)
                            putExtra(EXTRA_START_JOYSTICK, startJoystick)
                        }
                    )
                    finish()
                }

                fun doLocateRealDevice() {
                    Toast.makeText(ctx, "正在获取当前设备真实位置...", Toast.LENGTH_SHORT).show()
                    HostDeviceSnapshot.requestFreshRealLocation(ctx) { rLat, rLng, fromReal, provider ->
                        latWgs = rLat
                        lngWgs = rLng
                        zoom = 16
                        if (fromReal) {
                            label = "本机当前真实位置 ($provider)"
                            Toast.makeText(ctx, "已定位到当前设备真实位置", Toast.LENGTH_SHORT).show()
                        } else {
                            label = "参考默认位置（请确保设备已开启定位服务）"
                            Toast.makeText(ctx, "当前设备暂无 GPS 实时定位，已展示参考坐标", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                val locationPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { perms ->
                    val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                        perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                    if (granted) {
                        doLocateRealDevice()
                    } else {
                        Toast.makeText(ctx, "未授予定位权限，无法读取本机真实 GPS", Toast.LENGTH_SHORT).show()
                    }
                }

                fun tryLocateRealDevice() {
                    val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
                        PackageManager.PERMISSION_GRANTED
                    val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                        PackageManager.PERMISSION_GRANTED
                    if (hasFine || hasCoarse) {
                        doLocateRealDevice()
                    } else {
                        locationPermLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                }

                fun nudge(meters: Double, bearing: Double, desc: String) {
                    val (nLat, nLng) = HostDeviceSnapshot.offsetCoordMeters(latWgs, lngWgs, meters, bearing)
                    latWgs = nLat
                    lngWgs = nLng
                    label = "地图微调 ($desc)"
                }

                Box(modifier = Modifier.fillMaxSize().background(MsColors.Canvas)) {
                    // 1. Full-screen interactive tile map canvas (pan + two-finger pinch zoom)
                    InteractiveTileMap(
                        latWgs84 = latWgs,
                        lngWgs84 = lngWgs,
                        zoom = zoom,
                        layer = layer,
                        interactive = true,
                        onCenterChanged = { newLat, newLng ->
                            latWgs = newLat
                            lngWgs = newLng
                            label = "地图拖动选点"
                        },
                        onZoomChanged = { newZoom ->
                            zoom = newZoom.coerceIn(4, 18)
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // 2. Center crosshair drop-pin (Amap / WeChat style: pan map under fixed pin)
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(bottom = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MsColors.TextPrimary.copy(alpha = 0.88f),
                            shadowElevation = 4.dp
                        ) {
                            Text(
                                text = label.take(18),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Icon(
                            Icons.Default.LocationOn,
                            contentDescription = "中心选点标",
                            tint = MsColors.Rose,
                            modifier = Modifier.size(40.dp)
                        )
                    }

                    // 3. Top floating search bar & POI suggestions
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 14.dp)
                    ) {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { finish() }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = MsColors.TextPrimary)
                                }
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = {
                                        searchQuery = it
                                        showResults = true
                                    },
                                    placeholder = { Text("搜城市/地标 或 纬,经(高德)", style = MaterialTheme.typography.bodySmall) },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = Color.Transparent,
                                        unfocusedBorderColor = Color.Transparent
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = ""; showResults = false }) {
                                        Icon(Icons.Default.Close, contentDescription = "清空", tint = MsColors.TextSecondary)
                                    }
                                }
                                IconButton(onClick = {
                                    val parts = searchQuery.split(",", "，", " ").mapNotNull { it.trim().toDoubleOrNull() }
                                    if (parts.size >= 2) {
                                        val (wLat, wLng) = if (layer.usesGcj02) {
                                            CoordTransform.gcj02ToWgs84(parts[0], parts[1])
                                        } else {
                                            parts[0] to parts[1]
                                        }
                                        latWgs = wLat
                                        lngWgs = wLng
                                        zoom = 16
                                        label = "坐标定位 (${"%.4f".format(wLat)}, ${"%.4f".format(wLng)})"
                                        showResults = false
                                    } else {
                                        showResults = !showResults
                                    }
                                }) {
                                    Icon(Icons.Default.Search, contentDescription = "搜索", tint = MsColors.Primary)
                                }
                            }
                        }

                        if (showResults) {
                            Spacer(Modifier.height(6.dp))
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(max = 230.dp)
                            ) {
                                LazyColumn {
                                    if (searchingOnline) {
                                        item {
                                            Text(
                                                "正在联网搜索地标...",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MsColors.Primary,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                    if (filteredPois.isEmpty() && !searchingOnline) {
                                        item {
                                            Text(
                                                "未找到匹配地点，可直接输入「纬度,经度」精确定位",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MsColors.TextSecondary,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                            )
                                        }
                                    }
                                    items(filteredPois) { poi ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    latWgs = poi.latWgs84
                                                    lngWgs = poi.lngWgs84
                                                    label = poi.name
                                                    zoom = 15
                                                    searchQuery = poi.name
                                                    showResults = false
                                                }
                                                .padding(horizontal = 16.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(Icons.Default.LocationOn, null, tint = MsColors.Primary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(10.dp))
                                            Text(poi.name, style = MaterialTheme.typography.bodyMedium, color = MsColors.TextPrimary)
                                        }
                                        HorizontalDivider(color = MsColors.Divider)
                                    }
                                }
                            }
                        }
                    }

                    // 4. Right floating map controls (Layer toggle, Real GPS, Zoom +/-)
                    Column(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 14.dp, bottom = 72.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White,
                            shadowElevation = 4.dp,
                            border = BorderStroke(1.dp, MsColors.CardBorder),
                            modifier = Modifier.clickable {
                                val next = (MapLayer.entries.indexOf(layer) + 1) % MapLayer.entries.size
                                layer = MapLayer.entries[next]
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Layers, contentDescription = "切换图层", tint = MsColors.Primary, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(layer.title, style = MaterialTheme.typography.labelMedium, color = MsColors.TextPrimary)
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = Color.White,
                            shadowElevation = 5.dp,
                            border = BorderStroke(1.dp, MsColors.CardBorder)
                        ) {
                            IconButton(onClick = { tryLocateRealDevice() }) {
                                Icon(Icons.Default.MyLocation, contentDescription = "定位到本机真实位置", tint = MsColors.Primary)
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White,
                            shadowElevation = 5.dp,
                            border = BorderStroke(1.dp, MsColors.CardBorder)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(onClick = { zoom = (zoom + 1).coerceAtMost(18) }) {
                                    Icon(Icons.Default.Add, contentDescription = "放大", tint = MsColors.TextPrimary)
                                }
                                HorizontalDivider(modifier = Modifier.width(30.dp), color = MsColors.Divider)
                                IconButton(onClick = { zoom = (zoom - 1).coerceAtLeast(4) }) {
                                    Icon(Icons.Default.Remove, contentDescription = "缩小", tint = MsColors.TextPrimary)
                                }
                            }
                        }
                    }

                    // 5. Bottom elevated selection card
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
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = if (cloneName.isNotBlank()) "为「$cloneName」选点 · $label" else label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MsColors.TextPrimary
                                    )
                                    Text(
                                        text = "WGS84: ${"%.6f".format(latWgs)}, ${"%.6f".format(lngWgs)}  |  高德GCJ02: ${"%.6f".format(gcjLat)}, ${"%.6f".format(gcjLng)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MsColors.TextSecondary
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MsColors.PrimarySoft
                                ) {
                                    Text(
                                        "Z$zoom",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MsColors.Primary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AssistChip(onClick = { nudge(50.0, 0.0, "北+50m") }, label = { Text("北+50m") })
                                AssistChip(onClick = { nudge(50.0, 180.0, "南+50m") }, label = { Text("南+50m") })
                                AssistChip(onClick = { nudge(50.0, 270.0, "西+50m") }, label = { Text("西+50m") })
                                AssistChip(onClick = { nudge(50.0, 90.0, "东+50m") }, label = { Text("东+50m") })
                                AssistChip(onClick = { tryLocateRealDevice() }, label = { Text("本机位置") })
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { returnSelection(startJoystick = false) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f).height(46.dp)
                                ) {
                                    Text("确认此位置", fontWeight = FontWeight.SemiBold)
                                }
                                Button(
                                    onClick = { returnSelection(startJoystick = true) },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MsColors.Primary),
                                    modifier = Modifier.weight(1.25f).height(46.dp)
                                ) {
                                    Icon(Icons.Default.Gamepad, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("选点并开摇杆", fontWeight = FontWeight.SemiBold)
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

/**
 * Reusable pure-Compose tile map Canvas rendering Amap (GCJ-02) / OSM (WGS-84) map tiles
 * with automatic offline grid fallback and drag-to-pan gesture support.
 */
@Composable
fun InteractiveTileMap(
    latWgs84: Double,
    lngWgs84: Double,
    zoom: Int,
    layer: MapLayer,
    interactive: Boolean,
    onCenterChanged: (Double, Double) -> Unit = { _, _ -> },
    onZoomChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var canvasSize by remember { mutableStateOf(IntSize(1080, 900)) }
    var tileRevision by remember { mutableIntStateOf(0) }

    val (dispLat, dispLng) = remember(latWgs84, lngWgs84, layer) {
        MapTileLoader.wgs84ToDisplay(latWgs84, lngWgs84, layer)
    }
    val (centerPx, centerPy) = remember(dispLat, dispLng, zoom) {
        MapTileLoader.latLngToWorldPixel(dispLat, dispLng, zoom)
    }

    val halfW = canvasSize.width / 2.0
    val halfH = canvasSize.height / 2.0
    val minTileX = floor((centerPx - halfW) / MapTileLoader.TILE_SIZE).toInt() - 1
    val maxTileX = floor((centerPx + halfW) / MapTileLoader.TILE_SIZE).toInt() + 1
    val minTileY = floor((centerPy - halfH) / MapTileLoader.TILE_SIZE).toInt() - 1
    val maxTileY = floor((centerPy + halfH) / MapTileLoader.TILE_SIZE).toInt() + 1

    LaunchedEffect(layer, zoom, minTileX, maxTileX, minTileY, maxTileY) {
        val maxIdx = 1 shl zoom
        for (tx in minTileX..maxTileX) {
            for (ty in minTileY..maxTileY) {
                if (ty < 0 || ty >= maxIdx) continue
                val normX = ((tx % maxIdx) + maxIdx) % maxIdx
                if (MapTileLoader.getCached(layer, zoom, normX, ty) == null) {
                    scope.launch {
                        val img = MapTileLoader.fetchTile(ctx, layer, zoom, normX, ty)
                        if (img != null) tileRevision++
                    }
                }
            }
        }
    }

    var latestCenterPx by remember { mutableDoubleStateOf(centerPx) }
    var latestCenterPy by remember { mutableDoubleStateOf(centerPy) }
    var latestZoom by remember { mutableIntStateOf(zoom) }
    latestCenterPx = centerPx
    latestCenterPy = centerPy
    latestZoom = zoom

    val gestureModifier = if (interactive) {
        Modifier.pointerInput(zoom, layer) {
            var pinchAccum = 1f
            detectTransformGestures { _, pan, zoomFactor, _ ->
                if (zoomFactor != 1f) {
                    pinchAccum *= zoomFactor
                    if (pinchAccum >= 1.45f) {
                        val nextZ = (latestZoom + 1).coerceAtMost(18)
                        if (nextZ != latestZoom) {
                            latestZoom = nextZ
                            onZoomChanged(nextZ)
                        }
                        pinchAccum = 1f
                        return@detectTransformGestures
                    } else if (pinchAccum <= 0.68f) {
                        val nextZ = (latestZoom - 1).coerceAtLeast(4)
                        if (nextZ != latestZoom) {
                            latestZoom = nextZ
                            onZoomChanged(nextZ)
                        }
                        pinchAccum = 1f
                        return@detectTransformGestures
                    }
                }
                if (pan != Offset.Zero) {
                    val nextPx = latestCenterPx - pan.x.toDouble()
                    val nextPy = latestCenterPy - pan.y.toDouble()
                    latestCenterPx = nextPx
                    latestCenterPy = nextPy
                    val (newDispLat, newDispLng) = MapTileLoader.worldPixelToLatLng(nextPx, nextPy, latestZoom)
                    val (newWgsLat, newWgsLng) = MapTileLoader.displayToWgs84(newDispLat, newDispLng, layer)
                    onCenterChanged(newWgsLat, newWgsLng)
                }
            }
        }
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .background(Color(0xFFE8EEF7))
            .onSizeChanged { canvasSize = it }
            .then(gestureModifier)
    ) {
        // Read revision to trigger redraw when async tiles arrive
        @Suppress("UNUSED_VARIABLE")
        val rev = tileRevision
        val tilePx = MapTileLoader.TILE_SIZE.toInt()
        val maxIdx = 1 shl zoom

        // Subtle fallback grid in case tiles are still loading or offline
        val gridColor = Color(0xFFD5DFEE)
        for (tx in minTileX..maxTileX) {
            for (ty in minTileY..maxTileY) {
                val drawX = (tx * MapTileLoader.TILE_SIZE - centerPx + size.width / 2.0).roundToInt()
                val drawY = (ty * MapTileLoader.TILE_SIZE - centerPy + size.height / 2.0).roundToInt()
                if (ty in 0 until maxIdx) {
                    val normX = ((tx % maxIdx) + maxIdx) % maxIdx
                    val img = MapTileLoader.getCached(layer, zoom, normX, ty)
                    if (img != null) {
                        drawImage(
                            image = img,
                            dstOffset = IntOffset(drawX, drawY),
                            dstSize = IntSize(tilePx + 1, tilePx + 1)
                        )
                    } else {
                        drawLine(gridColor, Offset(drawX.toFloat(), drawY.toFloat()), Offset((drawX + tilePx).toFloat(), drawY.toFloat()), 1f)
                        drawLine(gridColor, Offset(drawX.toFloat(), drawY.toFloat()), Offset(drawX.toFloat(), (drawY + tilePx).toFloat()), 1f)
                    }
                }
            }
        }
    }
}
