package com.example.kora.tools

import android.content.Context
import com.example.kora.accessibility.ScreenElement
import com.example.kora.core.KoraLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.ArrayDeque
import kotlin.math.hypot

data class UiActionTrace(
    val timestampMs: Long,
    val appPkg: String,
    val toolName: String,
    val userGoal: String,
    val index: Int,
    val resolvedLabel: String,
    val resourceId: String,
    val xNorm: Float,
    val yNorm: Float,
    val preSignature: String,
)

data class MistakeRule(
    val appPackage: String,
    val userGoal: String,
    val forbiddenResId: String = "",
    val forbiddenLabel: String = "",
    val forbiddenXNorm: Float? = null,
    val forbiddenYNorm: Float? = null,
    val preferredTarget: String = "",
    val ruleSummary: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Closed-loop "Never-Repeat-Mistakes" self-learning engine for Kora (Ported from DeepX Jarvis):
 * - Action trace ring buffer (16 recent UI actions) + 12s -250 dead-wrapper penalty on silent no-ops
 * - Voice correction & direct veto learner (User saying "wrong button", "not that one", "don't tap X")
 * - Hard deterministic enforcement (-600 veto, +160 boost)
 * - Persistent storage (max 64 rules) in SharedPreferences("kora_mistake_rules_v1")
 */
object MistakeRuleEngine {
    private const val PREFS_NAME = "kora_mistake_rules_v1"
    private const val KEY_RULES_JSON = "rules_json"
    private const val MAX_RULES = 64
    private const val MAX_TRACE = 16
    const val HARD_VETO_SCORE = -600
    const val PREFERRED_BOOST_SCORE = 160
    const val FORBIDDEN_COORD_RADIUS = 0.05f

    private val json = Json { ignoreUnknownKeys = true }
    private val rules = ArrayList<MistakeRule>(MAX_RULES)
    private val actionTrace = ArrayDeque<UiActionTrace>(MAX_TRACE)
    @Volatile
    private var isLoaded = false

    private val CORRECTION_CUES = listOf(
        "wrong button", "wrong tab", "wrong option", "wrong click", "don't click", "don't tap",
        "never tap", "instead of", "not that one", "गलती", "गलत", "दोबारा मत", "मत करो", "ऐसे नहीं"
    )

    fun recordAction(
        appPkg: String,
        toolName: String,
        userGoal: String,
        index: Int,
        resolvedLabel: String,
        resourceId: String,
        xNorm: Float,
        yNorm: Float,
        preSignature: String,
    ) {
        synchronized(actionTrace) {
            if (actionTrace.size >= MAX_TRACE) actionTrace.pollFirst()
            actionTrace.addLast(
                UiActionTrace(
                    timestampMs = System.currentTimeMillis(),
                    appPkg = appPkg,
                    toolName = toolName,
                    userGoal = userGoal,
                    index = index,
                    resolvedLabel = resolvedLabel,
                    resourceId = resourceId,
                    xNorm = xNorm,
                    yNorm = yNorm,
                    preSignature = preSignature,
                ),
            )
        }
    }

    fun learnFromUserCorrection(context: Context, userUtterance: String, currentPkg: String) {
        ensureLoaded(context)
        val low = userUtterance.lowercase().trim()
        val isCorrection = CORRECTION_CUES.any { low.contains(it) }
        if (!isCorrection) return

        val lastTrace = synchronized(actionTrace) { actionTrace.peekLast() } ?: return
        val Rule = MistakeRule(
            appPackage = currentPkg.ifEmpty { lastTrace.appPkg },
            userGoal = lastTrace.userGoal,
            forbiddenResId = lastTrace.resourceId,
            forbiddenLabel = lastTrace.resolvedLabel,
            forbiddenXNorm = lastTrace.xNorm,
            forbiddenYNorm = lastTrace.yNorm,
            ruleSummary = "Vetoed '${lastTrace.resolvedLabel}' based on user correction '$userUtterance'",
        )
        addRule(context, Rule)
        KoraLog.warn("mistake", "Learned veto rule for '${lastTrace.resolvedLabel}' in ${lastTrace.appPkg}")
    }

    fun computeAdjustment(appPkg: String, query: String, element: ScreenElement, sw: Int, sh: Int): Int {
        val rulesSnapshot = synchronized(rules) { ArrayList(rules) }
        if (rulesSnapshot.isEmpty()) return 0

        val qLow = query.lowercase().trim()
        val lblLow = element.label.lowercase().trim()
        val resLow = element.resourceId.lowercase().trim()
        val xNorm = if (sw > 0) element.centerX / sw.toFloat() else 0.5f
        val yNorm = if (sh > 0) element.centerY / sh.toFloat() else 0.5f

        var adjustment = 0
        for (r in rulesSnapshot) {
            if (r.appPackage.isNotEmpty() && !r.appPackage.equals(appPkg, ignoreCase = true)) continue

            val resMatch = r.forbiddenResId.isNotEmpty() && resLow.contains(r.forbiddenResId.lowercase())
            val labelMatch = r.forbiddenLabel.isNotEmpty() && lblLow.contains(r.forbiddenLabel.lowercase())
            val coordMatch = r.forbiddenXNorm != null && r.forbiddenYNorm != null &&
                hypot(xNorm - r.forbiddenXNorm, yNorm - r.forbiddenYNorm) <= FORBIDDEN_COORD_RADIUS

            if (resMatch || labelMatch || coordMatch) {
                adjustment += HARD_VETO_SCORE
            }

            if (r.preferredTarget.isNotEmpty() && lblLow.contains(r.preferredTarget.lowercase())) {
                adjustment += PREFERRED_BOOST_SCORE
            }
        }
        return adjustment
    }

    fun addRule(context: Context, rule: MistakeRule) {
        synchronized(rules) {
            rules.removeAll { it.forbiddenLabel.equals(rule.forbiddenLabel, ignoreCase = true) && it.appPackage.equals(rule.appPackage, ignoreCase = true) }
            if (rules.size >= MAX_RULES) rules.removeAt(0)
            rules.add(rule)
            saveToDisk(context)
        }
    }

    private fun ensureLoaded(context: Context) {
        if (isLoaded) return
        synchronized(rules) {
            if (isLoaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val jsonStr = prefs.getString(KEY_RULES_JSON, null)
            if (!jsonStr.isNullOrBlank()) {
                runCatching {
                    val arr = json.parseToJsonElement(jsonStr).jsonArray
                    rules.clear()
                    arr.forEach { el ->
                        val obj = el.jsonObject
                        rules.add(
                            MistakeRule(
                                appPackage = obj["appPackage"]?.jsonPrimitive?.content.orEmpty(),
                                userGoal = obj["userGoal"]?.jsonPrimitive?.content.orEmpty(),
                                forbiddenResId = obj["forbiddenResId"]?.jsonPrimitive?.content.orEmpty(),
                                forbiddenLabel = obj["forbiddenLabel"]?.jsonPrimitive?.content.orEmpty(),
                                forbiddenXNorm = obj["forbiddenXNorm"]?.jsonPrimitive?.doubleOrNull?.toFloat(),
                                forbiddenYNorm = obj["forbiddenYNorm"]?.jsonPrimitive?.doubleOrNull?.toFloat(),
                                preferredTarget = obj["preferredTarget"]?.jsonPrimitive?.content.orEmpty(),
                                ruleSummary = obj["ruleSummary"]?.jsonPrimitive?.content.orEmpty(),
                                updatedAtMs = obj["updatedAtMs"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }
            isLoaded = true
        }
    }

    private fun saveToDisk(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = buildJsonArray {
            rules.forEach { r ->
                add(
                    buildJsonObject {
                        put("appPackage", r.appPackage)
                        put("userGoal", r.userGoal)
                        put("forbiddenResId", r.forbiddenResId)
                        put("forbiddenLabel", r.forbiddenLabel)
                        r.forbiddenXNorm?.let { put("forbiddenXNorm", it) }
                        r.forbiddenYNorm?.let { put("forbiddenYNorm", it) }
                        put("preferredTarget", r.preferredTarget)
                        put("ruleSummary", r.ruleSummary)
                        put("updatedAtMs", r.updatedAtMs)
                    },
                )
            }
        }
        prefs.edit().putString(KEY_RULES_JSON, arr.toString()).apply()
    }
}
