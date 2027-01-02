package com.example.kora.core

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Optional OpenAI-compatible provider used exclusively for the Executor model
 * (TaskExecutor.planNextStep & ScreenTools.resolveElementIndex).
 * Gemini Live and Decision2 (noul) always remain fixed on Gemini.
 */
object ExecutorProviderSettings {
    data class ProviderPreset(
        val name: String,
        val baseUrl: String,
        val defaultModel: String,
        val selfHosted: Boolean = false,
    )

    data class ModelInfo(
        val id: String,
        val isFree: Boolean = false,
        val vision: Boolean = false,
        val reasoning: Boolean = false,
        val toolCall: Boolean = false,
        val contextLength: Int? = null,
    ) {
        val contextLabel: String?
            get() = contextLength?.let { ctx ->
                when {
                    ctx >= 1_000_000 -> "${ctx / 1_000_000}M"
                    ctx >= 1_000 -> "${ctx / 1_000}K"
                    else -> "$ctx"
                }
            }
    }

    data class Config(
        val enabled: Boolean = false,
        val name: String = "Gemini",
        val baseUrl: String = "",
        val apiKey: String = "",
        val model: String = "",
        val allowExecutor: Boolean = true,
        val allowDecision2: Boolean = true,
    ) {
        val active: Boolean
            get() = enabled && baseUrl.isNotBlank() && model.isNotBlank() && (apiKey.isNotBlank() || isSelfHostedUrl(baseUrl))

        val summary: String
            get() = when {
                !allowExecutor -> "Disabled"
                active -> name
                else -> "Gemini (default)"
            }
    }

    data class LastRunReport(
        val ok: Boolean,
        val providerUsed: String,
        val goal: String,
        val steps: Int,
        val reason: String,
        val status: String = if (ok) "VERIFIED" else "UNVERIFIED",
        val atMs: Long = System.currentTimeMillis(),
        val durationMs: Long = 0L,
        val trace: List<String> = emptyList(),
        val providersUsed: List<String> = emptyList(),
    )

    val presets = listOf(
        // Global (10)
        ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
        ProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        ProviderPreset("Anthropic", "https://api.anthropic.com/v1", "claude-3-5-haiku-latest"),
        ProviderPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
        ProviderPreset("xAI", "https://api.x.ai/v1", "grok-2-latest"),
        ProviderPreset("Mistral", "https://api.mistral.ai/v1", "mistral-small-latest"),
        ProviderPreset("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
        ProviderPreset("Cloudflare Workers AI", "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1", "@cf/meta/llama-3.3-70b-instruct-fp8-fast"),
        ProviderPreset("OpenDesign Go", "https://amr-link.open-design.ai/v1", ""),
        ProviderPreset("OpenCode Go", "https://opencode.ai/zen/go/v1", ""),
        // DeepSeek
        ProviderPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
        // Local / self-hosted (2 — API key optional)
        ProviderPreset("Ollama", "http://127.0.0.1:11434/v1", "qwen2.5:7b", selfHosted = true),
        ProviderPreset("LM Studio", "http://127.0.0.1:1234/v1", "", selfHosted = true),
        // Custom
        ProviderPreset("Custom", "", ""),
    )

    fun isSelfHostedUrl(url: String): Boolean {
        val u = url.trim().lowercase()
        return u.startsWith("http://127.0.0.1") ||
            u.startsWith("http://localhost") ||
            u.startsWith("http://10.") ||
            u.startsWith("http://192.168.") ||
            u.startsWith("http://172.")
    }

    private const val PREFS = "kora_executor_provider"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_NAME = "name"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_API_KEY_ENC = "api_key_enc"
    private const val KEY_MODEL = "model"
    private const val KEY_ALLOW_EXECUTOR = "allow_executor"
    private const val KEY_ALLOW_DECISION2 = "allow_decision2"
    private const val KEY_RUN_HISTORY = "run_history"
    private const val KEY_PROVIDER_KEYS_ENC = "provider_keys_enc"
    private const val KEY_PROVIDER_MODELS = "provider_models"
    private const val KEY_REASONING_EFFORT = "reasoning_effort"
    private const val KEY_GEMINI_EXECUTOR_MODEL = "gemini_executor_model"
    const val MAX_RUN_HISTORY = 6
    val geminiExecutorQuickModels = listOf(
        "gemini-2.5-flash",
        "gemini-flash-lite-latest",
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val cipher = KeystoreKeyCipher("kora-executor-provider")
    private val _config = MutableStateFlow(Config())
    val config: StateFlow<Config> = _config.asStateFlow()
    private val _providerKeys = MutableStateFlow<Map<String, String>>(emptyMap())
    val providerKeys: StateFlow<Map<String, String>> = _providerKeys.asStateFlow()
    private val _providerModels = MutableStateFlow<Map<String, String>>(emptyMap())
    val providerModels: StateFlow<Map<String, String>> = _providerModels.asStateFlow()
    private val opencodeSessionId = java.util.UUID.randomUUID().toString()
    private val _lastRun = MutableStateFlow<LastRunReport?>(null)
    val lastRun: StateFlow<LastRunReport?> = _lastRun.asStateFlow()
    private val _runHistory = MutableStateFlow<List<LastRunReport>>(emptyList())
    val runHistory: StateFlow<List<LastRunReport>> = _runHistory.asStateFlow()
    private val _reasoningEffort = MutableStateFlow("off")
    val reasoningEffort: StateFlow<String> = _reasoningEffort.asStateFlow()
    private val _geminiExecutorModel = MutableStateFlow("gemini-2.5-flash")
    val geminiExecutorModel: StateFlow<String> = _geminiExecutorModel.asStateFlow()

    private const val RATE_LIMIT_COOLDOWN_MS = 6_000L
    private const val OUT_OF_CREDITS_COOLDOWN_MS = 60_000L

    @Volatile
    private var appCtx: Context? = null

    @Volatile
    private var rateLimitedUntilMs: Long = 0L

    @Volatile
    var lastFailureReason: String = ""
        private set

    fun isRateLimited(): Boolean = System.currentTimeMillis() < rateLimitedUntilMs

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (appCtx == null) appCtx = context.applicationContext
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val enc = prefs.getString(KEY_API_KEY_ENC, "").orEmpty()
            val key = if (enc.isNotEmpty()) {
                runCatching {
                    val bytes = Base64.decode(enc, Base64.NO_WRAP)
                    String(cipher.decrypt(bytes), Charsets.UTF_8)
                }.getOrDefault("")
            } else ""
            val savedName = prefs.getString(KEY_NAME, "Gemini").orEmpty().ifBlank { "Gemini" }
            val keysEnc = prefs.getString(KEY_PROVIDER_KEYS_ENC, "").orEmpty()
            val keysMap = if (keysEnc.isNotEmpty()) {
                runCatching {
                    val rawJson = String(cipher.decrypt(Base64.decode(keysEnc, Base64.NO_WRAP)), Charsets.UTF_8)
                    val obj = json.parseToJsonElement(rawJson) as? JsonObject
                    obj?.entries?.mapNotNull { (k, v) ->
                        val valStr = (v as? JsonPrimitive)?.content.orEmpty()
                        if (valStr.isNotBlank()) k to valStr else null
                    }?.toMap().orEmpty()
                }.getOrDefault(emptyMap())
            } else emptyMap()
            val migratedKeys = if (keysMap.isEmpty() && key.isNotBlank() && !savedName.equals("Gemini", ignoreCase = true)) {
                mapOf(savedName.trim().lowercase() to key)
            } else keysMap
            val savedModel = prefs.getString(KEY_MODEL, "").orEmpty()
            val modelsRaw = prefs.getString(KEY_PROVIDER_MODELS, "").orEmpty()
            val modelsMap = if (modelsRaw.isNotEmpty()) {
                runCatching {
                    val obj = json.parseToJsonElement(modelsRaw) as? JsonObject
                    obj?.entries?.mapNotNull { (k, v) ->
                        val valStr = (v as? JsonPrimitive)?.content.orEmpty()
                        if (valStr.isNotBlank()) k to valStr else null
                    }?.toMap().orEmpty()
                }.getOrDefault(emptyMap())
            } else emptyMap()
            val migratedModels = if (modelsMap.isEmpty() && savedModel.isNotBlank() && !savedName.equals("Gemini", ignoreCase = true)) {
                mapOf(savedName.trim().lowercase() to savedModel)
            } else modelsMap
            _providerModels.value = migratedModels
            _providerKeys.value = migratedKeys
            _config.value = Config(
                enabled = prefs.getBoolean(KEY_ENABLED, false),
                name = savedName,
                baseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty(),
                apiKey = key,
                model = savedModel,
                allowExecutor = prefs.getBoolean(KEY_ALLOW_EXECUTOR, true),
                allowDecision2 = prefs.getBoolean(KEY_ALLOW_DECISION2, true),
            )
            val history = decodeHistory(prefs.getString(KEY_RUN_HISTORY, "").orEmpty())
            _runHistory.value = history
            _lastRun.value = history.firstOrNull()
            _reasoningEffort.value = prefs.getString(KEY_REASONING_EFFORT, "off").orEmpty().ifBlank { "off" }
            _geminiExecutorModel.value = prefs.getString(KEY_GEMINI_EXECUTOR_MODEL, "gemini-2.5-flash").orEmpty().ifBlank { "gemini-2.5-flash" }
        }
    }

