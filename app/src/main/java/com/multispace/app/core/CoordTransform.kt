package com.multispace.app.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Coordinate transformation utilities (GCJ-02 <-> WGS-84, BD-09 -> WGS-84) and preset cities
 * for virtual location & route simulation.
 */
object CoordTransform {

    data class GeoPoint(val name: String, val latWgs84: Double, val lngWgs84: Double)

    val PRESET_CITIES: List<GeoPoint> = listOf(
        GeoPoint("上海 · 人民广场", 31.230416, 121.473701),
        GeoPoint("北京 · 天安门", 39.907318, 116.391255),
        GeoPoint("深圳 · 市民中心", 22.543099, 114.057868),
        GeoPoint("杭州 · 西湖", 30.259610, 120.130260),
        GeoPoint("广州 · 广州塔", 23.106470, 113.318977),
        GeoPoint("成都 · 春熙路", 30.657349, 104.075796)
    )

    val SEARCH_POIS: List<GeoPoint> = listOf(
        GeoPoint("北京 · 天安门广场", 39.907318, 116.391255),
        GeoPoint("北京 · 北京大学", 39.991642, 116.304650),
        GeoPoint("北京 · 清华大学", 40.001875, 116.320420),
        GeoPoint("北京 · 中关村", 39.982534, 116.309560),
        GeoPoint("上海 · 人民广场", 31.230416, 121.473701),
        GeoPoint("上海 · 东方明珠", 31.241625, 121.495232),
        GeoPoint("上海 · 复旦大学", 31.298886, 121.498702),
        GeoPoint("上海 · 陆家嘴", 31.238920, 121.497040),
        GeoPoint("深圳 · 市民中心", 22.543099, 114.057868),
        GeoPoint("深圳 · 腾讯滨海大厦", 22.525634, 113.929356),
        GeoPoint("杭州 · 西湖断桥", 30.260292, 120.146350),
        GeoPoint("杭州 · 浙江大学紫金港", 30.304215, 120.081905),
        GeoPoint("广州 · 广州塔", 23.106470, 113.318977),
        GeoPoint("南京 · 新街口", 32.043918, 118.779350),
        GeoPoint("成都 · 春熙路", 30.657349, 104.075796),
        GeoPoint("武汉 · 光谷广场", 30.506150, 114.393560),
        GeoPoint("西安 · 钟楼", 34.261013, 108.942282),
        GeoPoint("重庆 · 解放碑", 29.558290, 106.572490),
        GeoPoint("东京 · 涩谷", 35.659482, 139.700560),
        GeoPoint("旧金山 · 金门大桥", 37.819929, -122.478255)
    )

    private const val A = 6378245.0
    private const val EE = 0.00669342162296594323

    fun wgs84ToGcj02(wgsLat: Double, wgsLng: Double): Pair<Double, Double> {
        if (outOfChina(wgsLat, wgsLng)) return wgsLat to wgsLng
        val d = delta(wgsLat, wgsLng)
        return (wgsLat + d.first) to (wgsLng + d.second)
    }

    fun gcj02ToWgs84(gcjLat: Double, gcjLng: Double): Pair<Double, Double> {
        if (outOfChina(gcjLat, gcjLng)) return gcjLat to gcjLng
        val d = delta(gcjLat, gcjLng)
        return (gcjLat - d.first) to (gcjLng - d.second)
    }

    fun bd09ToWgs84(bdLat: Double, bdLng: Double): Pair<Double, Double> {
        val x = bdLng - 0.0065
        val y = bdLat - 0.006
        val z = sqrt(x * x + y * y) - 0.00002 * sin(y * PI * 3000.0 / 180.0)
        val theta = kotlin.math.atan2(y, x) - 0.000003 * cos(x * PI * 3000.0 / 180.0)
        val gcjLng = z * cos(theta)
        val gcjLat = z * sin(theta)
        return gcj02ToWgs84(gcjLat, gcjLng)
    }

    fun interpolate(start: Pair<Double, Double>, end: Pair<Double, Double>, fraction: Double): Pair<Double, Double> {
        val f = fraction.coerceIn(0.0, 1.0)
        return (start.first + (end.first - start.first) * f) to (start.second + (end.second - start.second) * f)
    }

    /** Haversine great-circle distance in meters between two WGS-84 coordinates. */
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
            cos(rLat1) * cos(rLat2) * sin(dLng / 2.0) * sin(dLng / 2.0)
        val c = 2.0 * kotlin.math.atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return r * c
    }

    /** Initial forward azimuth in degrees [0, 360) from (lat1, lng1) to (lat2, lng2). */
    fun bearingDegrees(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val dLng = Math.toRadians(lng2 - lng1)
        val y = sin(dLng) * cos(rLat2)
        val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLng)
        val deg = Math.toDegrees(kotlin.math.atan2(y, x))
        return ((deg + 360.0) % 360.0).toFloat()
    }

    /**
     * Lightweight online geocoding via OpenStreetMap Nominatim (no commercial API key required).
     * Returns WGS-84 points cleanly or emptyList() on offline/timeout.
     */
    fun searchOnlinePois(query: String, limit: Int = 6): List<GeoPoint> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        return runCatching {
            val encoded = java.net.URLEncoder.encode(q, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?format=json&limit=$limit&accept-language=zh-CN&q=$encoded"
            val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 4500
                readTimeout = 5000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "MultiSpace-MapPicker/1.0 (Android)")
            }
            try {
                if (conn.responseCode != 200) return emptyList()
                val json = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val arr = org.json.JSONArray(json)
                val out = ArrayList<GeoPoint>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                    val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                    val rawName = obj.optString("display_name").ifBlank { obj.optString("name") }
                    val compactName = rawName.split(",").take(3).joinToString(" · ") { it.trim() }.ifBlank { q }
                    out.add(GeoPoint(compactName, lat, lon))
                }
                out
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
    }

    private fun outOfChina(lat: Double, lng: Double): Boolean =
        lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271

    private fun delta(lat: Double, lng: Double): Pair<Double, Double> {
        var dLat = transformLat(lng - 105.0, lat - 35.0)
        var dLng = transformLng(lng - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((A * (1 - EE)) / (magic * sqrtMagic) * PI)
        dLng = (dLng * 180.0) / (A / sqrtMagic * cos(radLat) * PI)
        return dLat to dLng
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLng(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
