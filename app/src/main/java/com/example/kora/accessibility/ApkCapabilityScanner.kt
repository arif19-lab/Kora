package com.example.kora.accessibility

import android.content.Context
import android.content.res.Resources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * Zero-root, zero-Shizuku on-device APK structure scanner.
 *
 * Reads world-readable `base.apk` (`ApplicationInfo.sourceDir`) directly, inspects compact binary
 * XML (`res/` PreferenceScreen / menu files), and resolves `@string` / `@array` resource IDs
 * through Android's native [Resources] — giving agents visibility into settings & menu options
 * before opening sub-pages, without hardcoding any app.
 *
 * Cached per `(packageName, lastUpdateTime)`. Non-native frameworks (Flutter/Unity/WebView)
 * naturally yield an empty result and fall back to live `VisualMapFallback + OCR`.
 */
object ApkCapabilityScanner {

    private const val RES_XML_TYPE: Short = 0x0003
    private const val RES_STRING_POOL_TYPE: Short = 0x0001
    private const val RES_XML_START_ELEMENT_TYPE: Short = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE: Short = 0x0103
    private const val TYPE_REFERENCE: Byte = 0x01
    private const val TYPE_STRING: Byte = 0x03

    private val CONTAINER_TAGS = setOf(
        "PreferenceScreen",
        "PreferenceCategory",
        "androidx.preference.PreferenceScreen",
        "androidx.preference.PreferenceCategory",
        "menu",
    )

    private val INTERESTING_TAGS = setOf(
        "PreferenceScreen",
        "PreferenceCategory",
        "Preference",
        "SwitchPreference",
        "SwitchPreferenceCompat",
        "CheckBoxPreference",
        "ListPreference",
        "EditTextPreference",
        "DialogPreference",
        "androidx.preference.PreferenceScreen",
        "androidx.preference.PreferenceCategory",
        "androidx.preference.Preference",
        "androidx.preference.SwitchPreference",
        "androidx.preference.SwitchPreferenceCompat",
        "androidx.preference.CheckBoxPreference",
        "androidx.preference.ListPreference",
        "navigation",
        "fragment",
        "dialog",
        "menu",
        "item",
    )

    private val INTERESTING_ATTRS = setOf("title", "summary", "dialogTitle", "entries", "fragment", "label")

    data class ApkCapabilityMap(
        val packageName: String,
        val lastUpdateTime: Long,
        val prefTree: List<String>,
        val subScreens: List<String>,
        val flutterModules: List<String>,
        val menus: List<String>,
        val preferences: List<String>,
        val xmlFilesScanned: Int,
        val elapsedMs: Long,
    ) {
        fun isEmpty(): Boolean =
            prefTree.isEmpty() && subScreens.isEmpty() && flutterModules.isEmpty() &&
                menus.isEmpty() && preferences.isEmpty()

        fun compactSummary(maxItems: Int = 24): String {
            val parts = mutableListOf<String>()
            if (prefTree.isNotEmpty()) {
                parts.add("pref_tree(${prefTree.size}): " + prefTree.take(10).joinToString(" ; "))
            }
            if (subScreens.isNotEmpty()) {
                parts.add("sub_screens(${subScreens.size}): " + subScreens.take(12).joinToString(", "))
            }
            if (flutterModules.isNotEmpty()) {
                parts.add("flutter_modules(${flutterModules.size}): " + flutterModules.take(24).joinToString(", "))
            }
            if (preferences.isNotEmpty()) {
                parts.add("prefs(${preferences.size}): " + preferences.take(maxItems).joinToString(", "))
            }
            if (menus.isNotEmpty()) {
                val remain = (maxItems - preferences.take(maxItems).size).coerceAtLeast(8)
                parts.add("menus(${menus.size}): " + menus.take(remain).joinToString(", "))
            }
            return parts.joinToString(" | ")
        }
    }

    private val cache = ConcurrentHashMap<String, ApkCapabilityMap>()

    suspend fun scanCached(context: Context, pkg: String, timeoutMs: Long = 1200L): ApkCapabilityMap? {
        if (pkg.isBlank()) return null
        return withContext(Dispatchers.IO) {
            withTimeoutOrNull(timeoutMs) {
                runCatching { scanInternal(context, pkg) }.getOrNull()
            }
        }
    }

