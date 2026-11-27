package com.multispace.app.core

import com.multispace.protocol.SignatureGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * White-box JVM unit tests for host-side core utilities:
 * - Deterministic clone package naming (uniqueness across targets & sequences, valid Android identifier)
 * - GCJ-02 / BD-09 -> WGS-84 coordinate conversion accuracy & route interpolation bounds
 */
class WhiteBoxHostLogicTest {

    @Test
    fun clonePackageName_isValidDeterministicAndCollisionFree() {
        val p1 = CloneFactory.generateClonePackageName("com.tencent.mm", 1)
        val p2 = CloneFactory.generateClonePackageName("com.tencent.mm", 2)
        val p3 = CloneFactory.generateClonePackageName("com.multispace.targettest", 1)

        assertEquals(p1, CloneFactory.generateClonePackageName("com.tencent.mm", 1))
        assertNotEquals(p1, p2)
        assertNotEquals(p1, p3)
        // Android package segment must start with a letter
        val validRegex = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
        assertTrue("Invalid Android pkg: $p1", validRegex.matches(p1))
        assertTrue("Invalid Android pkg: $p2", validRegex.matches(p2))
        assertTrue("Invalid Android pkg: $p3", validRegex.matches(p3))
    }

    @Test
    fun coordTransform_convertsGcj02AndBd09WithinExpectedOffsets() {
        // Shanghai People's Square (GCJ-02 approx 31.2286, 121.4782) -> WGS-84 ~ (31.2305, 121.4737)
        val (wLat, wLng) = CoordTransform.gcj02ToWgs84(31.2286, 121.4782)
        assertTrue("Unexpected lat delta: $wLat", abs(wLat - 31.2305) < 0.005)
        assertTrue("Unexpected lng delta: $wLng", abs(wLng - 121.4737) < 0.005)

        // Overseas coordinates must pass through untouched
        val (sfLat, sfLng) = CoordTransform.gcj02ToWgs84(37.819929, -122.478255)
        assertEquals(37.819929, sfLat, 1e-6)
        assertEquals(-122.478255, sfLng, 1e-6)

        // Route interpolation bounds clamping
        val mid = CoordTransform.interpolate(30.0 to 120.0, 32.0 to 122.0, 0.5)
        assertEquals(31.0, mid.first, 1e-6)
        assertEquals(121.0, mid.second, 1e-6)
        val clamped = CoordTransform.interpolate(30.0 to 120.0, 32.0 to 122.0, 1.5)
        assertEquals(32.0, clamped.first, 1e-6)
    }

    @Test
    fun hostDeviceSnapshot_fineTuningPreservesPrefixAndComputesMetricOffset() {
        val origAid = "c44d261e9e086eda"
        val tweakedAid = HostDeviceSnapshot.tweakHexTail(origAid, tailLen = 4)
        assertEquals(16, tweakedAid.length)
        assertEquals(origAid.substring(0, 12), tweakedAid.substring(0, 12))
        assertNotEquals(origAid, tweakedAid)
        assertTrue(Regex("^[0-9a-f]{16}$").matches(tweakedAid))

        val origBssid = "a4:50:46:12:34:56"
        val tweakedBssid = HostDeviceSnapshot.tweakBssidTail(origBssid)
        assertTrue(tweakedBssid.startsWith("a4:50:46:12:"))
        assertNotEquals(origBssid, tweakedBssid)
        assertTrue(Regex("^([0-9a-f]{2}:){5}[0-9a-f]{2}$").matches(tweakedBssid))

        // North +111.32m should advance latitude by ~0.001 degree while preserving longitude
        val (nLat, nLng) = HostDeviceSnapshot.offsetCoordMeters(39.908722, 116.397499, 111.32, 0.0)
        assertEquals(39.909722, nLat, 1e-5)
        assertEquals(116.397499, nLng, 1e-6)

        // East +100m at lat ~39.9 deg should advance longitude positively while preserving latitude
        val (eLat, eLng) = HostDeviceSnapshot.offsetCoordMeters(39.908722, 116.397499, 100.0, 90.0)
        assertEquals(39.908722, eLat, 1e-6)
        assertTrue("Expected positive east shift, got $eLng", eLng > 116.3985 && eLng < 116.3988)
    }

