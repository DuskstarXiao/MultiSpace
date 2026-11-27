package com.multispace.repackager

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Clean-room Android Binary XML (AXML) surgical rewriter for standalone shell APK repackaging.
 *
 * Rewrites:
 * 1. `<manifest package="...">` -> new unique clone package name
 * 2. `<application android:label="...">` -> inline TYPE_STRING custom display name
 * 3. `<provider android:authorities="...">` -> replaces oldPackage prefix with newPackage
 * 4. `<permission>` & `<uses-permission>` whose `android:name` starts with oldPackage -> newPackage
 * 5. `<meta-data android:name="ms.*">` -> rewrites `android:value` as inline TYPE_STRING
 *
 * Preserves existing StringPool indices [0..oldCount-1] untouched and appends only new strings,
 * keeping all existing XML chunks and ResourceMap entries valid without re-indexing.
 */
object BinaryAxmlRewriter {

    private const val CHUNK_AXML_FILE = 0x0003
    private const val CHUNK_STRING_POOL = 0x0001
    private const val CHUNK_RESOURCE_MAP = 0x0180
    private const val CHUNK_START_ELEMENT = 0x0102

    private const val FLAG_UTF8 = 1 shl 8
    private const val TYPE_STRING: Byte = 0x03

    data class RewriteSpec(
        val newPackageName: String,
        val newDisplayName: String,
        val metaDataOverrides: Map<String, String> = emptyMap()
    )

    data class ManifestSummary(
        val packageName: String,
        val label: String?,
        val providerAuthorities: List<String>,
        val permissions: List<String>,
        val metaData: Map<String, String>
    )

