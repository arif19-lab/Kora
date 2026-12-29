package com.example.kora.core

import com.example.kora.KoraApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Self-healing per-app UI graph memory.
 * - Learns reusable controls (label + screen zone) automatically from screen snapshots.
 * - Learns navigation edges (fromScreen -> action -> toScreen) across real transitions.
 * - Tracks hit/miss confidence and auto-prunes stale entries that repeatedly fail.
 * - Enforces privacy exclusions for sensitive payment/banking apps and user-excluded packages.
 */
object AppMemory {
    data class ActionEntry(
        val label: String,
        val count: Int = 0,
        val misses: Int = 0,
        val lastUsedMs: Long = System.currentTimeMillis(),
        val zone: String = "",
    ) {
        val confidence: Int
            get() {
                val total = count + misses
                if (total == 0) return 60 // newly discovered control
                return ((count * 100f) / total).toInt().coerceIn(0, 100)
            }
    }

    data class NavEdge(
        val from: String,
        val action: String,
        val to: String,
        val count: Int = 1,
        val lastUsedMs: Long = System.currentTimeMillis(),
    )

    data class AppEntry(
        val packageName: String,
        val appName: String,
        val actions: List<ActionEntry>,
        val paths: List<NavEdge> = emptyList(),
        val lastUpdatedMs: Long = System.currentTimeMillis(),
    )

    data class MemorySnapshot(
        val apps: List<AppEntry> = emptyList(),
        val excluded: Set<String> = emptySet(),
    )

    private val sensitivePackageHints = listOf(
        "bank", "wallet", "bkash", "nagad", "rocket", "upay", "paypal", "paytm", "gpay",
        "paisa", "binance", "coinbase", "redotpay", "stripe", "authenticator", "bitwarden", "keepass",
    )

    private val sensitiveLabelHints = listOf("password", "passcode", "otp", "pin", "cvv", "secret")

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private val lastScreenByPkg = ConcurrentHashMap<String, String>()

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val _excluded = MutableStateFlow<Set<String>>(emptySet())
    val excluded: StateFlow<Set<String>> = _excluded.asStateFlow()

    @Volatile
    private var loaded = false

    fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val snap = loadFromDisk()
            _apps.value = snap.apps
            _excluded.value = snap.excluded
        }
    }

    fun isSensitivePackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return sensitivePackageHints.any { it in lower }
    }

    fun isExcluded(pkg: String): Boolean = isSensitivePackage(pkg) || pkg in _excluded.value

    fun setExcluded(pkg: String, exclude: Boolean) {
        ensureLoaded()
        synchronized(lock) {
            val nextExcluded = if (exclude) _excluded.value + pkg else _excluded.value - pkg
            val nextApps = if (exclude) _apps.value.filterNot { it.packageName == pkg } else _apps.value
            _excluded.value = nextExcluded
            _apps.value = nextApps
            saveToDisk(MemorySnapshot(nextApps, nextExcluded))
        }
    }

    /** Records a verified UI action, discovers screen controls/zones, and updates navigation graph edges. */
    fun recordFromTool(tool: String, args: JsonObject, result: JsonObject) {
        ensureLoaded()
        val ok = result["ok"]?.toString() != "false"
        val pkg = extractString(result, "package")
            ?: extractString(result, "app")
            ?: extractPackageFromScreen(result)
            ?: return
        if (pkg.isBlank() || pkg == "unknown" || pkg == "com.android.launcher") return
        if (isExcluded(pkg)) return

        if (!ok) {
            val error = extractString(result, "error").orEmpty().lowercase()
            val category = extractString(result, "incident_category").orEmpty().lowercase()
            if (tool == "press" && (category == "element_not_found" || "could not find" in error)) {
                val missing = extractString(args, "expected_label") ?: extractString(args, "number")
                if (!missing.isNullOrBlank()) recordMiss(pkg, missing)
            }
            return
        }

        val appName = extractString(result, "target")
            ?: extractString(args, "name")?.takeIf { tool == "open_app" || tool == "close_app" }
            ?: prettyPackageName(pkg)

        val tappedLabel = when (tool) {
            "press" -> extractString(result, "tapped") ?: extractString(args, "expected_label")
            "type_text" -> "input field"
            "open_app" -> "open"
            "scroll" -> extractString(args, "direction")?.let { "scroll $it" }
            else -> null
        }?.trim()?.take(48)?.takeIf { it.isNotEmpty() && !isSensitiveLabel(it) }

        val screen = extractString(result, "screen")
        val screenControls = screen?.let(::extractControlsFromScreen).orEmpty()
        val toAnchor = screen?.let(::extractScreenAnchor)
        val fromAnchor = lastScreenByPkg[pkg]
        val screenChanged = result["screen_changed"]?.toString() == "true"
        if (!toAnchor.isNullOrBlank()) {
            lastScreenByPkg[pkg] = toAnchor
        }

        if (tappedLabel == null && screenControls.isEmpty()) return

        synchronized(lock) {
            val now = System.currentTimeMillis()
            val list = _apps.value.toMutableList()
            val idx = list.indexOfFirst { it.packageName == pkg }
            val existing = if (idx >= 0) list[idx] else null
            val actions = existing?.actions?.toMutableList() ?: mutableListOf()
            val paths = existing?.paths?.toMutableList() ?: mutableListOf()

            fun upsertAction(label: String, zone: String, incrementUse: Boolean) {
                val clean = label.trim().take(48)
                if (clean.isEmpty() || isSensitiveLabel(clean)) return
                val actIdx = actions.indexOfFirst { it.label.equals(clean, ignoreCase = true) }
                if (actIdx >= 0) {
                    val prev = actions[actIdx]
                    actions[actIdx] = prev.copy(
                        count = if (incrementUse) prev.count + 1 else prev.count,
                        lastUsedMs = now,
                        zone = if (zone.isNotEmpty()) zone else prev.zone,
                    )
                } else {
                    actions += ActionEntry(
                        label = clean,
                        count = if (incrementUse) 1 else 0,
                        misses = 0,
                        lastUsedMs = now,
                        zone = zone,
                    )
                }
            }

            for ((ctrlLabel, ctrlZone) in screenControls) {
                upsertAction(ctrlLabel, ctrlZone, incrementUse = false)
            }
            if (tappedLabel != null) {
                upsertAction(tappedLabel, "", incrementUse = true)
            }

            // Record navigation edge when a press transitions from one distinct screen anchor to another.
            if (tool == "press" && screenChanged && tappedLabel != null &&
                !fromAnchor.isNullOrBlank() && !toAnchor.isNullOrBlank() &&
                !fromAnchor.equals(toAnchor, ignoreCase = true)
            ) {
                val edgeIdx = paths.indexOfFirst {
                    it.from.equals(fromAnchor, ignoreCase = true) &&
                        it.action.equals(tappedLabel, ignoreCase = true) &&
                        it.to.equals(toAnchor, ignoreCase = true)
                }
                if (edgeIdx >= 0) {
                    val prev = paths[edgeIdx]
                    paths[edgeIdx] = prev.copy(count = prev.count + 1, lastUsedMs = now)
                } else {
                    paths += NavEdge(from = fromAnchor, action = tappedLabel, to = toAnchor, count = 1, lastUsedMs = now)
                }
            }

            val trimmedActions = actions
                .sortedWith(compareByDescending<ActionEntry> { it.count }.thenByDescending { it.confidence }.thenByDescending { it.lastUsedMs })
                .take(MAX_ACTIONS_PER_APP)
            val trimmedPaths = paths
                .sortedWith(compareByDescending<NavEdge> { it.count }.thenByDescending { it.lastUsedMs })
                .take(MAX_PATHS_PER_APP)

            val resolvedName = if (existing != null && existing.appName == prettyPackageName(pkg) && appName != prettyPackageName(pkg)) {
                appName
            } else {
                existing?.appName ?: appName
            }
            val updatedEntry = AppEntry(
                packageName = pkg,
                appName = resolvedName,
                actions = trimmedActions,
                paths = trimmedPaths,
                lastUpdatedMs = now,
            )
            if (idx >= 0) list[idx] = updatedEntry else list += updatedEntry
            val sorted = list.sortedByDescending { it.lastUpdatedMs }.take(MAX_APPS)
            _apps.value = sorted
            saveToDisk(MemorySnapshot(sorted, _excluded.value))
        }
    }

    /** Tracks a failed lookup and auto-prunes stale entries once misses repeatedly outweigh hits. */
    fun recordMiss(pkg: String, label: String) {
        ensureLoaded()
        synchronized(lock) {
            val list = _apps.value.toMutableList()
            val idx = list.indexOfFirst { it.packageName == pkg }
            if (idx < 0) return
            val existing = list[idx]
            val updated = pruneOrMiss(existing.actions, label)
            if (updated == existing.actions) return
            list[idx] = existing.copy(actions = updated, lastUpdatedMs = System.currentTimeMillis())
            _apps.value = list
            saveToDisk(MemorySnapshot(list, _excluded.value))
        }
    }

    internal fun pruneOrMiss(actions: List<ActionEntry>, label: String): List<ActionEntry> {
        val clean = label.trim()
        val actIdx = actions.indexOfFirst { it.label.equals(clean, ignoreCase = true) }
        if (actIdx < 0) return actions
        val prev = actions[actIdx]
        val nextMisses = prev.misses + 1
        val next = actions.toMutableList()
        if (nextMisses >= STALE_MISS_THRESHOLD && nextMisses > prev.count) {
            next.removeAt(actIdx)
        } else {
            next[actIdx] = prev.copy(misses = nextMisses)
        }
        return next
    }

    /** Mid-call memory injection attached to open_app responses. */
    fun hintForPackage(pkg: String): JsonObject? {
        ensureLoaded()
        if (isExcluded(pkg)) return null
        val app = _apps.value.firstOrNull { it.packageName == pkg } ?: return null
        if (app.actions.isEmpty() && app.paths.isEmpty()) return null
        return buildJsonObject {
            put("app", app.appName)
            put("note", "Always trust the live screen snapshot first; memory_hint is secondary background context only.")
            put("known_controls", buildJsonArray {
                app.actions.take(20).forEach { a ->
                    val label = if (a.zone.isNotEmpty()) "${a.label}@${a.zone}" else a.label
                    add(JsonPrimitive("$label (${a.confidence}%)"))
                }
            })
            if (app.paths.isNotEmpty()) {
                put("known_paths", buildJsonArray {
                    app.paths.take(8).forEach { p ->
                        add(JsonPrimitive("${p.from} -> [${p.action}] -> ${p.to}"))
                    }
                })
            }
        }
    }

    fun forgetApp(packageName: String): Boolean {
        ensureLoaded()
        synchronized(lock) {
            val before = _apps.value
            val after = before.filterNot { it.packageName == packageName }
            if (after.size == before.size) return false
            _apps.value = after
            saveToDisk(MemorySnapshot(after, _excluded.value))
            return true
        }
    }

    fun clearAll() {
        ensureLoaded()
        synchronized(lock) {
            _apps.value = emptyList()
            lastScreenByPkg.clear()
            saveToDisk(MemorySnapshot(emptyList(), _excluded.value))
        }
    }

    /** Compact prompt hint injected into Kora's system instructions so repeat actions skip blind scanning. */
    fun summaryForPrompt(): String {
        ensureLoaded()
        val list = _apps.value.take(8)
        if (list.isEmpty()) return ""
        val lines = list.joinToString("\n") { app ->
            val labels = app.actions.take(18).joinToString(", ") { a ->
                if (a.zone.isNotEmpty()) "${a.label}@${a.zone}" else a.label
            }
            val paths = if (app.paths.isNotEmpty()) {
                " | paths: " + app.paths.take(4).joinToString("; ") { "${it.from}->${it.action}->${it.to}" }
            } else ""
            "- ${app.appName} (${app.packageName}): $labels$paths"
        }
        return "Learned app UI graph (label@zone & paths — verify against live screen, auto-heals on updates):\n$lines"
    }

    /** Parses Kora's compact screen snapshot lines into reusable (label, zone) control pairs. */
    internal fun extractControlsFromScreen(screen: String): List<Pair<String, String>> {
        val seen = linkedSetOf<String>()
        val result = mutableListOf<Pair<String, String>>()
        val lineRegex = Regex("""^#\d+\s+(button|image|switch|checkbox|toggle|tab):\s+"([^"]+)"(?:\s+\[[^\]]*])?\s+\(([^)]+)\)""")
        for (rawLine in screen.lineSequence()) {
            val m = lineRegex.find(rawLine.trim()) ?: continue
            val label = m.groupValues[2].trim()
            val zone = m.groupValues[3].trim()
            val lower = label.lowercase()
            if (label.isEmpty() || label.length > 40) continue
            if (lower in setOf("scrollable", "on", "off", "yes", "no", "true", "false") ||
                "notification" in lower || "suggestion" in lower || isSensitiveLabel(label)
            ) continue
            if (seen.add(lower)) {
                result += label to zone
            }
        }
        return result
    }

    /** Extracts a short, stable anchor label representing the current screen state. */
    internal fun extractScreenAnchor(screen: String): String? {
        val noise = setOf("back", "navigate up", "close", "more options", "on", "off", "scientific")
        val textHeaderRegex = Regex("""^#\d+\s+text:\s+"([^"]+)"(?:\s+\[[^\]]*])?\s+\((top-[^)]+)\)""")
        val anyTopRegex = Regex("""^#\d+\s+(?:text|button|tab):\s+"([^"]+)"(?:\s+\[[^\]]*])?\s+\((top-[^)]+)\)""")
        fun pick(regex: Regex): String? {
            for (rawLine in screen.lineSequence()) {
                val trimmed = rawLine.trim()
                if ("[input]" in trimmed) continue
                val m = regex.find(trimmed) ?: continue
                val label = m.groupValues[1].trim()
                val lower = label.lowercase()
                if (label.length in 2..32 && lower !in noise && "notification" !in lower && !isSensitiveLabel(label)) {
                    return label
                }
            }
            return null
        }
        return pick(textHeaderRegex) ?: pick(anyTopRegex)
    }

    internal fun encodeSnapshot(snapshot: MemorySnapshot): String = buildJsonObject {
        put("version", 2)
        put("excluded", buildJsonArray { snapshot.excluded.sorted().forEach { add(JsonPrimitive(it)) } })
        put("apps", buildJsonArray {
            snapshot.apps.forEach { app ->
                add(buildJsonObject {
                    put("packageName", app.packageName)
                    put("appName", app.appName)
                    put("lastUpdatedMs", app.lastUpdatedMs)
                    put("actions", buildJsonArray {
                        app.actions.forEach { a ->
                            add(buildJsonObject {
                                put("label", a.label)
                                put("count", a.count)
                                if (a.misses > 0) put("misses", a.misses)
                                put("lastUsedMs", a.lastUsedMs)
                                if (a.zone.isNotEmpty()) put("zone", a.zone)
                            })
                        }
                    })
                    if (app.paths.isNotEmpty()) {
                        put("paths", buildJsonArray {
                            app.paths.forEach { p ->
                                add(buildJsonObject {
                                    put("from", p.from)
                                    put("action", p.action)
                                    put("to", p.to)
                                    put("count", p.count)
                                    put("lastUsedMs", p.lastUsedMs)
                                })
                            }
                        })
                    }
                })
            }
        })
    }.toString()

    internal fun decodeSnapshot(raw: String): MemorySnapshot {
        val parsed = json.parseToJsonElement(raw)
        return when (parsed) {
            is JsonArray -> MemorySnapshot(apps = decodeAppArray(parsed), excluded = emptySet())
            is JsonObject -> {
                val appsArr = parsed["apps"] as? JsonArray ?: JsonArray(emptyList())
                val exArr = parsed["excluded"] as? JsonArray ?: JsonArray(emptyList())
                val excluded = exArr.mapNotNull { (it as? JsonPrimitive)?.content?.takeIf { s -> s.isNotBlank() } }.toSet()
                MemorySnapshot(apps = decodeAppArray(appsArr), excluded = excluded)
            }
            else -> MemorySnapshot()
        }
    }

    private fun decodeAppArray(arr: JsonArray): List<AppEntry> = arr.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val pkg = (obj["packageName"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val appName = (obj["appName"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: prettyPackageName(pkg)
        val updated = (obj["lastUpdatedMs"] as? JsonPrimitive)?.longOrNull ?: 0L
        val actionsArr = obj["actions"] as? JsonArray ?: JsonArray(emptyList())
        val actions = actionsArr.mapNotNull { aEl ->
            val aObj = aEl as? JsonObject ?: return@mapNotNull null
            val label = (aObj["label"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val count = (aObj["count"] as? JsonPrimitive)?.intOrNull ?: 0
            val misses = (aObj["misses"] as? JsonPrimitive)?.intOrNull ?: 0
            val lastUsed = (aObj["lastUsedMs"] as? JsonPrimitive)?.longOrNull ?: 0L
            val zone = (aObj["zone"] as? JsonPrimitive)?.content.orEmpty()
            ActionEntry(label = label, count = count, misses = misses, lastUsedMs = lastUsed, zone = zone)
        }
        val pathsArr = obj["paths"] as? JsonArray ?: JsonArray(emptyList())
        val paths = pathsArr.mapNotNull { pEl ->
            val pObj = pEl as? JsonObject ?: return@mapNotNull null
            val from = (pObj["from"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val action = (pObj["action"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val to = (pObj["to"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val count = (pObj["count"] as? JsonPrimitive)?.intOrNull ?: 1
            val lastUsed = (pObj["lastUsedMs"] as? JsonPrimitive)?.longOrNull ?: 0L
            NavEdge(from = from, action = action, to = to, count = count, lastUsedMs = lastUsed)
        }
        AppEntry(packageName = pkg, appName = appName, actions = actions, paths = paths, lastUpdatedMs = updated)
    }

    private fun isSensitiveLabel(label: String): Boolean {
        val lower = label.lowercase()
        return sensitiveLabelHints.any { Regex("""\b$it\b""").containsMatchIn(lower) }
    }

    private fun extractString(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }

    private fun extractPackageFromScreen(result: JsonObject): String? {
        val screen = extractString(result, "screen") ?: return null
        val match = Regex("^app:\\s*([^\\s(]+)").find(screen) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotEmpty() && it != "unknown" }
    }

    private fun prettyPackageName(pkg: String): String =
        pkg.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }

    private fun storeFile(): File = File(KoraApp.instance.filesDir, "app_memory.json")

    private fun loadFromDisk(): MemorySnapshot {
        val file = storeFile()
        if (!file.exists()) return MemorySnapshot()
        return runCatching { decodeSnapshot(file.readText()) }
            .onFailure { KoraLog.warn("memory", "Failed to load app_memory.json: ${it.message}") }
            .getOrDefault(MemorySnapshot())
    }

    private fun saveToDisk(snapshot: MemorySnapshot) {
        runCatching {
            val file = storeFile()
            val encoded = encodeSnapshot(snapshot)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(encoded)
            if (!tmp.renameTo(file)) {
                file.writeText(encoded)
                tmp.delete()
            }
        }.onFailure {
            KoraLog.warn("memory", "Failed to save app_memory.json: ${it.message}")
        }
    }

    private const val MAX_APPS = 200
    private const val MAX_ACTIONS_PER_APP = 200
    private const val MAX_PATHS_PER_APP = 100
    private const val STALE_MISS_THRESHOLD = 3
}
