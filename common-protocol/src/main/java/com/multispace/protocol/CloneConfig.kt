package com.multispace.protocol

import com.google.gson.Gson
import com.google.gson.GsonBuilder

enum class ApkMode(val code: Int) {
    /** Reference installed system APK directly; saves storage space. */
    REFERENCE(0),
    /** Copy target base + split APKs into clone private sandbox; survives original uninstall. */
    COPY(1);

    companion object {
        fun fromCode(code: Int): ApkMode = entries.firstOrNull { it.code == code } ?: REFERENCE
    }
}

enum class SandboxKernelMode(
    val id: String,
    val title: String,
    val shortBadge: String,
    val summary: String
) {
    STANDARD_V2(
        id = "STANDARD_V2",
        title = "双层 16KB 标准内核 v2",
        shortBadge = "16KB标准核",
        summary = "ByteHook + ELF GOT 双引擎零拷贝快启，均衡兼容 Android 7–16 主流机型"
    ),
    HARMONY_COMPAT(
        id = "HARMONY_COMPAT",
        title = "鸿蒙 / OEM 防闪退兼容内核",
        shortBadge = "鸿蒙兼容核",
        summary = "针对 HarmonyOS / EMUI / MagicOS 优化 LoadedApk、资源加载与系统分区白名单，避免闪退"
    ),
    ANDROID_NEXT_17(
        id = "ANDROID_NEXT_17",
        title = "Android 15/16/17 前瞻适配内核",
        shortBadge = "A17前瞻核",
        summary = "增强 API 35–37 ClientTransaction / LaunchActivityItem Token 反射容错与严格 16KB/DCL 规范"
    );

    companion object {
        fun fromId(id: String?): SandboxKernelMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STANDARD_V2
    }
}

data class LocationProfile(
    val enabled: Boolean = false,
    val latWgs84: Double = 31.230416,
    val lngWgs84: Double = 121.473701,
    val altitude: Double = 15.0,
    val speedMps: Float = 0f,
    val bearing: Float = 0f,
    val label: String = "上海 · 人民广场"
)

data class DeviceProfile(
    val enabled: Boolean = false,
    val brand: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val device: String = "",
    val product: String = "",
    val board: String = "",
    val hardware: String = "",
    val fingerprint: String = "",
    val display: String = "",
    val buildId: String = "",
    val buildType: String = "",
    val buildTags: String = "",
    val androidRelease: String = "",
    val incremental: String = "",
    val securityPatch: String = "",
    val androidId: String = "",
    val imei: String = "",
    val imei2: String = "",
    val serial: String = "",
    val macAddress: String = "",
    val simOperatorName: String = ""
) {
    companion object {
        fun presets(): List<Pair<String, DeviceProfile>> = listOf(
            "小米 15 Pro" to DeviceProfile(
                enabled = true,
                brand = "Xiaomi",
                manufacturer = "Xiaomi",
                model = "24101PNB7C",
                device = "haotian",
                product = "haotian",
                board = "sun",
                hardware = "qcom",
                fingerprint = "Xiaomi/haotian/haotian:15/AQ3A.240627.003/OS2.0.10.0.VOBCNXM:user/release-keys",
                display = "AQ3A.240627.003",
                buildId = "AQ3A.240627.003",
                buildType = "user",
                buildTags = "release-keys",
                androidRelease = "15",
                incremental = "OS2.0.10.0.VOBCNXM",
                securityPatch = "2025-01-01",
                simOperatorName = "中国移动"
            ),
            "华为 Mate 70 Pro" to DeviceProfile(
                enabled = true,
                brand = "HUAWEI",
                manufacturer = "HUAWEI",
                model = "PLR-AL00",
                device = "HWPLR",
                product = "PLR-AL00",
                board = "PLR",
                hardware = "kirin9020",
                fingerprint = "HUAWEI/PLR-AL00/HWPLR:12/HUAWEIPLA-AL00/104.3.0.125C00:user/release-keys",
                display = "PLR-AL00 4.3.0.125(C00E125R4P2)",
                buildId = "HUAWEIPLA-AL00",
                buildType = "user",
                buildTags = "release-keys",
                androidRelease = "12",
                incremental = "104.3.0.125C00",
                securityPatch = "2025-01-01",
                simOperatorName = "中国电信"
            ),
            "vivo X200 Pro" to DeviceProfile(
                enabled = true,
                brand = "vivo",
                manufacturer = "vivo",
                model = "V2405A",
                device = "PD2405",
                product = "PD2405",
                board = "k6991v1_64",
                hardware = "mt6991",
                fingerprint = "vivo/PD2405/PD2405:15/AP3A.240905.015.A2/compiler12041520:user/release-keys",
                display = "PD2405_A_15.0.18.2.W10.V000L1",
                buildId = "AP3A.240905.015.A2",
                buildType = "user",
                buildTags = "release-keys",
                androidRelease = "15",
                incremental = "eng.compil.20241204",
                securityPatch = "2025-01-01",
                simOperatorName = "中国联通"
            ),
            "OPPO Find X8" to DeviceProfile(
                enabled = true,
                brand = "OPPO",
                manufacturer = "OPPO",
                model = "PKB110",
                device = "OP5D2BL1",
                product = "PKB110",
                board = "k6991v1_64",
                hardware = "mt6991",
                fingerprint = "OPPO/PKB110/OP5D2BL1:15/AP3A.240617.008/V.1be7639-1:user/release-keys",
                display = "PKB110_15.0.0.402(CN01)",
                buildId = "AP3A.240617.008",
                buildType = "user",
                buildTags = "release-keys",
                androidRelease = "15",
                incremental = "V.1be7639-1",
                securityPatch = "2025-01-01",
                simOperatorName = "中国移动"
            ),
            "Samsung S25 Ultra" to DeviceProfile(
                enabled = true,
                brand = "samsung",
                manufacturer = "samsung",
                model = "SM-S9380",
                device = "pa3q",
                product = "pa3qzhx",
                board = "sun",
                hardware = "qcom",
                fingerprint = "samsung/pa3qzhx/pa3q:15/AP3A.240905.015.A2/S9380ZCU1AYB2:user/release-keys",
                display = "AP3A.240905.015.A2.S9380ZCU1AYB2",
                buildId = "AP3A.240905.015.A2",
                buildType = "user",
                buildTags = "release-keys",
                androidRelease = "15",
                incremental = "S9380ZCU1AYB2",
                securityPatch = "2025-02-01",
                simOperatorName = "中国联通"
            ),
            "Google Pixel 9 Pro" to DeviceProfile(
                enabled = true,
                brand = "google",
                manufacturer = "Google",
                model = "Pixel 9 Pro",
                device = "caiman",
                product = "caiman",
                board = "caiman",
                hardware = "caiman",
                fingerprint = "google/caiman/caiman:15/AP4A.250205.002/12821495:user/release-keys",
                display = "AP4A.250205.002",
                buildId = "AP4A.250205.002",
                buildType = "user",
                buildTags = "release-keys",
                androidRelease = "15",
                incremental = "12821495",
                securityPatch = "2025-02-05",
                simOperatorName = "T-Mobile"
            )
        )
    }
}