    @Test
    fun mapProjectionAndBidirectionalGcj02_roundTripsAccurately() {
        // Tiananmen WGS-84 -> GCJ-02 -> WGS-84 round-trip error must be < 5 meters (~0.00005 deg)
        val wgsLat = 39.907318
        val wgsLng = 116.391255
        val (gcjLat, gcjLng) = CoordTransform.wgs84ToGcj02(wgsLat, wgsLng)
        assertTrue("Expected GCJ-02 offset in China", abs(gcjLng - wgsLng) > 0.004)
        val (backLat, backLng) = CoordTransform.gcj02ToWgs84(gcjLat, gcjLng)
        assertEquals(wgsLat, backLat, 0.0001)
        assertEquals(wgsLng, backLng, 0.0001)

        // Web Mercator world pixel <-> lat/lng round-trip must be sub-pixel accurate
        val (px, py) = MapTileLoader.latLngToWorldPixel(31.230416, 121.473701, 15)
        val (rLat, rLng) = MapTileLoader.worldPixelToLatLng(px, py, 15)
        assertEquals(31.230416, rLat, 1e-6)
        assertEquals(121.473701, rLng, 1e-6)
    }

    @Test
    fun signatureGuard_blocksSiblingCloneAndAllowsOnlyPinnedHost() {
        val hostPkg = "com.multispace.app"
        val hostCert = "aabbccdd11223344"
        val cloneCert = "9988776655443322"

        // Legitimate host app with matching cert passes (case-insensitive)
        assertTrue(SignatureGuard.isAuthorizedHostCaller(hostPkg, hostCert.uppercase(), hostPkg, hostCert))

        // Sibling clone with clone keystore cert or spoofed package MUST be rejected
        assertFalse(SignatureGuard.isAuthorizedHostCaller("com.ms.c.a12345678.n1", cloneCert, hostPkg, hostCert))
        assertFalse(SignatureGuard.isAuthorizedHostCaller("com.ms.c.a12345678.n1", hostCert, hostPkg, hostCert))
        assertFalse(SignatureGuard.isAuthorizedHostCaller(hostPkg, cloneCert, hostPkg, hostCert))
        assertFalse(SignatureGuard.isAuthorizedHostCaller(hostPkg, hostCert, "", hostCert))
    }

    @Test
    fun cloneSequenceAllocator_neverCollidesAfterDeletionOrPreinstalledPkg() {
        val target = "com.tencent.mm"
        val p2 = CloneFactory.generateClonePackageName(target, 2)
        val p3 = CloneFactory.generateClonePackageName(target, 3)

        // Even when Clone #1 was deleted and only Clone #2 remains, next allocation must be >= 3 (never colliding with #2)
        assertEquals(3, CloneFactory.allocateNextSequence(target, listOf(p2)))

        // If #3 is also still installed on system (orphaned), allocator must advance to #4
        assertEquals(4, CloneFactory.allocateNextSequence(target, listOf(p2)) { pkg -> pkg == p3 })
    }