    private fun scanInternal(context: Context, pkg: String): ApkCapabilityMap? {
        val pm = context.packageManager
        val pkgInfo = pm.getPackageInfo(pkg, 0)
        val appInfo = pkgInfo.applicationInfo ?: return null
        val updatedAt = pkgInfo.lastUpdateTime
        cache[pkg]?.let { cached ->
            if (cached.lastUpdateTime == updatedAt) return cached
        }
        val sourceDir = appInfo.sourceDir ?: return null
        val appRes = runCatching { pm.getResourcesForApplication(appInfo) }.getOrNull() ?: return null

        val startMs = System.currentTimeMillis()
        val menus = LinkedHashSet<String>()
        val prefs = LinkedHashSet<String>()
        val prefTree = LinkedHashSet<String>()
        val subScreens = LinkedHashSet<String>()
        val flutterAssets = ArrayList<String>()
        var xmlCount = 0

        ZipFile(sourceDir).use { zip ->
            val xmlCandidates = ArrayList<java.util.zip.ZipEntry>()
            val allEntries = zip.entries()
            while (allEntries.hasMoreElements()) {
                val entry = allEntries.nextElement()
                val name = entry.name
                if (name.startsWith("assets/flutter_assets/")) {
                    flutterAssets.add(name)
                    continue
                }
                if (name.startsWith("res/") && name.endsWith(".xml") &&
                    entry.size in 1..(64 * 1024) &&
                    !name.startsWith("res/anim") && !name.startsWith("res/color") &&
                    !name.startsWith("res/drawable") && !name.startsWith("res/mipmap") &&
                    !name.startsWith("res/interpolator") && !name.startsWith("res/transition") &&
                    !name.startsWith("res/font") && !name.startsWith("res/layout")
                ) {
                    xmlCandidates.add(entry)
                }
            }
            xmlCandidates.sortBy {
                when {
                    it.name.startsWith("res/navigation/") -> 0
                    it.name.startsWith("res/xml/") -> 1
                    it.name.startsWith("res/menu/") -> 2
                    else -> 3
                }
            }

            for (entry in xmlCandidates.take(4000)) {
                if (prefs.size >= 120 && menus.size >= 60 && subScreens.size >= 30) break
                xmlCount++
                val bytes = runCatching {
                    zip.getInputStream(entry).use { it.readBytes() }
                }.getOrNull() ?: continue
                val extracted = extractLabelsFromAxml(
                    bytes = bytes,
                    resolver = { resId -> resolveString(appRes, resId) },
                    arrayResolver = { resId -> resolveStringArray(appRes, resId) },
                )
                subScreens.addAll(extracted.subScreens)
                if (extracted.isPref) {
                    prefTree.addAll(extracted.treeLines)
                    prefs.addAll(extracted.labels)
                } else if (extracted.isMenu) {
                    menus.addAll(extracted.labels)
                }
            }
        }

        val flutterModules = extractFlutterModules(flutterAssets)
        val result = ApkCapabilityMap(
            packageName = pkg,
            lastUpdateTime = updatedAt,
            prefTree = prefTree.take(18),
            subScreens = subScreens.take(30),
            flutterModules = flutterModules,
            menus = menus.take(60),
            preferences = prefs.take(100),
            xmlFilesScanned = xmlCount,
            elapsedMs = System.currentTimeMillis() - startMs,
        )
        cache[pkg] = result
        return result
    }

    internal fun extractFlutterModules(assetPaths: List<String>): List<String> {
        if (assetPaths.isEmpty()) return emptyList()
        val noise = setOf(
            "cupertino_icons", "fluttertoast", "flutter_inappwebview", "flutter_inappwebview_web",
            "record_web", "youtube_player_flutter", "in_app_browser", "capp_widget_gallery", "widget_gallery",
        )
        val out = LinkedHashSet<String>()
        for (path in assetPaths) {
            when {
                path.startsWith("assets/flutter_assets/packages/") -> {
                    val mod = path.removePrefix("assets/flutter_assets/packages/").substringBefore('/')
                    if (mod.isNotBlank() && mod !in noise) out.add(mod)
                }
                path.startsWith("assets/flutter_assets/assets/") -> {
                    val rest = path.removePrefix("assets/flutter_assets/assets/")
                    if ('/' in rest) {
                        val section = rest.substringBefore('/')
                        if (section.length in 2..32 && section !in setOf("images", "icons", "fonts", "svg", "json", "png")) {
                            out.add(section)
                        }
                    }
                }
            }
            if (out.size >= 32) break
        }
        return out.toList()
    }