data class WifiProfile(
    val enabled: Boolean = false,
    val protectRealWifi: Boolean = false,
    val ssid: String = "MultiSpace-Lab-5G",
    val bssid: String = "02:00:00:11:22:33",
    val macAddress: String = "02:00:00:11:22:33",
    val ipAddress: String = "192.168.1.108",
    val gateway: String = "192.168.1.1",
    val netmask: String = "255.255.255.0",
    val dns1: String = "223.5.5.5",
    val linkSpeedMbps: Int = 866,
    val frequencyMhz: Int = 5240,
    val rssi: Int = -48
)

data class CameraProtectProfile(
    val enabled: Boolean = false,
    val imageLabel: String = "",
    val imageUpdatedAt: Long = 0L
)

data class StepProfile(
    val enabled: Boolean = false,
    val mode: String = "FIXED", // FIXED | MULTIPLIER | AUTO_WALK
    val targetSteps: Int = 8888,
    val multiplier: Float = 2.0f,
    val autoStepsPerMin: Int = 90
)

data class AdBlockProfile(
    val enabled: Boolean = false,
    val skipSplashAds: Boolean = true
)

data class CloneConfig(
    val schemaVersion: Int = 3,
    val instanceId: String = "",
    val hostPackage: String = "",
    val clonePackage: String = "",
    val targetPackage: String = "",
    val displayName: String = "",
    val apkMode: Int = ApkMode.REFERENCE.code,
    val kernelMode: String = SandboxKernelMode.STANDARD_V2.id,
    val location: LocationProfile = LocationProfile(),
    val device: DeviceProfile = DeviceProfile(),
    val wifi: WifiProfile = WifiProfile(),
    val cameraProtect: CameraProtectProfile = CameraProtectProfile(),
    val steps: StepProfile = StepProfile(),
    val adBlock: AdBlockProfile = AdBlockProfile(),
    val xposedModules: List<String> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toJson(): String = GSON.toJson(this)

    companion object {
        private val GSON: Gson = GsonBuilder().serializeNulls().create()

        fun fromJson(json: String?): CloneConfig? {
            if (json.isNullOrBlank()) return null
            return runCatching {
                val parsed = GSON.fromJson(json, CloneConfig::class.java) ?: return null
                // Safely normalize null nested profiles when reading legacy v1/v2 JSON files
                parsed.copy(
                    kernelMode = parsed.kernelMode ?: SandboxKernelMode.STANDARD_V2.id,
                    location = parsed.location ?: LocationProfile(),
                    device = parsed.device ?: DeviceProfile(),
                    wifi = parsed.wifi ?: WifiProfile(),
                    cameraProtect = parsed.cameraProtect ?: CameraProtectProfile(),
                    steps = parsed.steps ?: StepProfile(),
                    adBlock = parsed.adBlock ?: AdBlockProfile(),
                    xposedModules = parsed.xposedModules ?: emptyList()
                )
            }.getOrNull()
        }
    }
}
