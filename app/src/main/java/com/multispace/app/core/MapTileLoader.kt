package com.multispace.app.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

enum class MapLayer(val id: String, val title: String, val usesGcj02: Boolean) {
    AMAP_STANDARD("amap_std", "高德标准", true),
    AMAP_SATELLITE("amap_sat", "高德卫星", true),
    OSM_STANDARD("osm", "OSM 全球", false)
}

/**
 * Pure-Kotlin lightweight interactive map tile engine (Amap GCJ-02 / Satellite / OSM WGS-84).
 * Zero commercial SDK keys, zero WebView ANR risk, with in-memory LRU + private disk cache.
 */
object MapTileLoader {
    const val TILE_SIZE = 256.0

    private val memCache = object : LruCache<String, ImageBitmap>(64) {}
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun trimMemory() {
        memCache.evictAll()
    }

    fun wgs84ToDisplay(latWgs: Double, lngWgs: Double, layer: MapLayer): Pair<Double, Double> =
        if (layer.usesGcj02) CoordTransform.wgs84ToGcj02(latWgs, lngWgs) else latWgs to lngWgs

    fun displayToWgs84(dispLat: Double, dispLng: Double, layer: MapLayer): Pair<Double, Double> =
        if (layer.usesGcj02) CoordTransform.gcj02ToWgs84(dispLat, dispLng) else dispLat to dispLng

    /** Converts display lat/lng to global Web Mercator pixel space at zoom `z`. */
    fun latLngToWorldPixel(lat: Double, lng: Double, zoom: Int): Pair<Double, Double> {
        val clampedLat = lat.coerceIn(-85.0511, 85.0511)
        val n = 2.0.pow(zoom.toDouble())
        val x = (lng + 180.0) / 360.0 * n * TILE_SIZE
        val latRad = Math.toRadians(clampedLat)
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n * TILE_SIZE
        return x to y
    }

    /** Converts global Web Mercator pixel coordinates back to display lat/lng. */
    fun worldPixelToLatLng(px: Double, py: Double, zoom: Int): Pair<Double, Double> {
        val worldSize = 2.0.pow(zoom.toDouble()) * TILE_SIZE
        val wrappedX = ((px % worldSize) + worldSize) % worldSize
        val clampedY = py.coerceIn(0.0, worldSize)
        val lng = wrappedX / worldSize * 360.0 - 180.0
        val n = PI - 2.0 * PI * clampedY / worldSize
        val lat = Math.toDegrees(atan(sinh(n)))
        return lat.coerceIn(-85.0511, 85.0511) to lng.coerceIn(-180.0, 180.0)
    }

    fun getCached(layer: MapLayer, z: Int, x: Int, y: Int): ImageBitmap? =
        memCache.get(cacheKey(layer, z, x, y))

    suspend fun fetchTile(context: Context, layer: MapLayer, z: Int, x: Int, y: Int): ImageBitmap? {
        val maxTile = 1 shl z
        if (y < 0 || y >= maxTile) return null
        val normX = ((x % maxTile) + maxTile) % maxTile
        val key = cacheKey(layer, z, normX, y)
        memCache.get(key)?.let { return it }
        if (!inFlight.add(key)) return null

        return try {
            withContext(Dispatchers.IO) {
                val diskDir = File(context.cacheDir, "map_tiles/${layer.id}/$z")
                val diskFile = File(diskDir, "${normX}_${y}.png")
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                if (diskFile.isFile && diskFile.length() > 100) {
                    BitmapFactory.decodeFile(diskFile.absolutePath, opts)?.asImageBitmap()
                        ?.also { memCache.put(key, it) }
                        ?.let { return@withContext it }
                }
                val urlStr = buildTileUrl(layer, z, normX, y)
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 6000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "MultiSpace-MapPicker/1.0 (Android)")
                }
                try {
                    if (conn.responseCode == 200) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        val img = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                        if (img != null) {
                            memCache.put(key, img)
                            runCatching {
                                diskDir.mkdirs()
                                diskFile.writeBytes(bytes)
                            }
                            return@withContext img
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            inFlight.remove(key)
        }
    }

    private fun cacheKey(layer: MapLayer, z: Int, x: Int, y: Int) = "${layer.id}_${z}_${x}_${y}"

    private fun buildTileUrl(layer: MapLayer, z: Int, x: Int, y: Int): String {
        val sub = ((x + y) and 3) + 1
        return when (layer) {
            MapLayer.AMAP_STANDARD ->
                "https://webrd0$sub.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=$x&y=$y&z=$z"
            MapLayer.AMAP_SATELLITE ->
                "https://webst0$sub.is.autonavi.com/appmaptile?style=6&x=$x&y=$y&z=$z"
            MapLayer.OSM_STANDARD ->
                "https://tile.openstreetmap.org/$z/$x/$y.png"
        }
    }
}
