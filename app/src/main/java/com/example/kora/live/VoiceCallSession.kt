package com.example.kora.live

import android.content.Context
import com.example.kora.core.KoraConfig
import com.example.kora.core.KoraLog
import com.example.kora.tools.KoraToolRegistry
import com.example.kora.tools.boolArg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class TranscriptEntry(
    val role: String, // "user", "agent", "tool"
    val text: String,
    val ts: Long = System.currentTimeMillis(),
    val thinking: String = "",
    val model: String = "",
)

enum class CallState { Idle, Connecting, Live, Error }

/** Singleton live session connecting Gemini Live, audio engine, and strict FIFO tool worker. */
object VoiceCallSession {
    private val _state = MutableStateFlow(CallState.Idle)
    val state: StateFlow<CallState> = _state.asStateFlow()

    private val _statusText = MutableStateFlow("Ready")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _transcript = MutableStateFlow<List<TranscriptEntry>>(emptyList())
    val transcript: StateFlow<List<TranscriptEntry>> = _transcript.asStateFlow()

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    private val _speaker = MutableStateFlow(true)
    val speaker: StateFlow<Boolean> = _speaker.asStateFlow()

    private val _autoEndTick = MutableStateFlow(0L)
    val autoEndTick: StateFlow<Long> = _autoEndTick.asStateFlow()

    private val _userSpeakingTick = MutableStateFlow(0L)
    val userSpeakingTick: StateFlow<Long> = _userSpeakingTick.asStateFlow()

    @Volatile
    var userAudioLevel = 0f
    @Volatile
    var agentAudioLevel = 0f

    private var scope: CoroutineScope? = null
    private var appContext: Context? = null

    fun isCallActive(): Boolean = _state.value == CallState.Live || _state.value == CallState.Connecting

    fun approvalContext(): Context? = appContext.takeIf { isCallActive() }

    fun speakApprovalPrompt(action: String) {
        if (!isCallActive()) return
        val userFriendlyAction = action
            .removePrefix("This action needs your approval: ")
            .removeSuffix(". Say allow or deny.")
            .trim()
        client?.sendText("[System Note: The tool action '$userFriendlyAction' requires user approval. Briefly ask the user in your natural conversational voice if they allow or approve this action. Do not read raw system text or shell commands verbatim.]")
    }

    private fun checkVoiceApprovalFromUtterance(rawText: String) {
        if (!com.example.kora.overlay.AgentHudOverlay.isApprovalPending()) return
        val lower = rawText.lowercase().trim()
        if (lower.isBlank()) return
        val allowKeywords = listOf(
            "allow", "approve", "yes", "yeah", "sure", "ok", "okay", "do it", "go ahead", "accept", "confirm", "proceed",
            "হ্যাঁ", "অনুমতি", "দাও", "করো", "করুন", "ঠিক আছে", "আচ্ছা", "চালাও", "মঞ্জুর", "কর"
        )
        val denyKeywords = listOf(
            "deny", "reject", "no", "don't", "stop", "cancel", "refuse", "never",
            "না", "দিয়ো না", "দেবেন না", "কোরো না", "করবে না", "বাতিল", "থামো"
        )
        if (allowKeywords.any { lower.contains(it) }) {
            KoraLog.warn("live", "Resolved voice approval: ALLOWED (matched from '$lower')")
            com.example.kora.overlay.AgentHudOverlay.resolveVoiceApproval(true)
        } else if (denyKeywords.any { lower.contains(it) }) {
            KoraLog.warn("live", "Resolved voice approval: DENIED (matched from '$lower')")
            com.example.kora.overlay.AgentHudOverlay.resolveVoiceApproval(false)
        }
    }
    private var client: GeminiLiveClient? = null
    private var audio: VoiceAudioEngine? = null
    private var toolQueue: Channel<suspend () -> Unit>? = null

    @Volatile
    private var toolEpoch = 0L
    @Volatile
    private var sessionToken = 0L
    @Volatile
    private var pendingEndCall = false
    @Volatile
    private var lastAudioChunkAt = 0L
    @Volatile
    private var lastActivityAt = 0L
    @Volatile
    private var userEverSpoke = false
    @Volatile
    private var activeTools = 0
    @Volatile
    private var turnToolStarted = false
    @Volatile
    private var turnToolFailed = false
    private val preRollLock = Any()
    private val preRollChunks = ArrayDeque<String>()
    @Volatile
    private var liveReady = false
    private const val MAX_PRE_ROLL_CHUNKS = 125 // ~5s @ 40ms/chunk

