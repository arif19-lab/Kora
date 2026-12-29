package com.example.kora.ui

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Brand logo loader ported from Mika's `McpLogos.kt`.
 * Parses `assets/mcp/mcp-logos.json` lazily into native Compose `ImageVector` icons
 * with official brand colors and light contrast tiles (no image libraries required).
 */
class McpLogos private constructor(private val logos: Map<String, LogoData>) {
    data class LogoData(
        val color: String,
        val tile: String? = null,
        val paths: List<String> = emptyList(),
        val evenOdd: Boolean = false,
    )

    private val cache = mutableMapOf<String, ImageVector?>()

    fun tile(id: String): Color? {
        val data = logos[id.lowercase()] ?: return null
        return data.tile?.let(::parseColor) ?: DefaultTile
    }

    fun logo(id: String): ImageVector? {
        val data = logos[id.lowercase()] ?: return null
        return cache.getOrPut(id.lowercase()) { runCatching { buildVector(data) }.getOrNull() }
    }

    private fun buildVector(data: LogoData): ImageVector =
        ImageVector.Builder(
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            val fill = SolidColor(parseColor(data.color))
            val rule = if (data.evenOdd) PathFillType.EvenOdd else PathFillType.NonZero
            data.paths.forEach { d ->
                addPath(pathData = PathParser().parsePathString(d).toNodes(), fill = fill, pathFillType = rule)
            }
        }.build()

    companion object {
        const val ASSET_PATH = "mcp/mcp-logos.json"
        private val json = Json { ignoreUnknownKeys = true }
        private val hex = Regex("^#?[0-9A-Fa-f]{6}$")
        val DefaultTile = Color(0xFFF4F4F5)

        fun load(context: Context): McpLogos = runCatching {
            val raw = context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
            val root = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching McpLogos(emptyMap())
            val mapObj = root["logos"] as? JsonObject ?: return@runCatching McpLogos(emptyMap())
            val parsed = buildMap<String, LogoData> {
                mapObj.forEach { (id, el) ->
                    val obj = el as? JsonObject ?: return@forEach
                    val color = (obj["color"] as? JsonPrimitive)?.content.orEmpty()
                    if (!hex.matches(color)) return@forEach
                    val tile = (obj["tile"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?.takeIf { hex.matches(it) }
                    val evenOdd = (obj["evenOdd"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true
                    val paths = buildList {
                        (obj["paths"] as? JsonArray)?.forEach { p ->
                            val s = (p as? JsonPrimitive)?.takeIf { it.isString }?.content
                            if (!s.isNullOrBlank()) add(s)
                        }
                        val single = (obj["d"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        if (!single.isNullOrBlank()) add(single)
                    }
                    if (paths.isNotEmpty()) put(id.lowercase(), LogoData(color, tile, paths, evenOdd))
                }
            }
            McpLogos(parsed)
        }.getOrDefault(McpLogos(emptyMap()))

        private fun parseColor(c: String): Color = Color(0xFF000000L or c.removePrefix("#").toLong(16))
    }
}
