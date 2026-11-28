package com.multispace.engine

import com.multispace.engine.hook.LibcoreOsHook
import com.multispace.engine.hook.TargetAppLoader
import com.multispace.engine.proxy.ServiceManagerHook
import com.multispace.engine.proxy.WifiAndDeviceProxy
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerEngineUnitTest {

    @Test
    fun resolveVirtualProcessName_mapsMainAndSecondarySlotsCorrectly() {
        val target = "com.example.shop"
        assertEquals(target, TargetAppLoader.resolveVirtualProcessName("com.ms.c.abc123.n1:p0", target))
        assertEquals("$target:p1", TargetAppLoader.resolveVirtualProcessName("com.ms.c.abc123.n1:p1", target))
        assertEquals("$target:p9", TargetAppLoader.resolveVirtualProcessName("com.ms.c.abc123.n1:p9", target))
        assertEquals(target, TargetAppLoader.resolveVirtualProcessName("com.ms.c.abc123.n1", target))
        assertEquals(target, TargetAppLoader.resolveVirtualProcessName("", target))
        assertEquals(target, TargetAppLoader.resolveVirtualProcessName(null, target))
    }

    @Test
    fun libcoreJavaPathMapping_redirectsDataObbMediaWithPrefixBoundarySafety() {
        LibcoreOsHook.setRules(
            listOf(
                "/data/data/com.demo.app" to "/data/user/0/com.ms.c.1/virtual/com.demo.app/data",
                "/storage/emulated/0/Android/obb/com.demo.app" to "/data/user/0/com.ms.c.1/external_obb/com.demo.app",
                "/storage/emulated/0/Android/media/com.demo.app" to "/data/user/0/com.ms.c.1/external_media/com.demo.app"
            )
        )
        assertEquals(
            "/data/user/0/com.ms.c.1/virtual/com.demo.app/data/files/a.txt",
            LibcoreOsHook.mapJavaPath("/data/data/com.demo.app/files/a.txt")
        )
        assertEquals(
            "/data/user/0/com.ms.c.1/external_obb/com.demo.app/main.1.obb",
            LibcoreOsHook.mapJavaPath("/storage/emulated/0/Android/obb/com.demo.app/main.1.obb")
        )
        assertEquals(
            "/data/user/0/com.ms.c.1/external_media/com.demo.app/voice.ogg",
            LibcoreOsHook.mapJavaPath("/storage/emulated/0/Android/media/com.demo.app/voice.ogg")
        )
        // Must NOT corrupt sibling package sharing the same string prefix
        assertEquals(
            "/data/data/com.demo.app.pro/files/a.txt",
            LibcoreOsHook.mapJavaPath("/data/data/com.demo.app.pro/files/a.txt")
        )
        assertEquals("relative/path", LibcoreOsHook.mapJavaPath("relative/path"))
    }

    @Test
    fun ipv4ToLittleEndianInt_encodesStandardAddressesAndRejectsInvalid() {
        // 192.168.1.1 -> 0x0101A8C0
        assertEquals(0x0101A8C0, WifiAndDeviceProxy.ipv4ToLittleEndianInt("192.168.1.1"))
        assertEquals(0x08080808, WifiAndDeviceProxy.ipv4ToLittleEndianInt("8.8.8.8"))
        assertEquals(0, WifiAndDeviceProxy.ipv4ToLittleEndianInt(""))
        assertEquals(0, WifiAndDeviceProxy.ipv4ToLittleEndianInt("invalid.ip"))
    }

    @Test
    fun serviceManagerDefaultValues_matchAllJavaReturnTypes() {
        assertNull(ServiceManagerHook.defaultValue(Void.TYPE))
        assertNull(ServiceManagerHook.defaultValue(String::class.java))
        assertEquals(false, ServiceManagerHook.defaultValue(Boolean::class.javaPrimitiveType))
        assertEquals(0, ServiceManagerHook.defaultValue(Int::class.javaPrimitiveType))
        assertEquals(0L, ServiceManagerHook.defaultValue(Long::class.javaPrimitiveType))
        assertEquals(0f, ServiceManagerHook.defaultValue(Float::class.javaPrimitiveType))
        assertEquals(0.0, ServiceManagerHook.defaultValue(Double::class.javaPrimitiveType))
    }

    @Test
    fun sanitizerSafeEmptyReturnValue_coversArraysCollectionsAndPrimitives() {
        val cls = Class.forName("com.multispace.engine.proxy.SystemServicesSanitizerProxy")
        val method = cls.getDeclaredMethod("safeEmptyReturnValue", Class::class.java)
        method.isAccessible = true

        assertArrayEquals(IntArray(0), method.invoke(null, IntArray::class.java) as IntArray)
        assertArrayEquals(LongArray(0), method.invoke(null, LongArray::class.java) as LongArray)
        assertArrayEquals(emptyArray<String>(), method.invoke(null, Array<String>::class.java) as Array<*>)
        assertArrayEquals(ByteArray(0), method.invoke(null, ByteArray::class.java) as ByteArray)
        assertTrue((method.invoke(null, List::class.java) as List<*>).isEmpty())
        assertTrue((method.invoke(null, Map::class.java) as Map<*, *>).isEmpty())
        assertFalse(method.invoke(null, Boolean::class.javaPrimitiveType) as Boolean)
        assertNull(method.invoke(null, Void.TYPE))
    }
}