    private val userBuf = StringBuilder()
    private val agentBuf = StringBuilder()
    @Volatile
    private var lastAgentNorm = ""
    @Volatile
    private var lastAgentAtMs = 0L
    @Volatile
    private var suppressDupAudio = false
    @Volatile
    private var agentAnsweredTurn = false

    @Synchronized
    fun reconnect(context: Context, config: KoraConfig) {
        if (!config.isReady) return
        val wasActive = _state.value == CallState.Live || _state.value == CallState.Connecting
        if (!wasActive) return
        sessionToken++
        stopInternal()
        _state.value = CallState.Idle
        start(context, config, preserveTranscript = true)
    }

    @Synchronized
    fun start(context: Context, config: KoraConfig, preserveTranscript: Boolean = false) {
        if (_state.value == CallState.Connecting || _state.value == CallState.Live) return
        if (!config.isReady) {
            _statusText.value = "Add Gemini API key in Settings"
            _state.value = CallState.Error
            return
        }
        stop()
        val myToken = ++sessionToken
        // Always hydrate MCP tools, personal memory & executor settings regardless of entry path
        // (Default Assistant swipe, Wake Word cold-start, or MainActivity).
        val app = context.applicationContext
        com.example.kora.core.ExecutorProviderSettings.ensureLoaded(app)
        com.example.kora.core.PersonalMemory.ensureLoaded(app)
        com.example.kora.mcp.McpClientManager.ensureLoaded(app)

        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        appContext = context.applicationContext
        val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
        toolQueue = queue
        s.launch {
            // Strict FIFO worker prevents overlapping Android gesture cancellation.
            for (job in queue) {
                runCatching { job() }.onFailure { KoraLog.warn("queue", it.message.orEmpty()) }
            }
        }

        if (!preserveTranscript) {
            _transcript.value = emptyList()
        }
        pendingEndCall = false
        lastAudioChunkAt = 0L
        lastAgentNorm = ""
        lastAgentAtMs = 0L
        suppressDupAudio = false
        agentAnsweredTurn = false
        lastActivityAt = android.os.SystemClock.uptimeMillis()
        userEverSpoke = false
        activeTools = 0
        liveReady = false
        synchronized(preRollLock) { preRollChunks.clear() }
        _autoEndTick.value = 0L
        _state.value = CallState.Connecting
        _statusText.value = "Connecting to Gemini Live..."

        val eng = VoiceAudioEngine(context) { b64 ->
            if (sessionToken != myToken) return@VoiceAudioEngine
            if (liveReady) {
                client?.sendAudio(b64)
            } else {
                synchronized(preRollLock) {
                    if (liveReady) {
                        client?.sendAudio(b64)
                    } else {
                        if (preRollChunks.size >= MAX_PRE_ROLL_CHUNKS) preRollChunks.removeFirst()
                        preRollChunks.addLast(b64)
                    }
                }
            }
        }.also { it.muted = _muted.value }
        audio = eng

        val cli = GeminiLiveClient(
            onEvent = { ev ->
                if (sessionToken != myToken) return@GeminiLiveClient
                handleEvent(ev, s, eng, queue)
            },
            onClosed = { reason ->
                if (sessionToken != myToken) return@GeminiLiveClient
                if (_state.value != CallState.Idle) {
                    val wasActive = _state.value == CallState.Live || _state.value == CallState.Connecting
                    stopInternal()
                    com.example.kora.overlay.KoraOrbOverlay.hide()
                    appContext?.let { VoiceCallService.stopService(it) }
                    _statusText.value = reason ?: "Disconnected"
                    _state.value = if (reason != null) CallState.Error else CallState.Idle
                    if (wasActive && reason == null) {
                        appContext?.let { com.example.kora.core.KoraSounds.play(it, com.example.kora.core.KoraCue.Dismiss) }
                    }
                    if (reason != null) {
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            if (sessionToken == myToken && _state.value == CallState.Error) {
                                _state.value = CallState.Idle
                            }
                        }, 1500L)
                    }
                }
            },
        )
        client = cli
        cli.connect(config)
        VoiceCallService.startService(context)
        // Start capturing immediately in parallel with WebSocket connect so speech right after
        // the wake word is buffered instead of lost while waiting for SetupComplete.
        s.launch(Dispatchers.IO) {
            if (sessionToken == myToken && _state.value != CallState.Idle) {
                eng.start(s)
            }
        }
    }

    private fun handleEvent(
        ev: LiveServerEvent,
        s: CoroutineScope,
        eng: VoiceAudioEngine,
        queue: Channel<suspend () -> Unit>,
    ) {
        when (ev) {
            LiveServerEvent.SetupComplete -> {
                _state.value = CallState.Live
                _statusText.value = "Listening..."
                lastActivityAt = android.os.SystemClock.uptimeMillis()
                appContext?.let { com.example.kora.core.KoraSounds.play(it, com.example.kora.core.KoraCue.Listen) }
                val buffered = synchronized(preRollLock) {
                    liveReady = true
                    preRollChunks.toList().also { preRollChunks.clear() }
                }
                if (buffered.isNotEmpty()) {
                    KoraLog.warn("live", "Flushed ${buffered.size} pre-roll audio chunks on SetupComplete")
                    buffered.forEach { client?.sendAudio(it) }
                }
                // Smart Siri-like idle auto-close: 14s if nobody spoke after wake, 35s after a conversation.
                // NEVER closes while a tool/task is running or agent audio is still playing.
                s.launch {
                    while (_state.value == CallState.Live) {
                        kotlinx.coroutines.delay(1_000L)
                        if (activeTools > 0 || pendingEndCall) continue
                        val now = android.os.SystemClock.uptimeMillis()
                        val lastAny = maxOf(lastActivityAt, lastAudioChunkAt)
                        val idleLimitMs = if (userEverSpoke) 35_000L else 14_000L
                        if (now - lastAny >= idleLimitMs) {
                            KoraLog.warn("live", "Auto-closing idle session (userSpoke=$userEverSpoke, idleMs=${now - lastAny})")
                            _autoEndTick.value = System.currentTimeMillis()
                            stop()
                            break
                        }
                    }
                }
            }
            is LiveServerEvent.AudioChunk -> {
                if (suppressDupAudio || (agentAnsweredTurn && activeTools == 0 && !pendingEndCall)) return
                val now = android.os.SystemClock.uptimeMillis()
                lastAudioChunkAt = now
                lastActivityAt = now
                _statusText.value = "Speaking..."
                eng.playPcm24kBase64(ev.base64Pcm24k)
            }
            is LiveServerEvent.UserTranscript -> {
                suppressDupAudio = false
                agentAnsweredTurn = false
                lastActivityAt = android.os.SystemClock.uptimeMillis()
                userEverSpoke = true
                _userSpeakingTick.value = System.currentTimeMillis()
                flushBuffer(agentBuf, "agent")
                userBuf.append(ev.text)
                checkVoiceApprovalFromUtterance(userBuf.toString())
            }
            is LiveServerEvent.AgentTranscript -> {
                val now = android.os.SystemClock.uptimeMillis()
                lastActivityAt = now
                val userUtterance = userBuf.toString().trim()
                flushBuffer(userBuf, "user")
                if (userUtterance.isNotEmpty() && !pendingEndCall) {
                    val ctx = appContext
                    if (ctx != null) {
                        s.launch {
                            if (!pendingEndCall && com.example.kora.accessibility.Decision2Client.shouldEndCall(ctx, userUtterance)) {
                                pendingEndCall = true
                            }
                        }
                    }
                }
                agentBuf.append(ev.text)
                // Suppress unprompted 2nd/3rd agent monologues (exact OR paraphrased) when no new user speech or tool occurred.
                if (!suppressDupAudio && agentAnsweredTurn && activeTools == 0 && !pendingEndCall) {
                    suppressDupAudio = true
                    eng.interruptPlayback()
                    KoraLog.warn("live", "Suppressed extra unprompted agent turn")
                } else if (!suppressDupAudio && lastAgentNorm.length >= 16 && (now - lastAgentAtMs) < 12_000L) {
                    val curNorm = agentBuf.toString().trim().replace(Regex("\\s+"), " ")
                    val cmpLen = minOf(curNorm.length, lastAgentNorm.length, 24)
                    if (cmpLen >= 16 && curNorm.regionMatches(0, lastAgentNorm, 0, cmpLen, ignoreCase = true)) {
                        suppressDupAudio = true
                        eng.interruptPlayback()
                        KoraLog.warn("live", "Suppressed duplicate agent reply")
                    }
                }
            }
            is LiveServerEvent.Interrupted -> {
                eng.interruptPlayback()
                suppressDupAudio = false
                agentAnsweredTurn = false
                // Drop queued unstarted tool calls when the user interrupts / cancels.
                toolEpoch++
                flushBuffer(agentBuf, "agent")
                _statusText.value = "Listening..."
            }
            LiveServerEvent.TurnComplete -> {
                val spokenDecision = userBuf.toString().trim()
                checkVoiceApprovalFromUtterance(spokenDecision)
                flushBuffer(userBuf, "user")
                val finishedAgent = agentBuf.toString().trim().replace(Regex("\\s+"), " ")
                if (!suppressDupAudio && finishedAgent.isNotEmpty()) {
                    agentAnsweredTurn = true
                }
                if (!suppressDupAudio && finishedAgent.length >= 16) {
                    lastAgentNorm = finishedAgent
                    lastAgentAtMs = android.os.SystemClock.uptimeMillis()
                }
                if (suppressDupAudio) {
                    agentBuf.setLength(0)
                    suppressDupAudio = false
                } else {
                    flushBuffer(agentBuf, "agent")
                }
                if (turnToolStarted && activeTools == 0) {
                    appContext?.let {
                        com.example.kora.core.KoraSounds.play(
                            it,
                            if (turnToolFailed) com.example.kora.core.KoraCue.Warning else com.example.kora.core.KoraCue.Done,
                        )
                    }
                    turnToolStarted = false
                    turnToolFailed = false
                }
                if (pendingEndCall) {
                    pendingEndCall = false
                    _statusText.value = "Ending call..."
                    // Wait until audio streaming stays completely quiet for 1.5s (max 6s) so goodbye never cuts off.
                    s.launch {
                        val started = android.os.SystemClock.uptimeMillis()
                        if (lastAudioChunkAt < started - 100L) {
                            // Brief grace period in case goodbye audio starts right after tool turnComplete.
                            kotlinx.coroutines.delay(900L)
                        }
                        while (android.os.SystemClock.uptimeMillis() - started < 6_000L) {
                            val quietMs = android.os.SystemClock.uptimeMillis() - lastAudioChunkAt
                            if (quietMs >= 1_500L) break
                            kotlinx.coroutines.delay(120L)
                        }
                        _autoEndTick.value = System.currentTimeMillis()
                        stop()
                    }
                } else {
                    _statusText.value = "Listening..."
                }
            }
            is LiveServerEvent.ToolCalls -> {
                agentAnsweredTurn = false
                suppressDupAudio = false
                val epoch = toolEpoch
                val calls = ev.calls
                // Batch all calls from the same Gemini turn into ONE toolResponse frame so the model replies once instead of N times.
                queue.trySend {
                    val hasRealTools = calls.any { it.name != "end_call" }
                    if (hasRealTools && toolEpoch == epoch && !turnToolStarted) {
                        turnToolStarted = true
                        turnToolFailed = false
                        appContext?.let { com.example.kora.core.KoraSounds.play(it, com.example.kora.core.KoraCue.Task) }
                    }
                    val batchedResponses = mutableListOf<Triple<String?, String, kotlinx.serialization.json.JsonObject>>()
                    val batchedImages = mutableListOf<String>()
                    for (call in calls) {
                        if (toolEpoch != epoch) {
                            batchedResponses.add(
                                Triple(
                                    call.id,
                                    call.name,
                                    kotlinx.serialization.json.buildJsonObject {
                                        put("ok", kotlinx.serialization.json.JsonPrimitive(false))
                                        put("cancelled", kotlinx.serialization.json.JsonPrimitive(true))
                                    },
                                ),
                            )
                            continue
                        }
                        if (call.name == "end_call") {
                            pendingEndCall = true
                        }
                        activeTools++
                        lastActivityAt = android.os.SystemClock.uptimeMillis()
                        _statusText.value = "Running ${call.name}..."
                        addTranscript("tool", "${call.name}(${call.args})")
                        val outcome = try {
                            KoraToolRegistry.execute(
                                call.name,
                                call.args,
                                call.args.boolArg("user_authorized") == true,
                            )
                        } finally {
                            activeTools = (activeTools - 1).coerceAtLeast(0)
                            // Allow Gemini Live to speak the real result after a tool finishes even if it said "working on it" earlier.
                            agentAnsweredTurn = false
                            suppressDupAudio = false
                            lastActivityAt = android.os.SystemClock.uptimeMillis()
                        }
                        if (call.name != "end_call" && outcome.response["ok"]?.toString() != "true") {
                            turnToolFailed = true
                        }
                        outcome.imageBase64Jpeg?.let { b64 -> batchedImages.add(b64) }
                        batchedResponses.add(Triple(call.id, call.name, outcome.response))
                    }
                    // Send only the latest screenshot (if any) once right before the single batched toolResponse.
                    if (toolEpoch == epoch) {
                        batchedImages.lastOrNull()?.let { b64 -> client?.sendImage(b64) }
                    }
                    client?.sendToolResponses(batchedResponses)
                    _statusText.value = "Listening..."
                }
            }
            is LiveServerEvent.Error -> {
                _statusText.value = ev.message
                _state.value = CallState.Error
                appContext?.let { com.example.kora.core.KoraSounds.play(it, com.example.kora.core.KoraCue.Warning) }
                KoraLog.warn("live", ev.message)
            }
        }
    }

    fun sendText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        // Reset turn guards so Gemini's reply to a typed message is never suppressed.
        suppressDupAudio = false
        agentAnsweredTurn = false
        userEverSpoke = true
        lastActivityAt = android.os.SystemClock.uptimeMillis()
        _statusText.value = "Thinking..."
        addTranscript("user", clean)
        KoraLog.transcript("user", clean)
        client?.sendText(clean)
    }

    fun toggleMute() {
        val next = !_muted.value
        _muted.value = next
        audio?.muted = next
    }

    fun toggleSpeaker() {
        val next = !_speaker.value
        _speaker.value = next
        audio?.setSpeaker(next)
    }

    fun stop(context: Context? = null) {
        val wasActive = _state.value == CallState.Live || _state.value == CallState.Connecting
        sessionToken++
        stopInternal()
        com.example.kora.overlay.KoraOrbOverlay.hide()
        (context ?: appContext)?.let { VoiceCallService.stopService(it) }
        _statusText.value = "Ready"
        _state.value = CallState.Idle
        if (wasActive) {
            (context ?: appContext)?.let { com.example.kora.core.KoraSounds.play(it, com.example.kora.core.KoraCue.Dismiss) }
        }
    }

    private fun stopInternal() {
        userAudioLevel = 0f
        agentAudioLevel = 0f
        turnToolStarted = false
        turnToolFailed = false
        liveReady = false
        synchronized(preRollLock) { preRollChunks.clear() }
        flushBuffer(userBuf, "user")
        flushBuffer(agentBuf, "agent")
        toolQueue?.close()
        toolQueue = null
        audio?.stop()
        audio = null
        client?.close()
        client = null
        scope?.cancel()
        scope = null
    }

    private fun flushBuffer(buf: StringBuilder, role: String) {
        val text = buf.toString().trim()
        if (text.isEmpty()) return
        buf.clear()
        addTranscript(role, text)
        KoraLog.transcript(role, text)
        if (role == "agent") {
            val lastUser = _transcript.value.lastOrNull { it.role == "user" }?.text.orEmpty()
            appContext?.let { ctx ->
                com.example.kora.core.PersonalMemory.extractFromTurnAsync(ctx, lastUser, text)
            }
        }
    }

    private fun addTranscript(role: String, text: String) {
        val next = (_transcript.value + TranscriptEntry(role, text)).takeLast(80)
        _transcript.value = next
    }
}