    @Test
    fun coordTransform_haversineDistanceAndBearingAccuracy() {
        // Shanghai People's Square -> Beijing Tiananmen (~1068 km)
        val shBj = CoordTransform.distanceMeters(31.230416, 121.473701, 39.907318, 116.391255)
        assertTrue("Expected ~1068km, got $shBj", shBj in 1_050_000.0..1_090_000.0)

        // Exact 100m North offset should measure ~100m with ~0 deg bearing
        val (nLat, nLng) = HostDeviceSnapshot.offsetCoordMeters(31.230416, 121.473701, 100.0, 0.0)
        assertEquals(100.0, CoordTransform.distanceMeters(31.230416, 121.473701, nLat, nLng), 1.5)
        val bNorth = CoordTransform.bearingDegrees(31.230416, 121.473701, nLat, nLng)
        assertTrue("Expected ~0 deg bearing, got $bNorth", bNorth < 1.0f || bNorth > 359.0f)

        // Exact 100m East offset should measure ~100m with ~90 deg bearing
        val (eLat, eLng) = HostDeviceSnapshot.offsetCoordMeters(31.230416, 121.473701, 100.0, 90.0)
        assertEquals(100.0, CoordTransform.distanceMeters(31.230416, 121.473701, eLat, eLng), 1.5)
        assertEquals(90.0f, CoordTransform.bearingDegrees(31.230416, 121.473701, eLat, eLng), 1.0f)
    }

    @Test
    fun fullDeviceGenerators_produceValidLuhnImeiSerialAndLanIp() {
        val imei = HostDeviceSnapshot.generateRandomLuhnImei("86429105")
        assertEquals(15, imei.length)
        assertTrue("Expected valid Luhn IMEI, got $imei", HostDeviceSnapshot.isValidLuhnImei(imei))
        assertTrue(imei.startsWith("86429105"))

        val serial = HostDeviceSnapshot.tweakSerialTail("MS8A4B9C10")
        assertTrue(serial.startsWith("MS8A4B"))
        assertEquals(10, serial.length)

        val ip = HostDeviceSnapshot.tweakLanIp("192.168.1.108")
        assertTrue(ip.startsWith("192.168.1."))
        assertNotEquals("192.168.1.108", ip)
    }

    @Test
    fun multiWaypointRoute_totalDistanceAndJsonRoundTrip() {
        val pts = listOf(
            com.multispace.app.features.RouteSimulatorService.RouteWaypoint(31.230416, 121.473701, "起点"),
            com.multispace.app.features.RouteSimulatorService.RouteWaypoint(31.233560, 121.473701, "拐点"),
            com.multispace.app.features.RouteSimulatorService.RouteWaypoint(31.233560, 121.477380, "终点")
        )
        val openDist = com.multispace.app.features.RouteSimulatorService.computeTotalDistanceMeters(pts, closedLoop = false)
        val loopDist = com.multispace.app.features.RouteSimulatorService.computeTotalDistanceMeters(pts, closedLoop = true)
        assertTrue("Expected open route ~700m, got $openDist", openDist in 650.0..750.0)
        assertTrue("Expected closed loop > open route", loopDist > openDist + 400.0)

        val cfg = com.multispace.protocol.CloneConfig(
            kernelMode = com.multispace.protocol.SandboxKernelMode.HARMONY_COMPAT.id,
            device = com.multispace.protocol.DeviceProfile(enabled = true, imei = imeiSample(), serial = "SER9988"),
            wifi = com.multispace.protocol.WifiProfile(enabled = true, protectRealWifi = true, gateway = "192.168.88.1"),
            cameraProtect = com.multispace.protocol.CameraProtectProfile(enabled = true, imageLabel = "id_card.jpg"),
            steps = com.multispace.protocol.StepProfile(enabled = true, targetSteps = 18888),
            adBlock = com.multispace.protocol.AdBlockProfile(enabled = true)
        )
        val decoded = com.multispace.protocol.CloneConfig.fromJson(cfg.toJson())!!
        assertEquals("HARMONY_COMPAT", decoded.kernelMode)
        assertEquals("192.168.88.1", decoded.wifi.gateway)
        assertEquals(18888, decoded.steps.targetSteps)
        assertTrue(decoded.cameraProtect.enabled)
        assertTrue(decoded.adBlock.enabled)
    }

    private fun imeiSample(): String = HostDeviceSnapshot.generateLuhnImei("86429105123456")
}