    fun rewrite(axmlBytes: ByteArray, spec: RewriteSpec): ByteArray {
        val buf = ByteBuffer.wrap(axmlBytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootType = buf.short.toInt() and 0xFFFF
        val rootHeaderSize = buf.short.toInt() and 0xFFFF
        val rootSize = buf.int
        require(rootType == CHUNK_AXML_FILE) { "Invalid AXML header: 0x${rootType.toString(16)}" }
        require(rootSize <= axmlBytes.size) { "Truncated AXML payload" }

        // Locate StringPool chunk (must be the first chunk inside RES_XML_TYPE)
        val spOffset = rootHeaderSize
        val spType = buf.getShort(spOffset).toInt() and 0xFFFF
        val spHeaderSize = buf.getShort(spOffset + 2).toInt() and 0xFFFF
        val spSize = buf.getInt(spOffset + 4)
        require(spType == CHUNK_STRING_POOL) { "Expected StringPool at offset $spOffset" }

        val pool = parseStringPool(axmlBytes, spOffset, spHeaderSize, spSize)
        val bodyBytes = axmlBytes.copyOfRange(spOffset + spSize, rootSize)

        // First pass: discover old package name from <manifest package="...">
        val oldPackage = findManifestPackage(bodyBytes, pool.strings)
            ?: error("Could not find <manifest package=...> in AXML")

        // Second pass: mutate element attributes in bodyBytes in place, appending new strings to pool
        val bodyBuf = ByteBuffer.wrap(bodyBytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 8 <= bodyBytes.size) {
            val cType = bodyBuf.getShort(pos).toInt() and 0xFFFF
            val cHeader = bodyBuf.getShort(pos + 2).toInt() and 0xFFFF
            val cSize = bodyBuf.getInt(pos + 4)
            if (cSize <= 0 || pos + cSize > bodyBytes.size) break

            if (cType == CHUNK_START_ELEMENT) {
                val elemNameIdx = bodyBuf.getInt(pos + cHeader + 4)
                val attrStart = bodyBuf.getShort(pos + cHeader + 8).toInt() and 0xFFFF
                val attrSize = bodyBuf.getShort(pos + cHeader + 10).toInt() and 0xFFFF
                val attrCount = bodyBuf.getShort(pos + cHeader + 12).toInt() and 0xFFFF
                val tag = pool.strings.getOrNull(elemNameIdx) ?: ""
                val attrsBase = pos + cHeader + attrStart

                when (tag) {
                    "manifest" -> {
                        for (i in 0 until attrCount) {
                            val aOff = attrsBase + i * attrSize
                            val aName = pool.strings.getOrNull(bodyBuf.getInt(aOff + 4))
                            if (aName == "package") {
                                setAttrString(bodyBuf, aOff, pool.intern(spec.newPackageName))
                            }
                        }
                    }

                    "application" -> {
                        for (i in 0 until attrCount) {
                            val aOff = attrsBase + i * attrSize
                            val aName = pool.strings.getOrNull(bodyBuf.getInt(aOff + 4))
                            if (aName == "label") {
                                setAttrString(bodyBuf, aOff, pool.intern(spec.newDisplayName))
                            }
                        }
                    }

                    "provider" -> {
                        for (i in 0 until attrCount) {
                            val aOff = attrsBase + i * attrSize
                            val aName = pool.strings.getOrNull(bodyBuf.getInt(aOff + 4))
                            if (aName == "authorities") {
                                val oldVal = readAttrString(bodyBuf, aOff, pool.strings)
                                if (oldVal != null && oldVal.contains(oldPackage)) {
                                    val replaced = oldVal.replace(oldPackage, spec.newPackageName)
                                    setAttrString(bodyBuf, aOff, pool.intern(replaced))
                                }
                            }
                        }
                    }

                    "permission", "uses-permission", "uses-permission-sdk-23" -> {
                        for (i in 0 until attrCount) {
                            val aOff = attrsBase + i * attrSize
                            val aName = pool.strings.getOrNull(bodyBuf.getInt(aOff + 4))
                            if (aName == "name") {
                                val oldVal = readAttrString(bodyBuf, aOff, pool.strings)
                                if (oldVal != null && oldVal.startsWith(oldPackage)) {
                                    val replaced = spec.newPackageName + oldVal.removePrefix(oldPackage)
                                    setAttrString(bodyBuf, aOff, pool.intern(replaced))
                                }
                            }
                        }
                    }

                    "meta-data" -> {
                        var metaKey: String? = null
                        var valueAttrOffset = -1
                        for (i in 0 until attrCount) {
                            val aOff = attrsBase + i * attrSize
                            val aName = pool.strings.getOrNull(bodyBuf.getInt(aOff + 4))
                            when (aName) {
                                "name" -> metaKey = readAttrString(bodyBuf, aOff, pool.strings)
                                "value" -> valueAttrOffset = aOff
                            }
                        }
                        if (metaKey != null && valueAttrOffset >= 0) {
                            val overrideVal = spec.metaDataOverrides[metaKey]
                            if (overrideVal != null) {
                                setAttrString(bodyBuf, valueAttrOffset, pool.intern(overrideVal))
                            }
                        }
                    }
                }
            }
            pos += cSize
        }

        val newStringPoolBytes = serializeStringPool(pool)
        val totalSize = 8 + newStringPoolBytes.size + bodyBytes.size

        val out = ByteArrayOutputStream(totalSize)
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(CHUNK_AXML_FILE.toShort())
        header.putShort(8.toShort())
        header.putInt(totalSize)
        out.write(header.array())
        out.write(newStringPoolBytes)
        out.write(bodyBytes)
        return out.toByteArray()
    }

    /** Inspects an AXML manifest to verify rewritten package, label, authorities, permissions, and meta-data. */
    fun inspect(axmlBytes: ByteArray): ManifestSummary {
        val buf = ByteBuffer.wrap(axmlBytes).order(ByteOrder.LITTLE_ENDIAN)
        val rootHeaderSize = buf.getShort(2).toInt() and 0xFFFF
        val rootSize = buf.getInt(4)
        val spHeader = buf.getShort(rootHeaderSize + 2).toInt() and 0xFFFF
        val spSize = buf.getInt(rootHeaderSize + 4)
        val pool = parseStringPool(axmlBytes, rootHeaderSize, spHeader, spSize)

        var pkg = ""
        var label: String? = null
        val auths = mutableListOf<String>()
        val perms = mutableListOf<String>()
        val metas = linkedMapOf<String, String>()

        var pos = rootHeaderSize + spSize
        while (pos + 8 <= rootSize) {
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cHeader = buf.getShort(pos + 2).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize <= 0 || pos + cSize > rootSize) break
            if (cType == CHUNK_START_ELEMENT) {
                val tag = pool.strings.getOrNull(buf.getInt(pos + cHeader + 4)) ?: ""
                val attrStart = buf.getShort(pos + cHeader + 8).toInt() and 0xFFFF
                val attrSize = buf.getShort(pos + cHeader + 10).toInt() and 0xFFFF
                val attrCount = buf.getShort(pos + cHeader + 12).toInt() and 0xFFFF
                val attrsBase = pos + cHeader + attrStart

                var mKey: String? = null
                var mVal: String? = null
                for (i in 0 until attrCount) {
                    val aOff = attrsBase + i * attrSize
                    val aName = pool.strings.getOrNull(buf.getInt(aOff + 4))
                    val strVal = readAttrString(buf, aOff, pool.strings)
                    when {
                        tag == "manifest" && aName == "package" && strVal != null -> pkg = strVal
                        tag == "application" && aName == "label" -> label = strVal
                        tag == "provider" && aName == "authorities" && strVal != null -> auths.add(strVal)
                        (tag == "permission" || tag == "uses-permission") && aName == "name" && strVal != null -> perms.add(strVal)
                        tag == "meta-data" && aName == "name" -> mKey = strVal
                        tag == "meta-data" && aName == "value" -> mVal = strVal
                    }
                }
                if (tag == "meta-data" && mKey != null && mVal != null) {
                    metas[mKey] = mVal
                }
            }
            pos += cSize
        }
        return ManifestSummary(pkg, label, auths, perms, metas)
    }

