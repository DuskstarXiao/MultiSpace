package com.multispace.app.features

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.multispace.app.MultiSpaceApplication
import com.multispace.app.core.CoordTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Foreground GPS multi-waypoint route playback service (线路模拟自动跑图).
 * Interpolates WGS-84 coordinates along any N-waypoint route at exact Haversine speed (m/s),
 * supporting ROUND_TRIP (循环往返), LOOP (闭环绕圈), and ONCE (单程停驻) modes.
 */
class RouteSimulatorService : Service() {

    data class RouteWaypoint(
        val lat: Double,
        val lng: Double,
        val label: String = ""
    )

    companion object {
        private const val CHANNEL_ID = "ms_route_sim_channel"
        private const val NOTIF_ID = 2002

        const val LOOP_ROUND_TRIP = "ROUND_TRIP"
        const val LOOP_CLOSED = "LOOP"
        const val LOOP_ONCE = "ONCE"

        private val _runningState = MutableStateFlow(RouteSimStatus())
        val runningState: StateFlow<RouteSimStatus> = _runningState

        fun encodeWaypoints(points: List<RouteWaypoint>): String {
            val arr = JSONArray()
            points.forEach { p ->
                arr.put(
                    JSONObject().apply {
                        put("lat", p.lat)
                        put("lng", p.lng)
                        put("label", p.label)
                    }
                )
            }
            return arr.toString()
        }

        fun decodeWaypoints(json: String?): List<RouteWaypoint> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(json)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val lat = o.optDouble("lat", Double.NaN)
                        val lng = o.optDouble("lng", Double.NaN)
                        if (!lat.isNaN() && !lng.isNaN()) {
                            add(RouteWaypoint(lat, lng, o.optString("label", "航点${i + 1}")))
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun computeTotalDistanceMeters(points: List<RouteWaypoint>, closedLoop: Boolean = false): Double {
            if (points.size < 2) return 0.0
            var total = 0.0
            for (i in 0 until points.size - 1) {
                total += CoordTransform.distanceMeters(
                    points[i].lat, points[i].lng, points[i + 1].lat, points[i + 1].lng
                )
            }
            if (closedLoop && points.size >= 3) {
                total += CoordTransform.distanceMeters(
                    points.last().lat, points.last().lng, points.first().lat, points.first().lng
                )
            }
            return total
        }

        fun startMultiWaypointRoute(
            context: Context,
            instanceId: String,
            clonePkg: String,
            waypoints: List<RouteWaypoint>,
            speedMps: Float,
            loopMode: String = LOOP_ROUND_TRIP
        ) {
            if (waypoints.size < 2) return
            val intent = Intent(context, RouteSimulatorService::class.java).apply {
                putExtra("instanceId", instanceId)
                putExtra("clonePkg", clonePkg)
                putExtra("waypointsJson", encodeWaypoints(waypoints))
                putExtra("speedMps", speedMps)
                putExtra("loopMode", loopMode)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startRoute(
            context: Context,
            instanceId: String,
            clonePkg: String,
            startLat: Double,
            startLng: Double,
            endLat: Double,
            endLng: Double,
            speedMps: Float
        ) {
            startMultiWaypointRoute(
                context = context,
                instanceId = instanceId,
                clonePkg = clonePkg,
                waypoints = listOf(
                    RouteWaypoint(startLat, startLng, "起点"),
                    RouteWaypoint(endLat, endLng, "终点")
                ),
                speedMps = speedMps,
                loopMode = LOOP_ROUND_TRIP
            )
        }

        fun stopRoute(context: Context) {
            context.stopService(Intent(context, RouteSimulatorService::class.java))
        }
    }

    data class RouteSimStatus(
        val active: Boolean = false,
        val clonePkg: String = "",
        val currentLat: Double = 0.0,
        val currentLng: Double = 0.0,
        val progress: Float = 0f,
        val currentSegment: Int = 0,
        val totalSegments: Int = 0,
        val totalMeters: Double = 0.0,
        val speedMps: Float = 0f
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var simJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification("多航点虚拟路线自动跑图中"), fgsType)
        val instanceId = intent?.getStringExtra("instanceId") ?: return START_NOT_STICKY
        val clonePkg = intent.getStringExtra("clonePkg") ?: return START_NOT_STICKY
        val speed = intent.getFloatExtra("speedMps", 4.5f).coerceAtLeast(0.5f)
        val loopMode = intent.getStringExtra("loopMode") ?: LOOP_ROUND_TRIP

        val parsed = decodeWaypoints(intent.getStringExtra("waypointsJson"))
        val basePoints = if (parsed.size >= 2) {
            parsed
        } else {
            val sLat = intent.getDoubleExtra("startLat", 31.230416)
            val sLng = intent.getDoubleExtra("startLng", 121.473701)
            val eLat = intent.getDoubleExtra("endLat", 31.240416)
            val eLng = intent.getDoubleExtra("endLng", 121.483701)
            listOf(RouteWaypoint(sLat, sLng, "起点"), RouteWaypoint(eLat, eLng, "终点"))
        }

        val effectivePath = if (loopMode == LOOP_CLOSED && basePoints.size >= 3) {
            basePoints + basePoints.first()
        } else {
            basePoints
        }
        val totalDist = computeTotalDistanceMeters(effectivePath, closedLoop = false).coerceAtLeast(1.0)
        val segCount = (effectivePath.size - 1).coerceAtLeast(1)

        simJob?.cancel()
        simJob = scope.launch {
            val repo = MultiSpaceApplication.instance.repository
            val clone = repo.cloneDao.findByClonePackage(clonePkg) ?: return@launch

            var segIndex = 0
            var segFraction = 0.0
            var forward = true

            while (isActive) {
                val pA = effectivePath[segIndex]
                val pB = effectivePath[segIndex + 1]
                val segLen = CoordTransform.distanceMeters(pA.lat, pA.lng, pB.lat, pB.lng).coerceAtLeast(1.0)
                val segStep = (speed.toDouble() / segLen).coerceIn(0.001, 1.0)
                val (lat, lng) = CoordTransform.interpolate(pA.lat to pA.lng, pB.lat to pB.lng, segFraction)
                val bearing = if (forward) {
                    CoordTransform.bearingDegrees(pA.lat, pA.lng, pB.lat, pB.lng)
                } else {
                    CoordTransform.bearingDegrees(pB.lat, pB.lng, pA.lat, pA.lng)
                }

                val overallProgress = ((segIndex + segFraction) / segCount.toDouble()).toFloat().coerceIn(0f, 1f)
                val env = (repo.cloneDao.getEnvConfig(instanceId)
                    ?: com.multispace.app.data.CloneEnvConfigEntity(instanceId = instanceId))
                    .copy(
                        mockLocationEnabled = true,
                        mockLatWgs84 = lat,
                        mockLngWgs84 = lng,
                        mockLocationLabel = "线路跑图 ${segIndex + 1}/$segCount (%.4f, %.4f)".format(lat, lng)
                    )
                repo.saveAndSyncEnvConfig(clone = clone, env = env, speedMps = speed, bearing = bearing)
                _runningState.value = RouteSimStatus(
                    active = true,
                    clonePkg = clonePkg,
                    currentLat = lat,
                    currentLng = lng,
                    progress = overallProgress,
                    currentSegment = segIndex + 1,
                    totalSegments = segCount,
                    totalMeters = totalDist,
                    speedMps = speed
                )

                if (forward) {
                    segFraction += segStep
                    if (segFraction >= 1.0) {
                        if (segIndex + 1 < segCount) {
                            segIndex++
                            segFraction = 0.0
                        } else {
                            when (loopMode) {
                                LOOP_ONCE -> {
                                    // Deliver exact final destination coordinate before stopping
                                    val endEnv = (repo.cloneDao.getEnvConfig(instanceId)
                                        ?: com.multispace.app.data.CloneEnvConfigEntity(instanceId = instanceId))
                                        .copy(
                                            mockLocationEnabled = true,
                                            mockLatWgs84 = pB.lat,
                                            mockLngWgs84 = pB.lng,
                                            mockLocationLabel = "线路跑图 已抵达终点 (%.4f, %.4f)".format(pB.lat, pB.lng)
                                        )
                                    repo.saveAndSyncEnvConfig(clone = clone, env = endEnv, speedMps = 0f, bearing = bearing)
                                    _runningState.value = RouteSimStatus(
                                        active = true,
                                        clonePkg = clonePkg,
                                        currentLat = pB.lat,
                                        currentLng = pB.lng,
                                        progress = 1.0f,
                                        currentSegment = segCount,
                                        totalSegments = segCount,
                                        totalMeters = totalDist,
                                        speedMps = 0f
                                    )
                                    segFraction = 1.0
                                    break
                                }
                                LOOP_CLOSED -> {
                                    segIndex = 0
                                    segFraction = 0.0
                                }
                                else -> { // ROUND_TRIP
                                    segFraction = 1.0
                                    forward = false
                                }
                            }
                        }
                    }
                } else {
                    segFraction -= segStep
                    if (segFraction <= 0.0) {
                        if (segIndex > 0) {
                            segIndex--
                            segFraction = 1.0
                        } else {
                            segFraction = 0.0
                            forward = true
                        }
                    }
                }
                delay(1000L)
            }
            if (loopMode == LOOP_ONCE) {
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        simJob?.cancel()
        scope.cancel()
        _runningState.value = RouteSimStatus(active = false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "虚拟路线模拟", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("MultiSpace 线路模拟跑图")
            .setContentText(text)
            .setOngoing(true)
            .build()
    }
}
