package com.example.kora.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ApkCapabilityScannerTest {

    @Test
    fun extractLabelsFromAxml_readsPreferenceScreenTitlesAndResolvesIds() {
        val strings = listOf("PreferenceScreen", "ListPreference", "title", "summary")
        val axml = buildTestAxml(
            strings = strings,
            tagIdx = 1, // ListPreference
            attrs = listOf(
                Triple(2, 0x01.toByte(), 0x7f140001), // title -> @string/theme
                Triple(3, 0x01.toByte(), 0x7f140002), // summary -> @string/theme_summary
            ),
        )
        val res = ApkCapabilityScanner.extractLabelsFromAxml(axml, resolver = { id ->
            when (id) {
                0x7f140001 -> "Theme"
                0x7f140002 -> "Choose light or dark"
                else -> null
            }
        })
        assertTrue(res.isPref)
        assertEquals(listOf("Theme", "Choose light or dark"), res.labels)
    }

    @Test
    fun extractLabelsFromAxml_buildsPrefTreeWithEntriesArray() {
        val strings = listOf("PreferenceCategory", "ListPreference", "title", "entries")
        val poolBytes = buildUtf16StringPool(strings)
        val catStart = buildStartElem(tagIdx = 0, attrs = listOf(Triple(2, 0x01.toByte(), 0x7f140010)))
        val listStart = buildStartElem(
            tagIdx = 1,
            attrs = listOf(
                Triple(2, 0x01.toByte(), 0x7f140011),
                Triple(3, 0x01.toByte(), 0x7f030001),
            ),
        )
        val listEnd = buildEndElem(tagIdx = 1)
        val catEnd = buildEndElem(tagIdx = 0)
        val total = 8 + poolBytes.size + catStart.size + listStart.size + listEnd.size + catEnd.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0003); buf.putShort(8); buf.putInt(total)
        buf.put(poolBytes); buf.put(catStart); buf.put(listStart); buf.put(listEnd); buf.put(catEnd)

        val res = ApkCapabilityScanner.extractLabelsFromAxml(
            bytes = buf.array(),
            resolver = { id ->
                when (id) {
                    0x7f140010 -> "Display options"
                    0x7f140011 -> "Theme"
                    else -> null
                }
            },
            arrayResolver = { id ->
                if (id == 0x7f030001) listOf("System default", "Light", "Dark") else null
            },
        )
        assertTrue(res.isPref)
        assertEquals(listOf("Display options > Theme [System default/Light/Dark]"), res.treeLines)
    }

    @Test
    fun extractFlutterModules_extractsFeaturePackagesAndFiltersNoise() {
        val assets = listOf(
            "assets/flutter_assets/packages/savings/assets/target_right.png",
            "assets/flutter_assets/packages/electronic_toll/assets/bridge.svg",
            "assets/flutter_assets/packages/cupertino_icons/assets/CupertinoIcons.ttf",
            "assets/flutter_assets/assets/my_challenges/tnc.png",
            "assets/flutter_assets/assets/images/logo.png",
        )
        assertEquals(
            listOf("savings", "electronic_toll", "my_challenges"),
            ApkCapabilityScanner.extractFlutterModules(assets),
        )
    }

    private fun buildStartElem(tagIdx: Int, attrs: List<Triple<Int, Byte, Int>>): ByteArray {
        val elemSize = 16 + 20 + attrs.size * 20
        val buf = ByteBuffer.allocate(elemSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0102); buf.putShort(16); buf.putInt(elemSize)
        buf.putInt(1); buf.putInt(-1); buf.putInt(-1); buf.putInt(tagIdx)
        buf.putShort(20); buf.putShort(20); buf.putShort(attrs.size.toShort())
        buf.putShort(0); buf.putShort(0); buf.putShort(0)
        for ((nameIdx, type, data) in attrs) {
            buf.putInt(-1); buf.putInt(nameIdx); buf.putInt(-1)
            buf.putShort(8); buf.put(0); buf.put(type); buf.putInt(data)
        }
        return buf.array()
    }

    private fun buildEndElem(tagIdx: Int): ByteArray {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0103); buf.putShort(16); buf.putInt(24)
        buf.putInt(1); buf.putInt(-1); buf.putInt(-1); buf.putInt(tagIdx)
        return buf.array()
    }

    @Test
    fun extractLabelsFromAxml_ignoresNonMenuNonPrefXml() {
        val axml = buildTestAxml(
            strings = listOf("LinearLayout", "TextView", "text"),
            tagIdx = 1,
            attrs = emptyList(),
        )
        val res = ApkCapabilityScanner.extractLabelsFromAxml(axml, resolver = { null })
        assertTrue(!res.isPref && !res.isMenu && res.labels.isEmpty())
    }

    private fun buildTestAxml(
        strings: List<String>,
        tagIdx: Int,
        attrs: List<Triple<Int, Byte, Int>>,
    ): ByteArray {
        val poolBytes = buildUtf16StringPool(strings)
        val elemSize = 16 + 20 + attrs.size * 20
        val totalSize = 8 + poolBytes.size + elemSize
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0003) // RES_XML_TYPE
        buf.putShort(8)
        buf.putInt(totalSize)
        buf.put(poolBytes)
        // RES_XML_START_ELEMENT_TYPE
        buf.putShort(0x0102)
        buf.putShort(16)
        buf.putInt(elemSize)
        buf.putInt(1) // lineNumber
        buf.putInt(-1) // comment
        buf.putInt(-1) // ns
        buf.putInt(tagIdx) // name
        buf.putShort(20) // attrStart
        buf.putShort(20) // attrSize
        buf.putShort(attrs.size.toShort()) // attrCount
        buf.putShort(0) // idIndex
        buf.putShort(0) // classIndex
        buf.putShort(0) // styleIndex
        for ((nameIdx, type, data) in attrs) {
            buf.putInt(-1) // ns
            buf.putInt(nameIdx) // name
            buf.putInt(-1) // rawValue
            buf.putShort(8) // size
            buf.put(0) // res0
            buf.put(type) // dataType
            buf.putInt(data) // data
        }
        return buf.array()
    }

    private fun buildUtf16StringPool(strings: List<String>): ByteArray {
        val data = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for ((i, s) in strings.withIndex()) {
            offsets[i] = data.size()
            val lenBuf = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN)
            lenBuf.putShort(s.length.toShort())
            data.write(lenBuf.array())
            data.write(s.toByteArray(Charsets.UTF_16LE))
            data.write(byteArrayOf(0, 0))
        }
        val strData = data.toByteArray()
        val stringsStart = 28 + strings.size * 4
        val chunkSize = stringsStart + strData.size
        val buf = ByteBuffer.allocate(chunkSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(0x0001)
        buf.putShort(28)
        buf.putInt(chunkSize)
        buf.putInt(strings.size)
        buf.putInt(0) // styleCount
        buf.putInt(0) // flags (UTF-16)
        buf.putInt(stringsStart)
        buf.putInt(0) // stylesStart
        offsets.forEach { buf.putInt(it) }
        buf.put(strData)
        return buf.array()
    }
}
