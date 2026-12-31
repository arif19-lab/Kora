package com.example.kora.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class ParamSpec(
    val name: String,
    val type: String, // STRING, INTEGER, BOOLEAN, ARRAY
    val description: String,
    val required: Boolean = false,
    val itemType: String? = null,
    val enumValues: List<String> = emptyList(),
)

data class ToolSpec(
    val name: String,
    val description: String,
    val params: List<ParamSpec> = emptyList(),
) {
    /** JSON Schema for MCP `inputSchema` and OpenAI-compatible function parameters (same source as Gemini). */
    fun toJsonSchema(): JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                params.forEach { p ->
                    putJsonObject(p.name) {
                        put("type", p.type.lowercase())
                        put("description", p.description)
                        if (p.enumValues.isNotEmpty()) {
                            put("enum", JsonArray(p.enumValues.map { JsonPrimitive(it) }))
                        }
                        if (p.type == "ARRAY" && p.itemType != null) {
                            putJsonObject("items") { put("type", p.itemType.lowercase()) }
                        }
                    }
                }
            },
        )
        val req = params.filter { it.required }.map { it.name }
        if (req.isNotEmpty()) {
            put("required", buildJsonArray { req.forEach { add(JsonPrimitive(it)) } })
        }
    }

    fun toGeminiDeclaration(): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        if (params.isNotEmpty()) {
            putJsonObject("parameters") {
                put("type", "OBJECT")
                putJsonObject("properties") {
                    params.forEach { p ->
                        putJsonObject(p.name) {
                            put("type", p.type)
                            put("description", p.description)
                            if (p.enumValues.isNotEmpty()) {
                                put("enum", JsonArray(p.enumValues.map { JsonPrimitive(it) }))
                            }
                            if (p.type == "ARRAY" && p.itemType != null) {
                                putJsonObject("items") { put("type", p.itemType) }
                            }
                        }
                    }
                    // Allow Gemini Live's common optional metadata key without schema complaints.
                    putJsonObject("intent") {
                        put("type", "STRING")
                        put("description", "Optional short explanation of why this tool is called.")
                    }
                }
                val req = params.filter { it.required }.map { it.name }
                if (req.isNotEmpty()) {
                    put("required", buildJsonArray { req.forEach { add(JsonPrimitive(it)) } })
                }
            }
        }
    }
}

fun JsonObject.strArg(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString || !it.isString }?.content?.trim().orEmpty()

fun JsonObject.intArg(key: String): Int? = when (val v = this[key]) {
    is JsonPrimitive -> v.content.trim().toIntOrNull()
    else -> null
}

fun JsonObject.boolArg(key: String, default: Boolean = false): Boolean =
    (this[key] as? JsonPrimitive)?.content?.lowercase()?.let {
        when (it) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    } ?: default

fun JsonObject.strListArg(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { el: JsonElement ->
        (el as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
    }.orEmpty()