    fun setGeminiExecutorModel(context: Context, model: String) {
        ensureLoaded(context)
        val clean = model.trim().ifBlank { "gemini-2.5-flash" }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_GEMINI_EXECUTOR_MODEL, clean)
            .apply()
        _geminiExecutorModel.value = clean
    }

    fun setReasoningEffort(context: Context, level: String) {
        ensureLoaded(context)
        val clean = level.trim().lowercase().takeIf { it in setOf("off", "low", "medium", "high") } ?: "off"
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_REASONING_EFFORT, clean)
            .apply()
        _reasoningEffort.value = clean
    }

    fun isExecutorAllowed(context: Context): Boolean {
        ensureLoaded(context)
        return _config.value.allowExecutor
    }

    fun isDecision2Allowed(context: Context): Boolean {
        ensureLoaded(context)
        return _config.value.allowDecision2
    }

    fun setAllowExecutor(context: Context, allow: Boolean) {
        ensureLoaded(context)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ALLOW_EXECUTOR, allow)
            .apply()
        _config.value = _config.value.copy(allowExecutor = allow)
    }

    fun setAllowDecision2(context: Context, allow: Boolean) {
        ensureLoaded(context)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ALLOW_DECISION2, allow)
            .apply()
        _config.value = _config.value.copy(allowDecision2 = allow)
    }

    fun recordLastRun(
        ok: Boolean,
        providerUsed: String,
        goal: String,
        steps: Int,
        reason: String,
        status: String = if (ok) "VERIFIED" else "UNVERIFIED",
        durationMs: Long = 0L,
        trace: List<String> = emptyList(),
        providersUsed: List<String> = emptyList(),
    ) {
        val uniqueProviders = providersUsed.filter { it.isNotBlank() }.distinct().ifEmpty { listOf(providerUsed) }
        val report = LastRunReport(
            ok = ok,
            providerUsed = providerUsed,
            goal = goal.take(160),
            steps = steps,
            reason = reason.take(240),
            status = status,
            atMs = System.currentTimeMillis(),
            durationMs = durationMs.coerceAtLeast(0L),
            trace = trace.take(30),
            providersUsed = uniqueProviders,
        )
        val updated = (listOf(report) + _runHistory.value).take(MAX_RUN_HISTORY)
        _runHistory.value = updated
        _lastRun.value = report
        appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_RUN_HISTORY, encodeHistory(updated))
            ?.apply()
    }

    private fun encodeHistory(list: List<LastRunReport>): String = buildJsonArray {
        list.take(MAX_RUN_HISTORY).forEach { r ->
            add(buildJsonObject {
                put("ok", r.ok)
                put("providerUsed", r.providerUsed)
                put("goal", r.goal)
                put("steps", r.steps)
                put("reason", r.reason)
                put("status", r.status)
                put("atMs", r.atMs)
                put("durationMs", r.durationMs)
                put("trace", buildJsonArray { r.trace.forEach { add(JsonPrimitive(it)) } })
                put("providersUsed", buildJsonArray { r.providersUsed.forEach { add(JsonPrimitive(it)) } })
            })
        }
    }.toString()

    private fun decodeHistory(raw: String): List<LastRunReport> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val ok = (obj["ok"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: return@mapNotNull null
                val providerUsed = (obj["providerUsed"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val goal = (obj["goal"] as? JsonPrimitive)?.content.orEmpty()
                val steps = (obj["steps"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                val reason = (obj["reason"] as? JsonPrimitive)?.content.orEmpty()
                val status = (obj["status"] as? JsonPrimitive)?.content?.uppercase()
                    ?: if (ok) "VERIFIED" else "UNVERIFIED"
                val atMs = (obj["atMs"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                val durationMs = (obj["durationMs"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                val trace = (obj["trace"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
                val providers = (obj["providersUsed"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
                LastRunReport(
                    ok = ok,
                    providerUsed = providerUsed,
                    goal = goal,
                    steps = steps,
                    reason = reason,
                    status = status,
                    atMs = atMs,
                    durationMs = durationMs,
                    trace = trace,
                    providersUsed = providers.ifEmpty { listOf(providerUsed) },
                )
            }.take(MAX_RUN_HISTORY)
        }.getOrDefault(emptyList())
    }

    fun activeConfig(context: Context): Config? {
        ensureLoaded(context)
        return _config.value.takeIf { it.active }
    }

    fun savedKeyFor(providerName: String): String =
        _providerKeys.value[providerName.trim().lowercase()].orEmpty()

    private fun encryptProviderKeys(map: Map<String, String>): String {
        val raw = buildJsonObject {
            map.forEach { (k, v) -> if (v.isNotBlank()) put(k, v) }
        }.toString()
        return runCatching {
            Base64.encodeToString(cipher.encrypt(raw.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }.getOrDefault("")
    }

    fun savedModelFor(providerName: String): String =
        _providerModels.value[providerName.trim().lowercase()].orEmpty()

    private fun applyProviderHeaders(conn: HttpURLConnection, url: String, apiKey: String) {
        if (apiKey.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $apiKey")
        if (url.contains("opencode.ai", ignoreCase = true)) {
            conn.setRequestProperty("x-opencode-session", opencodeSessionId)
        }
    }

    private fun encodeStringMap(map: Map<String, String>): String = buildJsonObject {
        map.forEach { (k, v) -> if (v.isNotBlank()) put(k, v) }
    }.toString()

    fun save(context: Context, name: String, baseUrl: String, apiKey: String, model: String) {
        ensureLoaded(context)
        // Clear any stale 402/429 cooldown from the previous provider so the newly saved one is tried immediately.
        rateLimitedUntilMs = 0L
        val cleanUrl = normalizeBaseUrl(baseUrl)
        val cleanName = name.trim().ifBlank { "Custom" }
        val keyId = cleanName.lowercase()
        val cleanKey = apiKey.trim().ifEmpty { _providerKeys.value[keyId].orEmpty() }
        val cleanModel = model.trim()
        val updatedKeys = if (cleanKey.isNotEmpty()) {
            _providerKeys.value + (keyId to cleanKey)
        } else _providerKeys.value
        val updatedModels = if (cleanModel.isNotEmpty()) {
            _providerModels.value + (keyId to cleanModel)
        } else _providerModels.value
        _providerKeys.value = updatedKeys
        _providerModels.value = updatedModels
        val enc = if (cleanKey.isNotEmpty()) {
            runCatching {
                Base64.encodeToString(cipher.encrypt(cleanKey.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
            }.getOrDefault("")
        } else ""
        val keysEnc = encryptProviderKeys(updatedKeys)
        val isReady = cleanUrl.isNotEmpty() && cleanModel.isNotEmpty() && (cleanKey.isNotEmpty() || isSelfHostedUrl(cleanUrl))
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, isReady)
            .putString(KEY_NAME, cleanName)
            .putString(KEY_BASE_URL, cleanUrl)
            .putString(KEY_API_KEY_ENC, enc)
            .putString(KEY_PROVIDER_KEYS_ENC, keysEnc)
            .putString(KEY_PROVIDER_MODELS, encodeStringMap(updatedModels))
            .putString(KEY_MODEL, cleanModel)
            .apply()
        loaded = true
        _config.value = Config(
            enabled = isReady,
            name = cleanName,
            baseUrl = cleanUrl,
            apiKey = cleanKey,
            model = cleanModel,
            allowExecutor = _config.value.allowExecutor,
            allowDecision2 = _config.value.allowDecision2,
        )
    }

    fun resetToDefault(context: Context, currentProvider: String = "", currentModel: String = "") {
        ensureLoaded(context)
        val prev = _config.value
        val keyId = currentProvider.trim().lowercase()
        val cleanModel = currentModel.trim()
        val updatedModels = if (keyId.isNotEmpty() && cleanModel.isNotEmpty()) {
            _providerModels.value + (keyId to cleanModel)
        } else _providerModels.value
        _providerModels.value = updatedModels
        val modelsRaw = buildJsonObject {
            updatedModels.forEach { (k, v) -> if (v.isNotBlank()) put(k, v) }
        }.toString()
        // Switch active executor back to built-in Gemini while keeping every provider's saved key & model intact.
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, false)
            .putBoolean(KEY_ALLOW_EXECUTOR, prev.allowExecutor)
            .putBoolean(KEY_ALLOW_DECISION2, prev.allowDecision2)
            .putString(KEY_PROVIDER_MODELS, modelsRaw)
            .apply()
        loaded = true
        _config.value = prev.copy(enabled = false)
    }

    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<ModelInfo>> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeBaseUrl(baseUrl)
        val cleanKey = apiKey.trim()
        if (cleanUrl.isEmpty() || (cleanKey.isEmpty() && !isSelfHostedUrl(cleanUrl))) {
            return@withContext Result.failure(IllegalArgumentException("Enter Base URL and API Key first."))
        }
        runCatching {
            val conn = (URL("$cleanUrl/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 8_000
                applyProviderHeaders(this, cleanUrl, cleanKey)
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
                if (code !in 200..299) error("HTTP $code: ${body.take(120)}")
                parseModelInfosJson(body)
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun testModel(baseUrl: String, apiKey: String, model: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanUrl = normalizeBaseUrl(baseUrl)
        val cleanKey = apiKey.trim()
        val cleanModel = model.trim()
        if (cleanUrl.isEmpty() || cleanModel.isEmpty() || (cleanKey.isEmpty() && !isSelfHostedUrl(cleanUrl))) {
            return@withContext Result.failure(IllegalArgumentException("Enter Base URL, API Key, and Model ID."))
        }
        val payload = buildJsonObject {
            put("model", cleanModel)
            put("max_tokens", 16)
            put("temperature", 0.0)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", "Reply with only: OK")
                })
            })
        }.toString()
        runCatching {
            val conn = (URL("$cleanUrl/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 4_000
                readTimeout = 8_000
                applyProviderHeaders(this, cleanUrl, cleanKey)
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
                if (code !in 200..299) {
                    val errMsg = runCatching {
                        ((json.parseToJsonElement(body) as? JsonObject)?.get("error") as? JsonObject)
                            ?.get("message")?.let { (it as? JsonPrimitive)?.content }
                    }.getOrNull() ?: body.take(180)
                    error("HTTP $code: $errMsg")
                }
                parseChatCompletionContent(body)?.take(80) ?: error("Empty response from model")
            } finally {
                conn.disconnect()
            }
        }
    }

    data class ToolCallResult(
        val callId: String,
        val name: String,
        val argsJson: JsonObject,
        val assistantContent: String? = null,
        val fromNativeToolCall: Boolean = false,
    )

    sealed class ChatTurnResult {
        data class ToolCall(val call: ToolCallResult, val thinking: String = "") : ChatTurnResult()
        data class Text(val text: String, val thinking: String = "") : ChatTurnResult()
    }

    /**
     * Automatically scores and picks the best agent-capable model from ANY provider's list
     * without hardcoding a specific company or model ID.
     * Prioritizes: non-utility chat model -> tool calling -> free tier -> reasoning -> vision -> context length.
     */
    fun pickBestModel(models: List<ModelInfo>): ModelInfo? =
        rankCandidateModels(models).firstOrNull()

    /**
     * Ranks models strictly by real capabilities (toolCall, free, reasoning, vision, context)
     * without hardcoding any vendor or model ID, skipping non-chat utility models.
     */
    fun rankCandidateModels(models: List<ModelInfo>): List<ModelInfo> {
        if (models.isEmpty()) return emptyList()
        val nonChatTokens = listOf(
            "embed", "rerank", "moderation", "whisper", "tts", "transcribe",
            "dall-e", "imagen", "flux", "stable-diffusion", "guard", "shield",
        )
        return models.sortedByDescending { m ->
            val low = m.id.lowercase()
            val isNonChat = nonChatTokens.any { low.contains(it) }
            var score = 0
            if (isNonChat) score -= 500
            if (m.toolCall) score += 50
            if (m.isFree) score += 40
            if (m.reasoning) score += 25
            if (m.vision) score += 20
            score += ((m.contextLength ?: 0) / 16_000).coerceIn(0, 15)
            score
        }
    }

    /**
     * Probes the top ranked candidates live via testModel() and returns the first model
     * that actually responds successfully (avoids dead, 402, 404, or rate-limited models).
     */
    suspend fun pickWorkingBestModel(
        baseUrl: String,
        apiKey: String,
        models: List<ModelInfo>,
        maxProbes: Int = 5,
    ): Result<Pair<ModelInfo, Long>> = withContext(Dispatchers.IO) {
        val candidates = rankCandidateModels(models).take(maxProbes)
        if (candidates.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No models available to test"))
        }
        var lastErr = "No working model found"
        for (cand in candidates) {
            val t0 = System.currentTimeMillis()
            val res = testModel(baseUrl, apiKey, cand.id)
            if (res.isSuccess) {
                return@withContext Result.success(cand to (System.currentTimeMillis() - t0))
            }
            lastErr = "${cand.id}: ${res.exceptionOrNull()?.message ?: "failed"}"
        }
        Result.failure(IllegalStateException(lastErr))
    }

    /** Built-in Gemini via OpenAI-compatible endpoint so Home chat & fallbacks share one tool loop. */
    fun geminiOpenAiConfig(geminiApiKey: String, model: String = "gemini-2.5-flash"): Config = Config(
        enabled = geminiApiKey.isNotBlank(),
        name = "Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        apiKey = geminiApiKey.trim(),
        model = model,
    )

    /**
     * Clean single chat turn: returns either a tool call to execute OR a plain assistant reply.
     * Custom providers respect 429/402 cooldown; built-in Gemini bypasses custom-provider cooldown.
     */
    suspend fun nextChatTurn(
        config: Config,
        messages: JsonArray,
        tools: JsonArray,
        maxTokens: Int = 1_024,
        temperature: Double = 0.2,
        respectCooldown: Boolean = true,
        onDelta: ((thinking: String, content: String) -> Unit)? = null,
    ): ChatTurnResult? = withContext(Dispatchers.IO) {
        if (!config.active) return@withContext null
        if (respectCooldown && isRateLimited()) return@withContext null
        val isGeminiCompat = config.baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)
        val safeMessages = if (isGeminiCompat) flattenToolCallsForFallback(messages) else messages
        val (first, code) = postChatTurn(config, safeMessages, tools, maxTokens, temperature, respectCooldown, onDelta)
        if (first != null) return@withContext first
        if (code == 400 || code == 422) {
            postChatTurn(config, safeMessages, tools = null, maxTokens = maxTokens, temperature = temperature, respectCooldown = respectCooldown, onDelta = onDelta).first
        } else null
    }

    /**
     * Gemini's OpenAI-compatible endpoint rejects cross-provider assistant tool_calls lacking
     * thought_signature (HTTP 400). Convert those pairs into plain text summaries so fallback works.
     */
    fun flattenToolCallsForFallback(messages: JsonArray): JsonArray {
        val hasToolCalls = messages.any { el ->
            val obj = el as? JsonObject ?: return@any false
            obj["role"]?.let { (it as? JsonPrimitive)?.content } == "tool" || obj["tool_calls"] != null
        }
        if (!hasToolCalls) return messages
        return buildJsonArray {
            for (el in messages) {
                val obj = el as? JsonObject ?: continue
                val role = (obj["role"] as? JsonPrimitive)?.content.orEmpty()
                when {
                    role == "assistant" && obj["tool_calls"] is JsonArray -> {
                        val calls = (obj["tool_calls"] as JsonArray).mapNotNull { cEl ->
                            val fn = (cEl as? JsonObject)?.get("function") as? JsonObject ?: return@mapNotNull null
                            val name = (fn["name"] as? JsonPrimitive)?.content.orEmpty()
                            val args = (fn["arguments"] as? JsonPrimitive)?.content.orEmpty()
                            if (name.isBlank()) null else "$name($args)"
                        }
                        if (calls.isNotEmpty()) {
                            add(buildJsonObject {
                                put("role", "assistant")
                                put("content", "Called tool: ${calls.joinToString(", ")}")
                            })
                        }
                    }
                    role == "tool" -> {
                        val content = (obj["content"] as? JsonPrimitive)?.content.orEmpty()
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", "[Tool result]: $content")
                        })
                    }
                    else -> add(obj)
                }
            }
        }
    }

    private fun postChatTurn(
        config: Config,
        messages: JsonArray,
        tools: JsonArray?,
        maxTokens: Int,
        temperature: Double,
        respectCooldown: Boolean,
        onDelta: ((thinking: String, content: String) -> Unit)? = null,
    ): Pair<ChatTurnResult?, Int> {
        val wantStream = onDelta != null
        val payload = buildJsonObject {
            put("model", config.model)
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            put("messages", messages)
            if (wantStream) put("stream", true)
            val effort = _reasoningEffort.value
            if (effort in setOf("low", "medium", "high")) {
                put("reasoning_effort", effort)
            }
            if (tools != null && tools.isNotEmpty()) {
                put("tools", tools)
                put("tool_choice", "auto")
            }
        }.toString()
        val conn = runCatching {
            (URL("${normalizeBaseUrl(config.baseUrl)}/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 4_000
                readTimeout = if (wantStream) 45_000 else 20_000
                applyProviderHeaders(this, config.baseUrl, config.apiKey)
                setRequestProperty("Content-Type", "application/json")
            }
        }.getOrNull() ?: return null to 0
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            if (code !in 200..299) {
                if (respectCooldown) {
                    when (code) {
                        429 -> rateLimitedUntilMs = System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS
                        402 -> rateLimitedUntilMs = System.currentTimeMillis() + OUT_OF_CREDITS_COOLDOWN_MS
                    }
                }
                val err = conn.errorStream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
                lastFailureReason = "${config.name} HTTP $code"
                KoraLog.warn("provider", "${config.name} HTTP $code: ${err.take(140)}")
                return null to code
            }
            val contentType = conn.contentType.orEmpty().lowercase()
            val isSse = wantStream && (contentType.contains("event-stream") || !contentType.contains("application/json"))
            if (isSse && onDelta != null) {
                val res = readChatTurnStream(conn, onDelta)
                return res to code
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use(BufferedReader::readText)
            parseChatTurnBody(body) to code
        } catch (e: Exception) {
            KoraLog.warn("provider", "${config.name} failed: ${e.message}")
            null to 0
        } finally {
            conn.disconnect()
        }
    }

    private fun parseChatTurnBody(body: String): ChatTurnResult? {
        val reasoning = extractReasoning(body)
        val toolCall = parseToolCallResult(body)
        return if (toolCall != null) {
            ChatTurnResult.ToolCall(toolCall, reasoning)
        } else {
            val rawContent = parseChatCompletionContent(body).orEmpty()
            val (cleanText, inlineThink) = splitInlineThink(rawContent)
            val combinedThinking = reasoning.ifBlank { inlineThink }
            if (cleanText.isNotEmpty()) ChatTurnResult.Text(cleanText, combinedThinking) else null
        }
    }

    private fun splitInlineThink(raw: String): Pair<String, String> {
        val openIdx = raw.indexOf("<think>")
        if (openIdx < 0) return raw.trim() to ""
        val afterOpen = openIdx + 7
        val closeIdx = raw.indexOf("</think>", afterOpen)
        return if (closeIdx >= 0) {
            val think = raw.substring(afterOpen, closeIdx).trim()
            val rest = (raw.substring(0, openIdx) + raw.substring(closeIdx + 8)).trim()
            rest to think
        } else {
            val think = raw.substring(afterOpen).trim()
            val before = raw.substring(0, openIdx).trim()
            before to think
        }
    }

    private fun readChatTurnStream(
        conn: HttpURLConnection,
        onDelta: (thinking: String, content: String) -> Unit,
    ): ChatTurnResult? {
        val thinkingBuf = StringBuilder()
        val contentBuf = StringBuilder()
        val rawFallback = StringBuilder()
        var sawDataLine = false
        var lastEmitMs = 0L
        var tcId = ""
        var tcName = ""
        val tcArgs = StringBuilder()
        fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                if (!sawDataLine && line.isNotBlank() && !line.startsWith("data:") && !line.startsWith(":")) {
                    rawFallback.append(line).append('\n')
                    continue
                }
                if (!line.startsWith("data:")) continue
                sawDataLine = true
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") break
                val obj = runCatching { json.parseToJsonElement(data) as? JsonObject }.getOrNull() ?: continue
                val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
                val delta = (choice["delta"] as? JsonObject) ?: (choice["message"] as? JsonObject) ?: continue

                val rChunk = delta.str("reasoning_content")
                    ?: delta.str("reasoning")
                    ?: delta.str("thinking")
                    ?: delta.str("thought")
                if (!rChunk.isNullOrEmpty()) thinkingBuf.append(rChunk)

                val details = delta["reasoning_details"] as? JsonArray
                if (details != null) {
                    for (el in details) {
                        val d = el as? JsonObject ?: continue
                        val part = d.str("text") ?: d.str("summary") ?: d.str("content")
                        if (!part.isNullOrEmpty()) thinkingBuf.append(part)
                    }
                }

                val cChunk = delta.str("content")
                if (!cChunk.isNullOrEmpty()) contentBuf.append(cChunk)

                val tcs = delta["tool_calls"] as? JsonArray
                if (tcs != null && tcs.isNotEmpty()) {
                    val firstTc = tcs.firstOrNull() as? JsonObject
                    if (firstTc != null) {
                        firstTc.str("id")?.takeIf { it.isNotBlank() }?.let { tcId = it }
                        val fn = firstTc["function"] as? JsonObject
                        fn?.str("name")?.takeIf { it.isNotBlank() }?.let { if (tcName.isEmpty()) tcName = it else tcName += it }
                        fn?.str("arguments")?.let { tcArgs.append(it) }
                    }
                }

                val now = System.currentTimeMillis()
                if (now - lastEmitMs >= 80L) {
                    lastEmitMs = now
                    val (visible, inlineThink) = splitInlineThink(contentBuf.toString())
                    val liveThink = thinkingBuf.toString().ifBlank { inlineThink }
                    onDelta(liveThink, visible)
                }
            }
        }

        if (!sawDataLine && rawFallback.isNotBlank()) {
            return parseChatTurnBody(rawFallback.toString())
        }

        val (cleanText, inlineThink) = splitInlineThink(contentBuf.toString())
        val combinedThinking = thinkingBuf.toString().trim().ifBlank { inlineThink }
        onDelta(combinedThinking, cleanText)

        if (tcName.isNotBlank()) {
            val rawArgs = tcArgs.toString().ifBlank { "{}" }
            val argsObj = runCatching { json.parseToJsonElement(rawArgs) as? JsonObject }.getOrNull() ?: buildJsonObject {}
            return ChatTurnResult.ToolCall(
                ToolCallResult(
                    callId = tcId.ifBlank { "call_1" },
                    name = tcName,
                    argsJson = argsObj,
                    assistantContent = cleanText.ifBlank { null },
                    fromNativeToolCall = true,
                ),
                combinedThinking,
            )
        }
        return if (cleanText.isNotEmpty()) ChatTurnResult.Text(cleanText, combinedThinking) else null
    }

    internal fun extractReasoning(body: String): String {
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return ""
        val choices = obj["choices"] as? JsonArray ?: return ""
        val msg = (choices.firstOrNull() as? JsonObject)?.get("message") as? JsonObject ?: return ""
        fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        // Direct string fields (DeepSeek, OpenRouter, Groq, Ollama, custom OpenAI-compat).
        msg.str("reasoning_content")?.let { return it }
        msg.str("reasoning")?.let { return it }
        msg.str("thinking")?.let { return it }
        msg.str("thought")?.let { return it }
        // OpenRouter structured reasoning_details array.
        val details = msg["reasoning_details"] as? JsonArray
        if (details != null && details.isNotEmpty()) {
            val joined = details.mapNotNull { el ->
                val d = el as? JsonObject ?: return@mapNotNull null
                d.str("text") ?: d.str("summary") ?: d.str("content")
            }.joinToString("\n").trim()
            if (joined.isNotEmpty()) return joined
        }
        // Inline <think>...</think> tags inside content (even when tool_calls are present).
        val content = msg.str("content").orEmpty()
        return Regex("(?s)<think>(.*?)</think>").find(content)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    /**
     * Proper Clean multi-turn OpenAI tool-calling request.
     * Sends the real conversation history (system + user + assistant(tool_calls) + tool results)
     * so strong models like nemotron/llama/gpt never lose track or loop.
     */
    suspend fun nextToolTurn(
        config: Config,
        messages: JsonArray,
        tools: JsonArray,
        maxTokens: Int = 4_096,
        temperature: Double = 0.0,
    ): ToolCallResult? = withContext(Dispatchers.IO) {
        if (!config.active) {
            lastFailureReason = "${config.name}: inactive"
            return@withContext null
        }
        if (isRateLimited()) {
            lastFailureReason = "${config.name}: rate-limit cooldown"
            return@withContext null
        }
        val (first, code) = postMessages(config, messages, tools, maxTokens, temperature)
        if (first != null) return@withContext first
        // Only retry without `tools` when the provider rejected the schema (HTTP 400/422),
        // never on rate-limit (429), payload-size (413), or auth errors.
        if (code == 400 || code == 422) {
            postMessages(config, messages, tools = null, maxTokens = maxTokens, temperature = temperature).first
        } else null
    }

    private fun postMessages(
        config: Config,
        messages: JsonArray,
        tools: JsonArray?,
        maxTokens: Int,
        temperature: Double,
    ): Pair<ToolCallResult?, Int> {
        val payload = buildJsonObject {
            put("model", config.model)
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            put("messages", messages)
            val effort = _reasoningEffort.value
            if (effort in setOf("low", "medium", "high")) {
                put("reasoning_effort", effort)
            }
            if (tools != null && tools.isNotEmpty()) {
                put("tools", tools)
                put("tool_choice", "auto")
            }
        }.toString()
        val conn = runCatching {
            (URL("${normalizeBaseUrl(config.baseUrl)}/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 40_000
                applyProviderHeaders(this, config.baseUrl, config.apiKey)
                setRequestProperty("Content-Type", "application/json")
            }
        }.getOrNull() ?: run {
            lastFailureReason = "${config.name}: connection failed"
            return null to 0
        }
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            if (code !in 200..299) {
                when (code) {
                    429 -> rateLimitedUntilMs = System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS
                    402 -> rateLimitedUntilMs = System.currentTimeMillis() + OUT_OF_CREDITS_COOLDOWN_MS
                }
                val err = conn.errorStream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
                lastFailureReason = "${config.name} HTTP $code"
                KoraLog.warn("provider", "${config.name} HTTP $code: ${err.take(140)}")
                return null to code
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use(BufferedReader::readText)
            val parsed = parseToolCallResult(body)
            if (parsed == null) {
                lastFailureReason = "${config.name}: no tool/action returned"
            } else {
                lastFailureReason = ""
            }
            parsed to code
        } catch (e: Exception) {
            lastFailureReason = "${config.name}: ${e.message ?: "error"}"
            KoraLog.warn("provider", "${config.name} failed: ${e.message}")
            null to 0
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseToolCallResult(body: String): ToolCallResult? {
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val choices = obj["choices"] as? JsonArray ?: return null
        val first = choices.firstOrNull() as? JsonObject ?: return null
        val msg = first["message"] as? JsonObject ?: return null
        val content = (msg["content"] as? JsonPrimitive)?.content?.trim()
        val toolCalls = msg["tool_calls"] as? JsonArray
        val firstCall = toolCalls?.firstOrNull() as? JsonObject
        val fn = firstCall?.get("function") as? JsonObject
        if (fn != null) {
            val name = (fn["name"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (name.isNotEmpty()) {
                val id = (firstCall["id"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { "call_${System.nanoTime()}" }
                val argsRaw = (fn["arguments"] as? JsonPrimitive)?.content?.trim().orEmpty()
                val argsObj = runCatching { json.parseToJsonElement(argsRaw) as? JsonObject }.getOrNull()
                    ?: (fn["arguments"] as? JsonObject)
                    ?: buildJsonObject {}
                val merged = buildJsonObject {
                    put("tool", name)
                    argsObj.forEach { (k, v) -> put(k, v) }
                }
                return ToolCallResult(
                    callId = id,
                    name = name,
                    argsJson = merged,
                    assistantContent = content,
                    fromNativeToolCall = true,
                )
            }
        }
        if (!content.isNullOrBlank()) {
            val cleaned = content
                .replace(Regex("(?s)<think>.*?</think>"), "")
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                val parsed = runCatching { json.parseToJsonElement(cleaned.substring(start, end + 1)) as? JsonObject }.getOrNull()
                if (parsed != null) {
                    val tool = (parsed["tool"] as? JsonPrimitive)?.content?.trim().orEmpty()
                    if (tool.isNotEmpty()) {
                        return ToolCallResult(
                            callId = "call_${System.nanoTime()}",
                            name = tool,
                            argsJson = parsed,
                            assistantContent = content,
                            fromNativeToolCall = false,
                        )
                    }
                }
            }
        }
        return null
    }

    suspend fun chatCompletion(
        config: Config,
        prompt: String,
        maxTokens: Int = 120,
        temperature: Double = 0.0,
        tools: JsonArray? = null,
    ): String? = withContext(Dispatchers.IO) {
        if (!config.active) {
            lastFailureReason = "${config.name}: inactive"
            return@withContext null
        }
        if (isRateLimited()) {
            lastFailureReason = "${config.name}: rate-limit cooldown"
            return@withContext null
        }
        val (first, code) = postChatCompletion(config, prompt, maxTokens, temperature, tools)
        if (first != null) return@withContext first
        // Only retry without `tools` when the provider rejected the schema (HTTP 400/422).
        if (tools != null && (code == 400 || code == 422)) {
            return@withContext postChatCompletion(config, prompt, maxTokens, temperature, tools = null).first
        }
        null
    }

    private fun postChatCompletion(
        config: Config,
        prompt: String,
        maxTokens: Int,
        temperature: Double,
        tools: JsonArray?,
    ): Pair<String?, Int> {
        val payload = buildJsonObject {
            put("model", config.model)
            put("max_tokens", maxTokens)
            put("temperature", temperature)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", prompt)
                })
            })
            if (tools != null && tools.isNotEmpty()) {
                put("tools", tools)
                put("tool_choice", "auto")
            }
        }.toString()
        val conn = runCatching {
            (URL("${normalizeBaseUrl(config.baseUrl)}/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 4_000
                readTimeout = 15_000
                applyProviderHeaders(this, config.baseUrl, config.apiKey)
                setRequestProperty("Content-Type", "application/json")
            }
        }.getOrNull() ?: return null to 0
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            if (code !in 200..299) {
                when (code) {
                    429 -> rateLimitedUntilMs = System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS
                    402 -> rateLimitedUntilMs = System.currentTimeMillis() + OUT_OF_CREDITS_COOLDOWN_MS
                }
                val err = conn.errorStream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
                KoraLog.warn("provider", "${config.name} HTTP $code: ${err.take(140)}")
                return null to code
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream)).use(BufferedReader::readText)
            parseToolCallOrContent(body) to code
        } catch (e: Exception) {
            KoraLog.warn("provider", "${config.name} failed: ${e.message}")
            null to 0
        } finally {
            conn.disconnect()
        }
    }

    /**
     * OpenAI-compatible function-calling schema so toolcall-only models work natively.
     * Parameter schemas come from KoraToolRegistry specs (single source of truth) so the
     * Executor, Gemini, and MCP server can never drift from the real tool handlers.
     */
    fun executorToolsSchema(): JsonArray {
        fun fn(name: String, desc: String) = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                val spec = com.example.kora.tools.KoraToolRegistry.spec(name)
                put("name", name)
                put("description", spec?.description?.takeIf { it.isNotBlank() } ?: desc)
                put("parameters", when {
                    name == "done" -> buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("summary", buildJsonObject { put("type", "string"); put("description", "Brief result summary") })
                            put("evidence", buildJsonObject { put("type", "string"); put("description", "Exact text visible on the current screen that proves the goal is complete") })
                        })
                        put("required", buildJsonArray { add(JsonPrimitive("evidence")) })
                    }
                    spec != null -> spec.toJsonSchema()
                    else -> buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {})
                    }
                })
            })
        }
        return buildJsonArray {
            add(fn("open_app", "Open app"))
            add(fn("open_deep_link", "Open URL or deep link (tel/sms/mailto/geo)"))
            add(fn("close_app", "Close app"))
            add(fn("list_apps", "List installed apps"))
            add(fn("screen_look", "Read live screen"))
            add(fn("screen_visual", "Capture annotated screenshot of the current screen"))
            add(fn("tap_visual", "Tap an unlabeled visual target"))
            add(fn("press", "Tap element"))
            add(fn("press_sequence", "Tap elements in order"))
            add(fn("tap_at", "Tap normalized 0..1000 coords"))
            add(fn("type_text", "Type text"))
            add(fn("scroll", "Scroll screen"))
            add(fn("swipe", "Swipe normalized coords"))
            add(fn("pinch", "Perform a two-finger pinch gesture"))
            add(fn("wait_for_element", "Wait for label"))
            add(fn("system_action", "System nav"))
            add(fn("device_control", "Toggle volume/brightness/wifi/bt/dnd/settings"))
            add(fn("device_lock_state", "Check lock state"))
            add(fn("unlock_device", "Unlock phone"))
            add(fn("lock_device", "Lock phone"))
            add(fn("read_notifications", "Read notifications"))
            add(fn("device_status", "Read phone status"))
            add(fn("task_status", "Check which exact model/provider ran the latest Executor task and its status"))
            add(fn("read_task_result", "Read the latest finished Executor task result"))
            add(fn("get_execution_history", "Read recent Executor task history"))
            add(fn("resume_task", "Retry an unfinished Executor goal from the current screen"))
            add(fn("app_details", "Read app info"))
            add(fn("done", "Mark goal complete"))
        }
    }

    internal fun normalizeBaseUrl(raw: String): String =
        raw.trim().trimEnd('/').removeSuffix("/chat/completions")

    internal fun maskApiKey(key: String): String {
        val k = key.trim()
        if (k.isEmpty()) return ""
        if (k.length <= 4) return "••••"
        return "${k.take(3)}••••••${k.takeLast(1)}"
    }

    internal fun parseModelsJson(body: String): List<String> = parseModelInfosJson(body).map { it.id }

    internal fun parseModelInfosJson(body: String): List<ModelInfo> {
        val obj = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val arr = obj["data"] as? JsonArray ?: return emptyList()
        val byId = linkedMapOf<String, ModelInfo>()
        for (el in arr) {
            val m = el as? JsonObject ?: continue
            val id = (m["id"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            if (id in byId) continue
            val lower = id.lowercase()

            val pricing = m["pricing"] as? JsonObject
            val promptPrice = (pricing?.get("prompt") as? JsonPrimitive)?.content?.trim()
            val completionPrice = (pricing?.get("completion") as? JsonPrimitive)?.content?.trim()
            val isFree = ":free" in lower || "/free" in lower || "-free" in lower || lower.endsWith("free") ||
                (promptPrice == "0" && completionPrice == "0")

            val arch = m["architecture"] as? JsonObject
            val modality = (arch?.get("modality") as? JsonPrimitive)?.content?.lowercase().orEmpty()
            val inputMods = (arch?.get("input_modalities") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.lowercase() }
                .orEmpty()
            val supportedParams = (m["supported_parameters"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.lowercase() }
                .orEmpty()

            val vision = "image" in inputMods || modality.substringBefore("->").contains("image") ||
                "vision" in lower || "vl" in lower.split("-", "_", "/")
            val reasoning = "reasoning" in supportedParams || "include_reasoning" in supportedParams ||
                "reasoning" in lower || "-r1" in lower || "/r1" in lower || "thinking" in lower
            val toolCall = "tools" in supportedParams || "tool_choice" in supportedParams || "toolcall" in lower
            val ctxLen = ((m["context_length"] ?: m["context_window"] ?: m["max_context_length"]) as? JsonPrimitive)
                ?.content?.toIntOrNull()?.takeIf { it > 0 }

            byId[id] = ModelInfo(
                id = id,
                isFree = isFree,
                vision = vision,
                reasoning = reasoning,
                toolCall = toolCall,
                contextLength = ctxLen,
            )
        }
        return byId.values.sortedBy { it.id }
    }

    internal fun parseToolCallOrContent(body: String): String? {
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val choices = obj["choices"] as? JsonArray ?: return null
        val first = choices.firstOrNull() as? JsonObject ?: return null
        val msg = first["message"] as? JsonObject ?: return null
        val toolCalls = msg["tool_calls"] as? JsonArray
        val firstCall = toolCalls?.firstOrNull() as? JsonObject
        val fn = firstCall?.get("function") as? JsonObject
        if (fn != null) {
            val name = (fn["name"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (name.isNotEmpty()) {
                val argsRaw = (fn["arguments"] as? JsonPrimitive)?.content?.trim().orEmpty()
                val argsObj = runCatching { json.parseToJsonElement(argsRaw) as? JsonObject }.getOrNull()
                    ?: (fn["arguments"] as? JsonObject)
                    ?: buildJsonObject {}
                return buildJsonObject {
                    put("tool", name)
                    argsObj.forEach { (k, v) -> put(k, v) }
                }.toString()
            }
        }
        val contentPrim = msg["content"] as? JsonPrimitive ?: return null
        if (!contentPrim.isString) return null
        return contentPrim.content.trim().takeIf { it.isNotEmpty() }
    }

    internal fun parseChatCompletionContent(body: String): String? = parseToolCallOrContent(body)
}