    private fun resolveString(res: Resources, resId: Int): String? {
        if ((resId ushr 24) != 0x7f) return null
        return runCatching {
            val type = res.getResourceTypeName(resId)
            if (type == "string") res.getString(resId).trim().takeIf { it.isNotEmpty() && it.length <= 60 }
            else null
        }.getOrNull()
    }

    private fun resolveStringArray(res: Resources, resId: Int): List<String>? {
        if ((resId ushr 24) != 0x7f) return null
        return runCatching {
            val type = res.getResourceTypeName(resId)
            if (type == "array") {
                res.getStringArray(resId)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it.length <= 40 }
                    .take(6)
                    .takeIf { it.isNotEmpty() }
            } else null
        }.getOrNull()
    }

    internal data class AxmlExtraction(
        val isPref: Boolean,
        val isMenu: Boolean,
        val labels: List<String>,
        val treeLines: List<String> = emptyList(),
        val subScreens: List<String> = emptyList(),
    )

    internal fun extractLabelsFromAxml(
        bytes: ByteArray,
        resolver: (Int) -> String?,
        arrayResolver: (Int) -> List<String>? = { null },
    ): AxmlExtraction {
        if (bytes.size < 16) return AxmlExtraction(false, false, emptyList())
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val fileType = buf.getShort(0)
        if (fileType != RES_XML_TYPE) return AxmlExtraction(false, false, emptyList())

        var pos = buf.getShort(2).toInt() and 0xFFFF
        var stringPool: List<String> = emptyList()
        var isPref = false
        var isMenu = false
        val labels = LinkedHashSet<String>()
        val subScreens = LinkedHashSet<String>()
        val containerStack = ArrayDeque<String>()
        val grouped = LinkedHashMap<String, LinkedHashSet<String>>()

        while (pos + 8 <= bytes.size) {
            val chunkType = buf.getShort(pos)
            val headerSize = buf.getShort(pos + 2).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > bytes.size) break

            if (chunkType == RES_STRING_POOL_TYPE && stringPool.isEmpty()) {
                stringPool = parseStringPool(bytes, pos, chunkSize)
                val hasPref = stringPool.any { it.contains("Preference", ignoreCase = false) }
                val hasMenu = stringPool.any { it == "menu" } && stringPool.any { it == "item" }
                val hasNav = stringPool.any { it == "navigation" } && stringPool.any { it == "fragment" || it == "dialog" }
                if (!hasPref && !hasMenu && !hasNav) return AxmlExtraction(false, false, emptyList())
            } else if (chunkType == RES_XML_START_ELEMENT_TYPE && stringPool.isNotEmpty() && pos + headerSize + 20 <= bytes.size) {
                val extStart = pos + headerSize
                val nameIdx = buf.getInt(extStart + 4)
                val tagName = stringPool.getOrNull(nameIdx).orEmpty()
                if (tagName !in INTERESTING_TAGS) {
                    pos += chunkSize
                    continue
                }
                if (tagName.contains("Preference")) isPref = true
                if (tagName == "menu") isMenu = true

                var itemTitle: String? = null
                var itemChoices: List<String>? = null
                var itemFragment: String? = null
                val attrStart = buf.getShort(extStart + 8).toInt() and 0xFFFF
                val attrSize = buf.getShort(extStart + 10).toInt() and 0xFFFF
                val attrCount = buf.getShort(extStart + 12).toInt() and 0xFFFF
                if (attrSize >= 20) {
                    var aPos = extStart + attrStart
                    for (i in 0 until attrCount) {
                        if (aPos + 20 > pos + chunkSize) break
                        val aNameIdx = buf.getInt(aPos + 4)
                        val aRawValIdx = buf.getInt(aPos + 8)
                        val aType = buf.get(aPos + 15)
                        val aData = buf.getInt(aPos + 16)
                        val aName = stringPool.getOrNull(aNameIdx).orEmpty()
                        if (aName == "entries" && aType == TYPE_REFERENCE && aData != 0) {
                            itemChoices = arrayResolver(aData)
                        } else if (aName == "fragment" && aType == TYPE_STRING && aRawValIdx >= 0) {
                            itemFragment = stringPool.getOrNull(aRawValIdx)?.substringAfterLast('.')?.takeIf { it.length in 3..50 }
                        } else if (aName in INTERESTING_ATTRS && aName != "fragment") {
                            val label = when {
                                aType == TYPE_REFERENCE && aData != 0 -> resolver(aData)
                                aType == TYPE_STRING && aRawValIdx >= 0 -> stringPool.getOrNull(aRawValIdx)
                                else -> null
                            }?.trim()?.takeIf { it.length in 2..60 && !it.startsWith("@") && !it.startsWith("%") }
                            if (label != null) {
                                labels.add(label)
                                if ((aName == "title" || aName == "label") && itemTitle == null) itemTitle = label
                            }
                        }
                        aPos += attrSize
                    }
                }
                if (itemFragment != null) {
                    val edge = if (itemTitle != null) "$itemTitle->$itemFragment" else itemFragment
                    subScreens.add(edge)
                } else if ((tagName == "fragment" || tagName == "dialog") && itemTitle != null) {
                    subScreens.add(itemTitle)
                }
                if (tagName in CONTAINER_TAGS) {
                    containerStack.addLast(itemTitle.orEmpty())
                } else if (isPref && itemTitle != null) {
                    val parent = containerStack.lastOrNull { it.isNotBlank() }.orEmpty()
                    val nodeText = when {
                        itemChoices != null -> "$itemTitle [${itemChoices.joinToString("/")}]"
                        itemFragment != null -> "$itemTitle->$itemFragment"
                        else -> itemTitle
                    }
                    if (parent.isNotBlank()) {
                        grouped.getOrPut(parent) { LinkedHashSet() }.add(nodeText)
                    } else if (itemChoices != null || itemFragment != null) {
                        grouped.getOrPut("root") { LinkedHashSet() }.add(nodeText)
                    }
                }
            } else if (chunkType == RES_XML_END_ELEMENT_TYPE && stringPool.isNotEmpty() && pos + headerSize + 8 <= bytes.size) {
                val nameIdx = buf.getInt(pos + headerSize + 4)
                val tagName = stringPool.getOrNull(nameIdx).orEmpty()
                if (tagName in CONTAINER_TAGS && containerStack.isNotEmpty()) {
                    containerStack.removeLast()
                }
            }
            pos += chunkSize
        }
        val treeLines = grouped.entries.map { (parent, children) ->
            "$parent > ${children.take(6).joinToString(", ")}"
        }
        return AxmlExtraction(isPref, isMenu, labels.toList(), treeLines, subScreens.toList())
    }

    private fun parseStringPool(bytes: ByteArray, start: Int, chunkSize: Int): List<String> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (start + 28 > bytes.size) return emptyList()
        val stringCount = buf.getInt(start + 8)
        val flags = buf.getInt(start + 16)
        val stringsStart = buf.getInt(start + 20)
        val isUtf8 = (flags and (1 shl 8)) != 0
        if (stringCount <= 0 || stringCount > 5000) return emptyList()

        val offsetsBase = start + 28
        val dataBase = start + stringsStart
        if (offsetsBase + stringCount * 4 > start + chunkSize) return emptyList()

        val out = ArrayList<String>(stringCount)
        for (i in 0 until stringCount) {
            val sOff = dataBase + buf.getInt(offsetsBase + i * 4)
            if (sOff < start || sOff + 2 >= start + chunkSize) {
                out.add("")
                continue
            }
            val str = if (isUtf8) {
                var p = sOff
                // Skip UTF-16 char length (1 or 2 bytes).
                val u16 = bytes[p].toInt() and 0xFF
                p += if ((u16 and 0x80) != 0) 2 else 1
                if (p >= start + chunkSize) {
                    ""
                } else {
                    val b0 = bytes[p].toInt() and 0xFF
                    val byteLen = if ((b0 and 0x80) != 0) {
                        val b1 = bytes.getOrElse(p + 1) { 0 }.toInt() and 0xFF
                        p += 2
                        ((b0 and 0x7F) shl 8) or b1
                    } else {
                        p += 1
                        b0
                    }
                    if (byteLen >= 0 && p + byteLen <= start + chunkSize) {
                        String(bytes, p, byteLen, Charsets.UTF_8)
                    } else ""
                }
            } else {
                val u16Len = buf.getShort(sOff).toInt() and 0xFFFF
                val charLen = if ((u16Len and 0x8000) != 0) {
                    ((u16Len and 0x7FFF) shl 16) or (buf.getShort(sOff + 2).toInt() and 0xFFFF)
                } else u16Len
                val strStart = sOff + if ((u16Len and 0x8000) != 0) 4 else 2
                val byteLen = charLen * 2
                if (byteLen >= 0 && strStart + byteLen <= start + chunkSize) {
                    String(bytes, strStart, byteLen, Charsets.UTF_16LE)
                } else ""
            }
            out.add(str)
        }
        return out
    }
}