    private fun findManifestPackage(bodyBytes: ByteArray, strings: List<String>): String? {
        val buf = ByteBuffer.wrap(bodyBytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 8 <= bodyBytes.size) {
            val cType = buf.getShort(pos).toInt() and 0xFFFF
            val cHeader = buf.getShort(pos + 2).toInt() and 0xFFFF
            val cSize = buf.getInt(pos + 4)
            if (cSize <= 0 || pos + cSize > bodyBytes.size) break
            if (cType == CHUNK_START_ELEMENT) {
                val tag = strings.getOrNull(buf.getInt(pos + cHeader + 4))
                if (tag == "manifest") {
                    val attrStart = buf.getShort(pos + cHeader + 8).toInt() and 0xFFFF
                    val attrSize = buf.getShort(pos + cHeader + 10).toInt() and 0xFFFF
                    val attrCount = buf.getShort(pos + cHeader + 12).toInt() and 0xFFFF
                    val attrsBase = pos + cHeader + attrStart
                    for (i in 0 until attrCount) {
                        val aOff = attrsBase + i * attrSize
                        val aName = strings.getOrNull(buf.getInt(aOff + 4))
                        if (aName == "package") {
                            return readAttrString(buf, aOff, strings)
                        }
                    }
                }
            }
            pos += cSize
        }
        return null
    }

    private fun readAttrString(buf: ByteBuffer, attrOffset: Int, strings: List<String>): String? {
        val rawValue = buf.getInt(attrOffset + 8)
        val dataType = buf.get(attrOffset + 15)
        val data = buf.getInt(attrOffset + 16)
        if (dataType == TYPE_STRING && data in strings.indices) return strings[data]
        if (rawValue in strings.indices) return strings[rawValue]
        return null
    }

    private fun setAttrString(buf: ByteBuffer, attrOffset: Int, stringIndex: Int) {
        buf.putInt(attrOffset + 8, stringIndex)          // rawValue
        buf.putShort(attrOffset + 12, 8.toShort())       // Res_value.size = 8
        buf.put(attrOffset + 14, 0.toByte())             // Res_value.res0 = 0
        buf.put(attrOffset + 15, TYPE_STRING)            // Res_value.dataType = TYPE_STRING
        buf.putInt(attrOffset + 16, stringIndex)         // Res_value.data = stringIndex
    }

    private class ParsedStringPool(
        val strings: MutableList<String>,
        val styleCount: Int,
        val flags: Int,
        val styleOffsets: IntArray,
        val stylesRawBytes: ByteArray
    ) {
        private val indexMap = HashMap<String, Int>(strings.size * 2).apply {
            strings.forEachIndexed { idx, s -> putIfAbsent(s, idx) }
        }

        fun intern(value: String): Int {
            val existing = indexMap[value]
            if (existing != null) return existing
            val idx = strings.size
            strings.add(value)
            indexMap[value] = idx
            return idx
        }
    }

