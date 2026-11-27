package com.multispace.app.core

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.telephony.TelephonyManager
import com.multispace.app.data.CloneEnvConfigEntity
import com.multispace.protocol.SandboxKernelMode
import java.util.Locale
import kotlin.math.cos
import kotlin.random.Random

/**
 * Captures the complete authentic current host device environment (all hardware Build fields,
 * Android version/patch, real ANDROID_ID, active Wi-Fi SSID/BSSID/IP/Gateway/Netmask/DNS,
 * carrier, and live GPS) so every clone can either 1:1 mirror or fine-tune realistically.
 */
object HostDeviceSnapshot {

    data class RealDeviceEnv(
        val brand: String,
        val manufacturer: String,
        val model: String,
        val device: String,
        val product: String,
        val board: String,
        val hardware: String,
        val fingerprint: String,
        val display: String,
        val buildId: String,
        val buildType: String,
        val buildTags: String,
        val androidRelease: String,
        val incremental: String,
        val securityPatch: String,
        val androidId: String,
        val imei: String,
        val imei2: String,
        val serial: String,
        val macAddress: String,
        val simOperatorName: String,
        val wifiSsid: String,
        val wifiBssid: String,
        val wifiIp: String,
        val wifiGateway: String,
        val wifiNetmask: String,
        val wifiDns: String,
        val latWgs84: Double,
        val lngWgs84: Double,
        val altitude: Double,
        val hasRealLocation: Boolean,
        val sdkInt: Int,
        val isHarmonyOrEmui: Boolean = false
    )

    fun isHarmonyOrEmuiHost(): Boolean {
        val brand = Build.BRAND.orEmpty().lowercase(Locale.US)
        val mfr = Build.MANUFACTURER.orEmpty().lowercase(Locale.US)
        val hasBuildEx = runCatching { Class.forName("com.huawei.system.BuildEx"); true }.getOrDefault(false)
        return hasBuildEx || brand.contains("huawei") || brand.contains("honor") || mfr.contains("huawei")
    }

    fun recommendedKernelMode(): SandboxKernelMode = when {
        Build.VERSION.SDK_INT >= 35 -> SandboxKernelMode.ANDROID_NEXT_17
        isHarmonyOrEmuiHost() -> SandboxKernelMode.HARMONY_COMPAT
        else -> SandboxKernelMode.STANDARD_V2
    }

    private const val PREF_FILE = "ms_kernel_prefs"
    private const val KEY_KERNEL_MODE = "preferred_kernel_mode"