    private fun parseStringPool(
        data: ByteArray,
        chunkOffset: Int,
        headerSize: Int,
        chunkSize: Int
    ): ParsedStringPool {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val stringCount = buf.getInt(chunkOffset + 8)
        val styleCount = buf.getInt(chunkOffset + 12)
        val flags = buf.getInt(chunkOffset + 16)
        val stringsStart = buf.getInt(chunkOffset + 20)
        val stylesStart = buf.getInt(chunkOffset + 24)
        val isUtf8 = (flags and FLAG_UTF8) != 0

        val stringOffsets = IntArray(stringCount) { i ->
            buf.getInt(chunkOffset + headerSize + i * 4)
        }
        val styleOffsets = IntArray(styleCount) { i ->
            buf.getInt(chunkOffset + headerSize + stringCount * 4 + i * 4)
        }

        val stringsBase = chunkOffset + stringsStart
        val strings = ArrayList<String>(stringCount + 16)
        for (i in 0 until stringCount) {
            var p = stringsBase + stringOffsets[i]
            if (isUtf8) {
                // UTF-16 char length (1 or 2 bytes)
                val b1 = data[p++].toInt() and 0xFF
                if ((b1 and 0x80) != 0) p++
                // UTF-8 byte length (1 or 2 bytes)
                val b2 = data[p++].toInt() and 0xFF
                val byteLen = if ((b2 and 0x80) != 0) {
                    ((b2 and 0x7F) shl 8) or (data[p++].toInt() and 0xFF)
                } else {
                    b2
                }
                strings.add(String(data, p, byteLen, Charsets.UTF_8))
            } else {
                var charLen = buf.getShort(p).toInt() and 0xFFFF
                p += 2
                if ((charLen and 0x8000) != 0) {
                    val low = buf.getShort(p).toInt() and 0xFFFF
                    p += 2
                    charLen = ((charLen and 0x7FFF) shl 16) or low
                }
                strings.add(String(data, p, charLen * 2, Charsets.UTF_16LE))
            }
        }

        val stylesRaw = if (styleCount > 0 && stylesStart > 0 && stylesStart < chunkSize) {
            data.copyOfRange(chunkOffset + stylesStart, chunkOffset + chunkSize)
        } else {
            ByteArray(0)
        }
        return ParsedStringPool(strings, styleCount, flags, styleOffsets, stylesRaw)
    }

    private fun serializeStringPool(pool: ParsedStringPool): ByteArray {
        // Clear SORTED_FLAG (bit 0) because we appended new strings at the end
        val outFlags = pool.flags and 1.inv()
        val isUtf8 = (outFlags and FLAG_UTF8) != 0
        val stringCount = pool.strings.size
        val styleCount = pool.styleCount
        val headerSize = 28

        val offsets = IntArray(stringCount)
        val stringData = ByteArrayOutputStream()
        for (i in 0 until stringCount) {
            offsets[i] = stringData.size()
            val s = pool.strings[i]
            if (isUtf8) {
                writeLength8(stringData, s.length)
                val utf8 = s.toByteArray(Charsets.UTF_8)
                writeLength8(stringData, utf8.size)
                stringData.write(utf8)
                stringData.write(0)
            } else {
                writeLength16(stringData, s.length)
                val utf16 = s.toByteArray(Charsets.UTF_16LE)
                stringData.write(utf16)
                stringData.write(0)
                stringData.write(0)
            }
        }
        // Pad string data section to 4-byte boundary
        while (stringData.size() % 4 != 0) {
            stringData.write(0)
        }

        val stringsStart = headerSize + stringCount * 4 + styleCount * 4
        val stylesStart = if (styleCount > 0 && pool.stylesRawBytes.isNotEmpty()) {
            stringsStart + stringData.size()
        } else {
            0
        }

        val rawSize = stringsStart + stringData.size() + pool.stylesRawBytes.size
        val paddedChunkSize = (rawSize + 3) and 3.inv()

        val out = ByteBuffer.allocate(paddedChunkSize).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(CHUNK_STRING_POOL.toShort())
        out.putShort(headerSize.toShort())
        out.putInt(paddedChunkSize)
        out.putInt(stringCount)
        out.putInt(styleCount)
        out.putInt(outFlags)
        out.putInt(stringsStart)
        out.putInt(stylesStart)
        for (o in offsets) out.putInt(o)
        for (so in pool.styleOffsets) out.putInt(so)
        out.put(stringData.toByteArray())
        if (pool.stylesRawBytes.isNotEmpty()) {
            out.put(pool.stylesRawBytes)
        }
        return out.array()
    }

    private fun writeLength8(out: ByteArrayOutputStream, len: Int) {
        if (len > 0x7F) {
            out.write(((len shr 8) and 0x7F) or 0x80)
            out.write(len and 0xFF)
        } else {
            out.write(len and 0x7F)
        }
    }

    private fun writeLength16(out: ByteArrayOutputStream, len: Int) {
        if (len > 0x7FFF) {
            val high = ((len shr 16) and 0x7FFF) or 0x8000
            val low = len and 0xFFFF
            out.write(high and 0xFF)
            out.write((high shr 8) and 0xFF)
            out.write(low and 0xFF)
            out.write((low shr 8) and 0xFF)
        } else {
            out.write(len and 0xFF)
            out.write((len shr 8) and 0xFF)
        }
    }
}