    fun getPreferredKernelMode(context: Context): SandboxKernelMode {
        val saved = runCatching {
            context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).getString(KEY_KERNEL_MODE, null)
        }.getOrNull()
        return if (!saved.isNullOrBlank()) SandboxKernelMode.fromId(saved) else recommendedKernelMode()
    }

    fun setPreferredKernelMode(context: Context, mode: SandboxKernelMode) {
        runCatching {
            context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_KERNEL_MODE, mode.id)
                .apply()
        }
    }

    @SuppressLint("HardwareIds", "MissingPermission")
    fun capture(context: Context): RealDeviceEnv {
        val aid = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "0000000000000000" }

        var ssid = ""
        var bssid = ""
        var mac = ""
        var ipStr = "192.168.1.108"
        var gwStr = "192.168.1.1"
        var maskStr = "255.255.255.0"
        var dnsStr = "223.5.5.5"

        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val info = wm?.connectionInfo
            val rawSsid = info?.ssid.orEmpty().trim('"')
            if (rawSsid.isNotBlank() && rawSsid != "<unknown ssid>") ssid = rawSsid
            val rawBssid = info?.bssid.orEmpty()
            if (rawBssid.isNotBlank() && rawBssid != "02:00:00:00:00:00") bssid = rawBssid
            val rawMac = info?.macAddress.orEmpty()
            if (rawMac.isNotBlank() && rawMac != "02:00:00:00:00:00") mac = rawMac

            @Suppress("DEPRECATION")
            val dhcp = wm?.dhcpInfo
            if (dhcp != null) {
                if (dhcp.ipAddress != 0) ipStr = intToIpv4(dhcp.ipAddress)
                if (dhcp.gateway != 0) gwStr = intToIpv4(dhcp.gateway)
                if (dhcp.netmask != 0) maskStr = intToIpv4(dhcp.netmask)
                if (dhcp.dns1 != 0) dnsStr = intToIpv4(dhcp.dns1)
            }
        }
        if (ssid.isBlank()) ssid = "Home-WiFi-5G"
        if (bssid.isBlank()) bssid = "02:00:00:11:22:33"
        if (mac.isBlank()) mac = bssid

        val simOp = runCatching {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            tm?.simOperatorName?.takeIf { it.isNotBlank() }
                ?: tm?.networkOperatorName?.takeIf { it.isNotBlank() }
        }.getOrNull().orEmpty().ifBlank { "中国移动" }

        @Suppress("DEPRECATION")
        val rawSerial = runCatching { Build.SERIAL }.getOrNull().orEmpty()
            .takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
            ?: deriveDeterministicSerial(aid)

        val imei1 = generateLuhnImei("86" + aid.filter { it.isDigit() }.padEnd(12, '5').take(12))
        val imei2 = generateLuhnImei("86" + aid.reversed().filter { it.isDigit() }.padEnd(12, '7').take(12))

        var bestLoc: Location? = null
        runCatching {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            for (p in providers) {
                val loc = runCatching { lm?.getLastKnownLocation(p) }.getOrNull()
                if (loc != null && (bestLoc == null || loc.time > bestLoc!!.time)) {
                    bestLoc = loc
                }
            }
        }

        val hasLoc = bestLoc != null
        val lat = bestLoc?.latitude ?: 31.230416
        val lng = bestLoc?.longitude ?: 121.473701
        val alt = if (bestLoc != null && bestLoc!!.hasAltitude()) bestLoc!!.altitude else 15.0

        return RealDeviceEnv(
            brand = Build.BRAND.orEmpty(),
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            device = Build.DEVICE.orEmpty(),
            product = Build.PRODUCT.orEmpty(),
            board = Build.BOARD.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            fingerprint = Build.FINGERPRINT.orEmpty(),
            display = Build.DISPLAY.orEmpty(),
            buildId = Build.ID.orEmpty(),
            buildType = Build.TYPE.orEmpty(),
            buildTags = Build.TAGS.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            incremental = Build.VERSION.INCREMENTAL.orEmpty(),
            securityPatch = Build.VERSION.SECURITY_PATCH.orEmpty(),
            androidId = aid,
            imei = imei1,
            imei2 = imei2,
            serial = rawSerial,
            macAddress = mac,
            simOperatorName = simOp,
            wifiSsid = ssid,
            wifiBssid = bssid,
            wifiIp = ipStr,
            wifiGateway = gwStr,
            wifiNetmask = maskStr,
            wifiDns = dnsStr,
            latWgs84 = lat,
            lngWgs84 = lng,
            altitude = alt,
            hasRealLocation = hasLoc,
            sdkInt = Build.VERSION.SDK_INT,
            isHarmonyOrEmui = isHarmonyOrEmuiHost()
        )
    }

    @SuppressLint("MissingPermission")
    fun requestFreshRealLocation(
        context: Context,
        onResult: (latWgs84: Double, lngWgs84: Double, fromRealFix: Boolean, providerName: String) -> Unit
    ) {
        val appCtx = context.applicationContext
        val lm = runCatching { appCtx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager }.getOrNull()
        if (lm == null) {
            onResult(31.230416, 121.473701, false, "fallback")
            return
        }

        var best: Location? = null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        for (p in providers) {
            val l = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            if (l != null && (best == null || l.time > best.time)) {
                best = l
            }
        }
        val cachedBest = best
        val now = System.currentTimeMillis()
        if (cachedBest != null && now - cachedBest.time < 5 * 60_000L) {
            onResult(cachedBest.latitude, cachedBest.longitude, true, cachedBest.provider ?: "cached")
            return
        }

        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val delivered = java.util.concurrent.atomic.AtomicBoolean(false)
        val deliverOnce: (Double, Double, Boolean, String) -> Unit = { lat, lng, real, prov ->
            if (delivered.compareAndSet(false, true)) {
                handler.post { onResult(lat, lng, real, prov) }
            }
        }

        val activeProvider = when {
            runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) -> LocationManager.GPS_PROVIDER
            runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false) -> LocationManager.NETWORK_PROVIDER
            else -> null
        }

        if (activeProvider != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cancelSignal = android.os.CancellationSignal()
            handler.postDelayed({
                cancelSignal.cancel()
                if (cachedBest != null) deliverOnce(cachedBest.latitude, cachedBest.longitude, true, cachedBest.provider ?: "cached")
                else deliverOnce(31.230416, 121.473701, false, "none")
            }, 3500L)
            runCatching {
                lm.getCurrentLocation(activeProvider, cancelSignal, appCtx.mainExecutor) { loc ->
                    if (loc != null) {
                        deliverOnce(loc.latitude, loc.longitude, true, loc.provider ?: activeProvider)
                    } else if (cachedBest != null) {
                        deliverOnce(cachedBest.latitude, cachedBest.longitude, true, cachedBest.provider ?: "cached")
                    } else {
                        deliverOnce(31.230416, 121.473701, false, "none")
                    }
                }
            }.onFailure {
                if (cachedBest != null) deliverOnce(cachedBest.latitude, cachedBest.longitude, true, cachedBest.provider ?: "cached")
                else deliverOnce(31.230416, 121.473701, false, "denied")
            }
        } else if (cachedBest != null) {
            deliverOnce(cachedBest.latitude, cachedBest.longitude, true, cachedBest.provider ?: "cached")
        } else {
            deliverOnce(31.230416, 121.473701, false, "none")
        }
    }

    fun buildMirrorEnv(context: Context, instanceId: String): CloneEnvConfigEntity {
        val real = capture(context)
        return CloneEnvConfigEntity(
            instanceId = instanceId,
            envMode = "MIRROR",
            mockLocationEnabled = false,
            mockLatWgs84 = real.latWgs84,
            mockLngWgs84 = real.lngWgs84,
            mockAltitude = real.altitude,
            mockLocationLabel = if (real.hasRealLocation) "本机当前定位" else "默认参考坐标（未开启定位覆盖）",
            deviceMockEnabled = false,
            fakeBrand = real.brand,
            fakeManufacturer = real.manufacturer,
            fakeModel = real.model,
            fakeDevice = real.device,
            fakeProduct = real.product,
            fakeBoard = real.board,
            fakeHardware = real.hardware,
            fakeFingerprint = real.fingerprint,
            fakeDisplay = real.display,
            fakeBuildId = real.buildId,
            fakeBuildType = real.buildType,
            fakeBuildTags = real.buildTags,
            fakeAndroidRelease = real.androidRelease,
            fakeIncremental = real.incremental,
            fakeSecurityPatch = real.securityPatch,
            fakeAndroidId = real.androidId,
            fakeImei = real.imei,
            fakeImei2 = real.imei2,
            fakeSerial = real.serial,
            fakeMacAddress = real.macAddress,
            fakeSimOperator = real.simOperatorName,
            wifiMockEnabled = false,
            wifiProtectEnabled = false,
            fakeWifiSsid = real.wifiSsid,
            fakeWifiBssid = real.wifiBssid,
            fakeWifiIp = real.wifiIp,
            fakeWifiGateway = real.wifiGateway,
            fakeWifiNetmask = real.wifiNetmask,
            fakeWifiDns = real.wifiDns,
            kernelMode = getPreferredKernelMode(context).id
        )
    }

    fun buildFineTunedEnv(
        context: Context,
        instanceId: String,
        gpsOffsetMeters: Double = 0.0,
        enableLocation: Boolean = false
    ): CloneEnvConfigEntity {
        val real = capture(context)
        val tweakedAid = tweakHexTail(real.androidId, tailLen = 4)
        val tweakedBssid = tweakBssidTail(real.wifiBssid)
        val tweakedMac = tweakBssidTail(real.macAddress)
        val tweakedImei = generateRandomLuhnImei(real.imei.take(8).ifBlank { "86429105" })
        val tweakedImei2 = generateRandomLuhnImei(real.imei2.take(8).ifBlank { "86429106" })
        val tweakedSerial = tweakSerialTail(real.serial)
        val tweakedIp = tweakLanIp(real.wifiIp)
        val (newLat, newLng) = if (gpsOffsetMeters > 0.0) {
            offsetCoordMeters(real.latWgs84, real.lngWgs84, gpsOffsetMeters, Random.nextDouble(0.0, 360.0))
        } else {
            real.latWgs84 to real.lngWgs84
        }
        return CloneEnvConfigEntity(
            instanceId = instanceId,
            envMode = "FINETUNE",
            mockLocationEnabled = enableLocation,
            mockLatWgs84 = newLat,
            mockLngWgs84 = newLng,
            mockAltitude = real.altitude,
            mockLocationLabel = if (gpsOffsetMeters > 0.0) {
                "基于本机微调 (+${gpsOffsetMeters.toInt()}m)"
            } else {
                "基于本机当前环境微调"
            },
            deviceMockEnabled = true,
            fakeBrand = real.brand,
            fakeManufacturer = real.manufacturer,
            fakeModel = real.model,
            fakeDevice = real.device,
            fakeProduct = real.product,
            fakeBoard = real.board,
            fakeHardware = real.hardware,
            fakeFingerprint = real.fingerprint,
            fakeDisplay = real.display,
            fakeBuildId = real.buildId,
            fakeBuildType = real.buildType,
            fakeBuildTags = real.buildTags,
            fakeAndroidRelease = real.androidRelease,
            fakeIncremental = real.incremental,
            fakeSecurityPatch = real.securityPatch,
            fakeAndroidId = tweakedAid,
            fakeImei = tweakedImei,
            fakeImei2 = tweakedImei2,
            fakeSerial = tweakedSerial,
            fakeMacAddress = tweakedMac,
            fakeSimOperator = real.simOperatorName,
            wifiMockEnabled = true,
            wifiProtectEnabled = true,
            fakeWifiSsid = real.wifiSsid,
            fakeWifiBssid = tweakedBssid,
            fakeWifiIp = tweakedIp,
            fakeWifiGateway = real.wifiGateway,
            fakeWifiNetmask = real.wifiNetmask,
            fakeWifiDns = real.wifiDns,
            kernelMode = getPreferredKernelMode(context).id
        )
    }

    fun intToIpv4(ip: Int): String =
        "${ip and 0xFF}.${(ip shr 8) and 0xFF}.${(ip shr 16) and 0xFF}.${(ip shr 24) and 0xFF}"

    /** Computes a valid 15-digit IMEI using the Luhn checksum algorithm from a 14-digit prefix. */
    fun generateLuhnImei(prefix14: String): String {
        val digits = prefix14.filter { it.isDigit() }.padEnd(14, '0').take(14)
        var sum = 0
        for (i in 0 until 14) {
            var d = digits[i] - '0'
            if (i % 2 == 1) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
        }
        val check = (10 - (sum % 10)) % 10
        return digits + check.toString()
    }

    fun generateRandomLuhnImei(tac8: String = "86429105"): String {
        val cleanTac = tac8.filter { it.isDigit() }.padEnd(8, '6').take(8)
        val serial6 = (1..6).joinToString("") { Random.nextInt(10).toString() }
        return generateLuhnImei(cleanTac + serial6)
    }

    fun isValidLuhnImei(imei: String): Boolean {
        if (imei.length != 15 || !imei.all { it.isDigit() }) return false
        return generateLuhnImei(imei.take(14)) == imei
    }

    fun deriveDeterministicSerial(seed: String): String {
        val clean = seed.uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'Z' }
        return ("MS" + clean.padEnd(10, '9')).take(12)
    }

    fun tweakSerialTail(serial: String): String {
        val base = serial.uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'Z' }.ifBlank { "MS8A4B9C10" }
        val chars = "0123456789ABCDEFGHJKLMNPQRSTUVWXYZ"
        val tail = (1..4).map { chars[Random.nextInt(chars.length)] }.joinToString("")
        val prefix = if (base.length > 4) base.dropLast(4) else base
        return prefix + tail
    }

    fun tweakLanIp(ip: String): String {
        val parts = ip.split(".")
        if (parts.size != 4) return "192.168.1.${Random.nextInt(20, 230)}"
        val cur = parts[3].toIntOrNull() ?: 108
        var next = Random.nextInt(20, 240)
        if (next == cur) next = ((cur + 7) % 220) + 20
        return "${parts[0]}.${parts[1]}.${parts[2]}.$next"
    }

    fun tweakHexTail(hex: String, tailLen: Int = 4): String {
        val clean = hex.lowercase(Locale.US).filter { it in '0'..'9' || it in 'a'..'f' }
        val base = if (clean.length >= 16) clean.take(16) else clean.padEnd(16, '0')
        val keep = (base.length - tailLen).coerceAtLeast(0)
        val chars = "0123456789abcdef"
        val suffix = buildString {
            repeat(tailLen) { append(chars[Random.nextInt(chars.length)]) }
        }
        val candidate = base.substring(0, keep) + suffix
        return if (candidate == base) {
            val flipped = chars[(chars.indexOf(candidate.last()) + 1) % 16]
            candidate.dropLast(1) + flipped
        } else {
            candidate
        }
    }

    fun tweakBssidTail(bssid: String): String {
        val parts = bssid.split(":")
        if (parts.size != 6) return "02:00:00:11:%02x:%02x".format(Random.nextInt(256), Random.nextInt(256))
        val b4 = "%02x".format(Random.nextInt(256))
        val b5Val = Random.nextInt(256)
        var b5 = "%02x".format(b5Val)
        val candidate = "${parts[0]}:${parts[1]}:${parts[2]}:${parts[3]}:$b4:$b5".lowercase(Locale.US)
        return if (candidate == bssid.lowercase(Locale.US)) {
            b5 = "%02x".format((b5Val + 1) and 0xFF)
            "${parts[0]}:${parts[1]}:${parts[2]}:${parts[3]}:$b4:$b5".lowercase(Locale.US)
        } else {
            candidate
        }
    }

    fun offsetCoordMeters(
        lat: Double,
        lng: Double,
        meters: Double,
        bearingDegrees: Double
    ): Pair<Double, Double> {
        val rad = Math.toRadians(bearingDegrees)
        val dNorth = meters * cos(rad)
        val dEast = meters * kotlin.math.sin(rad)
        val dLat = dNorth / 111_320.0
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.05)
        val dLng = dEast / (111_320.0 * cosLat)
        return (lat + dLat).coerceIn(-89.9, 89.9) to (lng + dLng).coerceIn(-179.9, 179.9)
    }
}
