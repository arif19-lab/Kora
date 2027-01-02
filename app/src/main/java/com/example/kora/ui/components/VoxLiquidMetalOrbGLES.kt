package com.example.kora.ui.components

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.util.Log
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.kora.ui.theme.KoraTheme
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Voice animation driver mode for [VoxLiquidMetalOrbTest].
 *
 * - [IDLE]: Built-in dramatic duel ("juddho") choreography inside the lower plasma core while the
 *   top wing glides smoothly in a continuous, zero-pause slow-motion rounded U-wave flushed right
 *   against the top/left/right orb border.
 * - [USER]: Built-in demo simulating the user speaking (strong bottom lava surge + noticeable top agent pull).
 * - [AGENT]: Built-in demo simulating the AI agent speaking (strong top lava pour + central wing swell + subtle bottom pull).
 * - [BOTH]: Built-in demo alternating push-pull seesaw waves and close magnetic dual surges with bijli arcs.
 * - [LIVE]: Production mode driven strictly by real-time [userAudioLevel] and [agentAudioLevel] (`0f..1f`).
 */
enum class OrbVoiceMode {
    IDLE,
    USER,
    AGENT,
    BOTH,
    LIVE,
}

/**
 * Real-time color theme presets for [VoxLiquidMetalOrbTest].
 * Morphs smoothly on the GL thread without recompiling shaders.
 */
enum class OrbColorTheme(
    val label: String,
    val split: Boolean = false,
    val prism: Boolean = false,
    val ink: FloatArray,
    val core: FloatArray,
    val mid: FloatArray,
    val accent: FloatArray,
    val ice: FloatArray,
    val inkAlt: FloatArray = ink,
    val coreAlt: FloatArray = core,
    val midAlt: FloatArray = mid,
    val accentAlt: FloatArray = accent,
    val iceAlt: FloatArray = ice,
) {
    SAPPHIRE(
        label = "Sapphire Blue",
        ink = floatArrayOf(0.004f, 0.022f, 0.105f),
        core = floatArrayOf(0.012f, 0.036f, 0.140f),
        mid = floatArrayOf(0.035f, 0.240f, 0.780f),
        accent = floatArrayOf(0.110f, 0.660f, 1.000f),
        ice = floatArrayOf(0.840f, 0.960f, 1.000f),
    ),
    RUBY(
        label = "Ruby Red",
        ink = floatArrayOf(0.065f, 0.004f, 0.012f),
        core = floatArrayOf(0.095f, 0.006f, 0.018f),
        mid = floatArrayOf(0.560f, 0.024f, 0.072f),
        accent = floatArrayOf(0.980f, 0.180f, 0.210f),
        ice = floatArrayOf(1.000f, 0.880f, 0.890f),
    ),
    EMERALD(
        label = "Emerald Jade",
        ink = floatArrayOf(0.004f, 0.055f, 0.038f),
        core = floatArrayOf(0.008f, 0.085f, 0.056f),
        mid = floatArrayOf(0.028f, 0.440f, 0.280f),
        accent = floatArrayOf(0.120f, 0.920f, 0.580f),
        ice = floatArrayOf(0.860f, 1.000f, 0.940f),
    ),
    AMETHYST(
        label = "Amethyst Violet",
        ink = floatArrayOf(0.038f, 0.006f, 0.075f),
        core = floatArrayOf(0.062f, 0.012f, 0.125f),
        mid = floatArrayOf(0.380f, 0.080f, 0.720f),
        accent = floatArrayOf(0.760f, 0.280f, 1.000f),
        ice = floatArrayOf(0.960f, 0.880f, 1.000f),
    ),
    SOLAR(
        label = "Solar Gold",
        ink = floatArrayOf(0.055f, 0.018f, 0.004f),
        core = floatArrayOf(0.095f, 0.032f, 0.008f),
        mid = floatArrayOf(0.620f, 0.280f, 0.024f),
        accent = floatArrayOf(1.000f, 0.680f, 0.140f),
        ice = floatArrayOf(1.000f, 0.950f, 0.800f),
    ),
    CHROME(
        label = "Chrome Ice",
        ink = floatArrayOf(0.018f, 0.022f, 0.030f),
        core = floatArrayOf(0.045f, 0.052f, 0.068f),
        mid = floatArrayOf(0.280f, 0.310f, 0.360f),
        accent = floatArrayOf(0.660f, 0.710f, 0.780f),
        ice = floatArrayOf(0.950f, 0.970f, 1.000f),
    ),
    SPLIT(
        label = "Dual Split",
        split = true,
        ink = floatArrayOf(0.004f, 0.022f, 0.105f),
        core = floatArrayOf(0.012f, 0.036f, 0.140f),
        mid = floatArrayOf(0.035f, 0.240f, 0.780f),
        accent = floatArrayOf(0.110f, 0.660f, 1.000f),
        ice = floatArrayOf(0.840f, 0.960f, 1.000f),
        inkAlt = floatArrayOf(0.065f, 0.004f, 0.012f),
        coreAlt = floatArrayOf(0.095f, 0.006f, 0.018f),
        midAlt = floatArrayOf(0.560f, 0.024f, 0.072f),
        accentAlt = floatArrayOf(0.980f, 0.180f, 0.210f),
        iceAlt = floatArrayOf(1.000f, 0.880f, 0.890f),
    ),
    PRISM(
        label = "Prism Aurora",
        prism = true,
        ink = floatArrayOf(0.004f, 0.022f, 0.105f),
        core = floatArrayOf(0.012f, 0.036f, 0.140f),
        mid = floatArrayOf(0.035f, 0.240f, 0.780f),
        accent = floatArrayOf(0.110f, 0.660f, 1.000f),
        ice = floatArrayOf(0.840f, 0.960f, 1.000f),
    ),
}

/** SharedPreferences manager for Orb Color Theme persistence */
object OrbThemePrefs {
    private const val PREF = "kora_orb_prefs"
    private const val KEY_THEME = "orb_color_theme"
    private const val KEY_AUTO = "orb_auto_color_cycle"

    fun loadTheme(context: Context): OrbColorTheme {
        val name = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_THEME, OrbColorTheme.RUBY.name)
        return OrbColorTheme.entries.firstOrNull { it.name == name } ?: OrbColorTheme.RUBY
    }

    fun saveTheme(context: Context, theme: OrbColorTheme) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, theme.name)
            .putBoolean(KEY_AUTO, false)
            .apply()
    }

    fun loadAutoCycle(context: Context): Boolean =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO, false)

    fun saveAutoCycle(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO, enabled)
            .apply()
    }
}

/**
 * Single-Codebase 3D Aether Liquid-Pearl Glass Orb (OpenGL ES 2.0 + TextureView, API 21+ to latest).
 * 100% synced with the approved latest web reference: `src/components/LiquidMetalOrbTest.tsx`.
 *
 * ## HANDOVER GUIDE FOR ANDROID AGENT (Read This First!)
 * 1. **What to Replace:**
 *    - Replace the existing `VoxLiquidMetalOrbGLES.kt` in `com.example.kora.ui.components` with this file.
 *    - Public signature is backward-compatible (`colorTheme` defaults to [OrbColorTheme.RUBY]).
 *    - To expose theme selection in your Settings screen, persist `OrbColorTheme.name` in
 *      SharedPreferences/DataStore and pass `colorTheme = selectedTheme` into [VoxLiquidMetalOrbTest].
 * 2. **Any Screen / Any Size / Any Background Rules:**
 *    - **Transparency:** Renders premultiplied RGBA8888 into a non-opaque `TextureView` (`isOpaque = false`,
 *      `glClearColor(0f, 0f, 0f, 0f)`). Everything outside `r = 1.0` is 100% transparent — works identically
 *      on pure white, pure black, gradients, wallpapers, light mode, or dark mode.
 *    - **Full-Size Responsive Fit:** Uses `orbR = min(uResolution.x, uResolution.y) * 0.485` (NOT the web
 *      half-size `0.5x` preview), so the orb fills its `orbSize` dp cleanly on every screen & density.
 *    - **Mobile GPU Optimizations Preserved:** `BUFFER_SCALE = 0.70f`, analytic unit sphere (zero 48-step
 *      raymarch), 2-octave rotated `fbm2D`, fast 2-tap Snell dispersion, and strictly GLSL ES 1.00 safe math
 *      (`safePow`, zero `radians()`, zero variable redefinitions) for Adreno, Mali, PowerVR, and emulators.
 * 3. **Drop-in Live Usage (Production):**
 *    ```kotlin
 *    VoxLiquidMetalOrbTest(
 *        orbSize = 260.dp,
 *        voiceMode = OrbVoiceMode.LIVE,
 *        colorTheme = selectedTheme,            // OrbColorTheme.RUBY / SAPPHIRE / SPLIT / PRISM / etc.
 *        userAudioLevel = micRmsNormalized,     // 0f..1f (pass 0f when muted/silent)
 *        agentAudioLevel = ttsRmsNormalized,    // 0f..1f (pass 0f when agent silent)
 *        lightningStrength = 1.0f,              // 0f..1.8f overall lava + bijli intensity
 *    )
 *    ```
 *    - In [OrbVoiceMode.LIVE], mic noise floor (`0.075f` user / `0.050f` agent) + `140ms` sustained speech
 *      debounce prevent false noise pops from interrupting the slow-motion IDLE wing wave.
 * 4. **Complete Approved Visual Stack (Latest Aether Liquid-Pearl Edition):**
 *    - **8 Live Smooth-Morphing Color Themes:** Sapphire Blue, Ruby Red (default), Emerald Jade, Amethyst Violet,
 *      Solar Gold, Chrome Ice, Dual Split (left blue ↔ right red), and Prism Aurora (4-side swirling blend).
 *    - **Landmark A (Top Hinged Eagle Wing):** Balanced shallow meniscus in IDLE (`idleFullDrop = 0.44`,
 *      `wingCurveK = -0.18`), flush border fit (`uIdleBorderFit`), own center dip on Agent speech with
 *      luminous `tipCoreGlow` (no separate hanging top dome), 6.8s wing-spread, and 3 satin feather fans.
 *    - **Bottom Curved Translucent Smoked-Glass Lava:** The exact same bottom flames rise smoothly upward
 *      during IDLE wave and recede cleanly back down (zero extra overlay domes).
 *    - **Landmark B (Small Fixed-Span Flapping Eagle Wing):** Replaced torus halo circle with a miniature
 *      eagle wing (`bwHalfSpan = 0.49`) that flaps vertically from shoulder pivots with 3 satin feathers.
 *    - **Landmark E (Bottom Magnetic Dome + Bold 3-Strand Bijli Arc):** Connects directly from the enlarged,
 *      high-contrast 3D pearl ball's top pole into the top wing's live dipping center tip.
 */
@Composable
fun VoxLiquidMetalOrbTest(
    modifier: Modifier = Modifier,
    orbSize: Dp = 260.dp,
    isPlaying: Boolean = true,
    speed: Float = 1.0f,
    funnelDepth: Float = 1.0f,
    rippleStrength: Float = 1.0f,
    chromatic: Float = 1.0f,
    chromeMix: Float = 0.35f,
    horizonContrast: Float = 1.0f,
    cameraTiltDeg: Float = 0.0f,
    audioLevel: Float = 0.0f,
    userAudioLevel: Float = 0.0f,
    agentAudioLevel: Float = 0.0f,
    voiceMode: OrbVoiceMode = OrbVoiceMode.LIVE,
    colorTheme: OrbColorTheme = OrbColorTheme.RUBY,
    autoColorCycle: Boolean = false,
    autoColorIntervalSec: Float = 6.0f,
    lightningStrength: Float = 1.0f,
    manualPhase: Float = 0.0f,
    overrideProgress: Float? = null,
) {
    val isPreview = LocalInspectionMode.current

    if (isPreview) {
        PreviewPlaceholderOrb(modifier = modifier, orbSize = orbSize, colorTheme = colorTheme)
        return
    }

    val params = remember { OrbGlParams() }

    // Push latest Compose parameters to the GL render thread without recreating the TextureView
    params.isPlaying = isPlaying
    params.speed = speed
    params.funnelDepth = funnelDepth
    params.rippleStrength = rippleStrength
    params.chromatic = chromatic
    params.chromeMix = chromeMix
    params.horizonContrast = horizonContrast
    params.cameraTiltDeg = cameraTiltDeg
    params.audioLevel = audioLevel.coerceIn(0f, 1.5f)
    params.userAudioLevel = userAudioLevel.coerceIn(0f, 1.25f)
    params.agentAudioLevel = agentAudioLevel.coerceIn(0f, 1.25f)
    params.voiceMode = voiceMode
    params.colorTheme = colorTheme
    params.autoColorCycle = autoColorCycle
    params.autoColorIntervalSec = autoColorIntervalSec
    params.lightningStrength = lightningStrength.coerceIn(0f, 1.8f)
    params.manualPhase = manualPhase.coerceIn(0f, 0.9999f)
    params.overrideProgress = overrideProgress?.coerceIn(0f, 0.9999f)
    params.markDirty()

    val viewRef = remember { arrayOfNulls<OrbTextureView>(1) }

    DisposableEffect(Unit) {
        onDispose {
            viewRef[0]?.releaseRenderer()
            viewRef[0] = null
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            modifier = Modifier.size(orbSize),
            factory = { context ->
                OrbTextureView(context, params).also { viewRef[0] = it }
            },
            update = { view ->
                view.notifyParamsUpdated()
            },
        )
    }
}

internal class OrbGlParams {
    @Volatile var isPlaying: Boolean = true
    @Volatile var speed: Float = 1.0f
    @Volatile var funnelDepth: Float = 1.0f
    @Volatile var rippleStrength: Float = 1.0f
    @Volatile var chromatic: Float = 1.0f
    @Volatile var chromeMix: Float = 0.35f
    @Volatile var horizonContrast: Float = 1.0f
    @Volatile var cameraTiltDeg: Float = 0.0f
    @Volatile var audioLevel: Float = 0.0f
    @Volatile var userAudioLevel: Float = 0.0f
    @Volatile var agentAudioLevel: Float = 0.0f
    @Volatile var voiceMode: OrbVoiceMode = OrbVoiceMode.LIVE
    @Volatile var colorTheme: OrbColorTheme = OrbColorTheme.RUBY
    @Volatile var autoColorCycle: Boolean = false
    @Volatile var autoColorIntervalSec: Float = 6.0f
    @Volatile var lightningStrength: Float = 1.0f
    @Volatile var manualPhase: Float = 0.0f
    @Volatile var overrideProgress: Float? = null
    @Volatile var dirty: Boolean = true

    fun markDirty() {
        dirty = true
    }
}

internal class OrbTextureView(
    context: Context,
    private val params: OrbGlParams,
) : TextureView(context), TextureView.SurfaceTextureListener {

    private var renderThread: OrbRenderThread? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun notifyParamsUpdated() {
        renderThread?.wakeUp()
    }

    fun releaseRenderer() {
        val thread = renderThread
        renderThread = null
        thread?.stopAndJoin()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        releaseRenderer()
        val bw = (width * BUFFER_SCALE).toInt().coerceAtLeast(1)
        val bh = (height * BUFFER_SCALE).toInt().coerceAtLeast(1)
        surface.setDefaultBufferSize(bw, bh)
        renderThread = OrbRenderThread(surface, bw, bh, params).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        val bw = (width * BUFFER_SCALE).toInt().coerceAtLeast(1)
        val bh = (height * BUFFER_SCALE).toInt().coerceAtLeast(1)
        surface.setDefaultBufferSize(bw, bh)
        renderThread?.updateSize(bw, bh)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        releaseRenderer()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    companion object {
        // Render at 0.7x resolution for ~50% fewer GPU fragments while keeping silky liquid edges.
        private const val BUFFER_SCALE = 0.70f
    }
}

private class OrbRenderThread(
    private val surfaceTexture: SurfaceTexture,
    initialWidth: Int,
    initialHeight: Int,
    private val params: OrbGlParams,
) : Thread("VoxOrbGLES") {

    private val lock = Object()

    @Volatile private var running = true
    @Volatile private var surfaceWidth = initialWidth.coerceAtLeast(1)
    @Volatile private var surfaceHeight = initialHeight.coerceAtLeast(1)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var programId: Int = 0
    private var vertexBuffer: FloatBuffer? = null

    private var uResolutionLoc = -1
    private var uPhaseLoc = -1
    private var uFunnelDepthLoc = -1
    private var uRippleStrengthLoc = -1
    private var uChromaticLoc = -1
    private var uChromeMixLoc = -1
    private var uHorizonContrastLoc = -1
    private var uCameraTiltLoc = -1
    private var uAudioLoc = -1
    private var uTimeLoc = -1
    private var uUserVoiceLoc = -1
    private var uAgentVoiceLoc = -1
    private var uLightningStrengthLoc = -1
    private var uIdleWingGrowLoc = -1
    private var uAgentSwellLoc = -1
    private var uIdleBorderFitLoc = -1
    private var uSplitMixLoc = -1
    private var uPrismMixLoc = -1
    private var uInkLoc = -1
    private var uColCoreLoc = -1
    private var uColMidLoc = -1
    private var uColAccentLoc = -1
    private var uColIceLoc = -1
    private var uInkAltLoc = -1
    private var uAltCoreLoc = -1
    private var uAltMidLoc = -1
    private var uAltAccentLoc = -1
    private var uAltIceLoc = -1
    private var uShedProgressLoc = -1
    private var uShedDirLoc = -1
    private var uFromSplitLoc = -1
    private var uFromPrismLoc = -1
    private var uFromInkLoc = -1
    private var uFromCoreLoc = -1
    private var uFromMidLoc = -1
    private var uFromAccentLoc = -1
    private var uFromIceLoc = -1
    private var uFromInkAltLoc = -1
    private var uFromCoreAltLoc = -1
    private var uFromMidAltLoc = -1
    private var uFromAccentAltLoc = -1
    private var uFromIceAltLoc = -1
    private var aPositionLoc = -1

    fun updateSize(width: Int, height: Int) {
        surfaceWidth = width.coerceAtLeast(1)
        surfaceHeight = height.coerceAtLeast(1)
        params.markDirty()
        wakeUp()
    }

    fun wakeUp() {
        synchronized(lock) {
            lock.notifyAll()
        }
    }

    fun stopAndJoin() {
        running = false
        wakeUp()
        try {
            join(1000L)
        } catch (_: InterruptedException) {
            currentThread().interrupt()
        }
    }

    override fun run() {
        if (!initEgl()) {
            releaseEgl()
            return
        }
        if (!initGl()) {
            releaseGl()
            releaseEgl()
            return
        }

        var phase = params.manualPhase.coerceIn(0f, 0.9999f)
        var elapsedSec = 0f
        var smoothUserVoice = 0f
        var smoothAgentVoice = 0f
        var idleWingClock = 0f
        var smoothIdleWingGrow = 0f
        var smoothAgentSwell = 0f
        var smoothIdleBorderFit = 0f
        var liveSilenceSec = 0f
        var speechSustainSec = 0f
        var autoCycleTimer = 0f
        var autoCycleIndex = 0
        val initTheme = params.colorTheme
        var curSplit = if (initTheme.split) 1f else 0f
        var curPrism = if (initTheme.prism) 1f else 0f
        val curInk = initTheme.ink.copyOf()
        val curCore = initTheme.core.copyOf()
        val curMid = initTheme.mid.copyOf()
        val curAccent = initTheme.accent.copyOf()
        val curIce = initTheme.ice.copyOf()
        val curInkAlt = initTheme.inkAlt.copyOf()
        val curCoreAlt = initTheme.coreAlt.copyOf()
        val curMidAlt = initTheme.midAlt.copyOf()
        val curAccentAlt = initTheme.accentAlt.copyOf()
        val curIceAlt = initTheme.iceAlt.copyOf()
        fun copyInto(dst: FloatArray, src: FloatArray) {
            val len = minOf(dst.size, src.size)
            for (i in 0 until len) dst[i] = src[i]
        }

        var shedTargetTheme = initTheme
        var shedProgress = 1.0f
        var shedDuration = 1.15f
        var shedDirIdx = 0
        var shedDirX = 0.0f
        var shedDirY = -1.0f
        val shedDirsX = floatArrayOf(0.0f, 0.0f, 0.78f, -0.78f)
        val shedDirsY = floatArrayOf(-1.0f, 1.0f, -0.62f, -0.62f)
        var fromSplit = curSplit
        var fromPrism = curPrism
        val fromInk = curInk.copyOf()
        val fromCore = curCore.copyOf()
        val fromMid = curMid.copyOf()
        val fromAccent = curAccent.copyOf()
        val fromIce = curIce.copyOf()
        val fromInkAlt = curInkAlt.copyOf()
        val fromCoreAlt = curCoreAlt.copyOf()
        val fromMidAlt = curMidAlt.copyOf()
        val fromAccentAlt = curAccentAlt.copyOf()
        val fromIceAlt = curIceAlt.copyOf()
        var lastNanos = System.nanoTime()

        while (running) {
            val now = System.nanoTime()
            val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastNanos = now

            val overrideP = params.overrideProgress
            val playing = params.isPlaying && overrideP == null
            val mode = params.voiceMode

            if (overrideP != null) {
                phase = overrideP.coerceIn(0f, 0.9999f)
            } else if (!params.isPlaying) {
                phase = params.manualPhase.coerceIn(0f, 0.9999f)
            } else {
                // Seamless 4.00s cycle matching LiquidMetalOrbTest.tsx
                phase = (phase + (dt * params.speed) / 4.0f) % 1.0f
                if (phase < 0f) phase += 1.0f
            }

            // Wrap elapsed time safely every hour so GLSL ES 1.00 float precision never degrades
            elapsedSec += dt
            if (elapsedSec > 3600f) elapsedSec -= 3600f

            val autoEnabled = params.autoColorCycle
            val interval = params.autoColorIntervalSec.coerceAtLeast(1.0f)
            val tTheme = if (autoEnabled) {
                autoCycleTimer += dt
                if (autoCycleTimer >= interval) {
                    autoCycleTimer -= interval
                    autoCycleIndex = (autoCycleIndex + 1) % OrbColorTheme.entries.size
                }
                OrbColorTheme.entries[autoCycleIndex]
            } else {
                autoCycleTimer = 0f
                params.colorTheme
            }

            if (tTheme != shedTargetTheme) {
                shedTargetTheme = tTheme
                fromSplit = curSplit
                fromPrism = curPrism
                copyInto(fromInk, curInk)
                copyInto(fromCore, curCore)
                copyInto(fromMid, curMid)
                copyInto(fromAccent, curAccent)
                copyInto(fromIce, curIce)
                copyInto(fromInkAlt, curInkAlt)
                copyInto(fromCoreAlt, curCoreAlt)
                copyInto(fromMidAlt, curMidAlt)
                copyInto(fromAccentAlt, curAccentAlt)
                copyInto(fromIceAlt, curIceAlt)

                curSplit = if (tTheme.split) 1f else 0f
                curPrism = if (tTheme.prism) 1f else 0f
                copyInto(curInk, tTheme.ink)
                copyInto(curCore, tTheme.core)
                copyInto(curMid, tTheme.mid)
                copyInto(curAccent, tTheme.accent)
                copyInto(curIce, tTheme.ice)
                copyInto(curInkAlt, tTheme.inkAlt)
                copyInto(curCoreAlt, tTheme.coreAlt)
                copyInto(curMidAlt, tTheme.midAlt)
                copyInto(curAccentAlt, tTheme.accentAlt)
                copyInto(curIceAlt, tTheme.iceAlt)

                shedDirX = shedDirsX[shedDirIdx]
                shedDirY = shedDirsY[shedDirIdx]
                shedDirIdx = (shedDirIdx + 1) % shedDirsX.size

                shedProgress = 0f
                shedDuration = if (autoEnabled) min(2.8f, interval * 0.50f) else 1.15f
            }

            if (shedProgress < 1.0f) {
                shedProgress = min(1.0f, shedProgress + dt / max(shedDuration, 0.05f))
            }
            val shedEase = if (shedProgress >= 1.0f) {
                1.0f
            } else {
                val s = shedProgress
                s * s * s * (s * (s * 6f - 15f) + 10f)
            }

            // Compute target user (bottom dome) & agent (top dome) voice levels [0f..1f]
            var targetUser = 0f
            var targetAgent = 0f

            when (mode) {
                OrbVoiceMode.IDLE -> {
                    // IDLE DUEL ("JUDDHO"): Fierce alternating strikes & head-on magnetic clash bursts
                    // synced 1:1 with LiquidMetalOrbTest.tsx (decoupled from top wing slow-mo wave!).
                    val clashCycle = max(0f, sin(elapsedSec * 1.45f)).pow(1.6f)
                    val fastStrike = sin(elapsedSec * 4.6f)
                    val impactBurst = 0.28f + 0.72f * max(0f, sin(elapsedSec * 9.8f + 0.4f)).pow(1.45f)
                    val recoilGap = 0.74f + 0.26f * sin(elapsedSec * 2.15f + 0.9f)
                    val strikeU = max(0f, fastStrike).pow(1.15f) * impactBurst
                    val strikeA = max(0f, -fastStrike).pow(1.15f) * impactBurst
                    val clashU = (0.72f + 0.28f * abs(sin(elapsedSec * 7.8f))) * recoilGap
                    val clashA = (0.72f + 0.28f * abs(sin(elapsedSec * 8.1f + 0.7f))) * recoilGap
                    val duelMix = (clashCycle * 0.85f + 0.10f).coerceIn(0f, 1f)
                    targetUser = min(1.0f, (strikeU * (1f - duelMix) + clashU * duelMix) * 1.05f)
                    targetAgent = min(1.0f, (strikeA * (1f - duelMix) + clashA * duelMix) * 1.05f)
                }

                OrbVoiceMode.USER -> {
                    val uWave = max(0f, sin(elapsedSec * 3.0f)).pow(1.7f) *
                        (0.58f + 0.42f * max(0f, sin(elapsedSec * 6.9f)).pow(1.2f))
                    targetUser = min(1.0f, uWave * 1.12f)
                    targetAgent = min(
                        0.78f,
                        max(0f, sin(elapsedSec * 2.1f + 1.1f)).pow(1.75f) *
                            0.78f * (0.45f + 0.55f * targetUser),
                    )
                }

                OrbVoiceMode.AGENT -> {
                    val aWave = max(0f, sin(elapsedSec * 2.85f + 0.3f)).pow(1.7f) *
                        (0.58f + 0.42f * max(0f, sin(elapsedSec * 6.3f + 0.8f)).pow(1.2f))
                    targetAgent = min(1.0f, aWave * 1.12f)
                    targetUser = min(
                        0.70f,
                        max(0f, sin(elapsedSec * 1.95f + 0.2f)).pow(1.85f) *
                            0.70f * (0.42f + 0.58f * targetAgent),
                    )
                }

                OrbVoiceMode.BOTH -> {
                    // Alternating push-pull seesaw blended with close magnetic dual surges
                    val cycle = (elapsedSec * 0.55f) % 1.0f
                    val syncBlend = max(0f, sin(elapsedSec * 1.15f)).pow(2.0f)
                    val seesaw = sin(elapsedSec * 3.15f)
                    val pulseBeat = 0.30f + 0.70f * max(0f, sin(elapsedSec * 6.4f)).pow(1.3f)

                    val altBottom = max(0f, seesaw).pow(1.35f) * pulseBeat
                    val altTop = max(0f, -seesaw).pow(1.35f) * pulseBeat

                    val dualWave = max(0f, sin(elapsedSec * 2.55f)).pow(1.9f)
                    val dualBeatU = dualWave * (0.68f + 0.32f * abs(sin(elapsedSec * 5.7f)))
                    val dualBeatA = max(0f, sin(elapsedSec * 2.55f + 0.22f)).pow(1.9f) *
                        (0.68f + 0.32f * abs(sin(elapsedSec * 5.3f + 1.0f)))

                    val mixFactor = (syncBlend * 0.78f + 0.12f * sin(cycle * 6.2831853f))
                        .coerceIn(0f, 1f)
                    targetUser = min(1.0f, altBottom * (1f - mixFactor) + dualBeatU * mixFactor)
                    targetAgent = min(1.0f, altTop * (1f - mixFactor) + dualBeatA * mixFactor)
                }

                OrbVoiceMode.LIVE -> {
                    // Support separate user/agent levels; do NOT allow legacy audioLevel to poison LIVE mode when quiet
                    val hasDirectInput = params.userAudioLevel > 0f || params.agentAudioLevel > 0f
                    val rawUser = if (hasDirectInput) params.userAudioLevel else 0f
                    val rawAgent = params.agentAudioLevel

                    // Phone microphone noise gate (handles mic AGC, fan, background hum, breath floor)
                    val userFloor = 0.075f
                    val agentFloor = 0.050f
                    targetUser = if (rawUser <= userFloor) 0f else min(1.0f, (rawUser - userFloor) / 0.22f)
                    targetAgent = if (rawAgent <= agentFloor) 0f else min(1.0f, (rawAgent - agentFloor) / 0.22f)
                }
            }

            // Snappy attack (30f) forward, fluid elastic retraction (12.5f) back toward notch
            val rateU = if (targetUser > smoothUserVoice) 30.0f else 12.5f
            val rateA = if (targetAgent > smoothAgentVoice) 30.0f else 12.5f
            smoothUserVoice += (targetUser - smoothUserVoice) * min(1f, dt * rateU)
            smoothAgentVoice += (targetAgent - smoothAgentVoice) * min(1f, dt * rateA)
            if (smoothUserVoice < 0.008f) smoothUserVoice = 0f
            if (smoothAgentVoice < 0.008f) smoothAgentVoice = 0f

            // Debounced speech detection to prevent single-frame mic noise pops (<140ms) from breaking inIdleWingMode
            val isSpeechActive = targetUser >= 0.08f || targetAgent >= 0.08f || smoothUserVoice >= 0.08f || smoothAgentVoice >= 0.08f

            if (mode == OrbVoiceMode.LIVE) {
                if (isSpeechActive) {
                    speechSustainSec += dt
                    if (speechSustainSec >= 0.14f) { // Require sustained speech >140ms to exit idle mode
                        liveSilenceSec = 0f
                    }
                } else {
                    speechSustainSec = 0f
                    liveSilenceSec += dt
                }
            } else {
                speechSustainSec = 0f
                liveSilenceSec = 0f
            }

            val inIdleWingMode = mode == OrbVoiceMode.IDLE || (mode == OrbVoiceMode.LIVE && liveSilenceSec > 0.45f)

            if (inIdleWingMode) {
                // Seamless continuous 9.5s slow-motion wave: ZERO pauses, ZERO breaks, instant smooth start!
                idleWingClock = (idleWingClock + dt) % 9.5f
                val wavePhase = (idleWingClock / 9.5f) * 6.2831853f
                val smoothWave = 0.5f - 0.5f * cos(wavePhase)
                val targetIdleWing = max(0f, smoothWave).pow(0.92f)
                smoothIdleWingGrow += (targetIdleWing - smoothIdleWingGrow) * min(1f, dt * 5.2f)
            } else {
                // Instant yet velvety return straight back to original wing shape when User/Agent speaks!
                smoothIdleWingGrow += (0f - smoothIdleWingGrow) * min(1f, dt * 6.5f)
                if (smoothIdleWingGrow < 0.008f) {
                    smoothIdleWingGrow = 0f
                    idleWingClock = 0f
                }
            }

            // Dedicated smooth border-fit so top/left/right stay flush against main orb rim all through IDLE
            val targetBorderFit = if (inIdleWingMode) 1.0f else 0.0f
            val borderFitRate = if (targetBorderFit > smoothIdleBorderFit) 5.5f else 6.0f
            smoothIdleBorderFit += (targetBorderFit - smoothIdleBorderFit) * min(1f, dt * borderFitRate)
            if (smoothIdleBorderFit < 0.004f) smoothIdleBorderFit = 0f

            // Dedicated smooth Agent center-swell (strictly ZERO bouncing during IDLE duel!)
            val targetAgentSwell = if (mode == OrbVoiceMode.IDLE) {
                0.0f
            } else {
                ((smoothAgentVoice * params.lightningStrength - 0.05f) / 0.85f).coerceIn(0f, 1f)
            }
            val swellRate = if (targetAgentSwell > smoothAgentSwell) 4.8f else 3.4f
            smoothAgentSwell += (targetAgentSwell - smoothAgentSwell) * min(1f, dt * swellRate)
            if (smoothAgentSwell < 0.005f) smoothAgentSwell = 0f

            val animating = smoothUserVoice > 0f || smoothAgentVoice > 0f ||
                targetUser > 0f || targetAgent > 0f ||
                smoothIdleWingGrow > 0f || smoothIdleBorderFit > 0f ||
                smoothAgentSwell > 0f || inIdleWingMode || shedProgress < 1.0f || autoEnabled

            if (playing || params.dirty || animating) {
                params.dirty = false
                drawFrame(
                    phase = phase,
                    elapsedSec = elapsedSec,
                    userVoice = smoothUserVoice,
                    agentVoice = smoothAgentVoice,
                    idleWingGrow = smoothIdleWingGrow,
                    agentSwell = smoothAgentSwell,
                    idleBorderFit = smoothIdleBorderFit,
                    splitMix = curSplit,
                    prismMix = curPrism,
                    ink = curInk,
                    colCore = curCore,
                    colMid = curMid,
                    colAccent = curAccent,
                    colIce = curIce,
                    inkAlt = curInkAlt,
                    altCore = curCoreAlt,
                    altMid = curMidAlt,
                    altAccent = curAccentAlt,
                    altIce = curIceAlt,
                    shedProgress = shedEase,
                    shedDirX = shedDirX,
                    shedDirY = shedDirY,
                    fromSplit = fromSplit,
                    fromPrism = fromPrism,
                    fromInk = fromInk,
                    fromCore = fromCore,
                    fromMid = fromMid,
                    fromAccent = fromAccent,
                    fromIce = fromIce,
                    fromInkAlt = fromInkAlt,
                    fromCoreAlt = fromCoreAlt,
                    fromMidAlt = fromMidAlt,
                    fromAccentAlt = fromAccentAlt,
                    fromIceAlt = fromIceAlt,
                )
            } else {
                synchronized(lock) {
                    if (
                        running &&
                        !params.dirty &&
                        !(params.isPlaying && params.overrideProgress == null)
                    ) {
                        try {
                            lock.wait(100L)
                        } catch (_: InterruptedException) {
                            // Continue loop check
                        }
                    }
                }
                lastNanos = System.nanoTime()
            }
        }

        releaseGl()
        releaseEgl()
    }

    private fun initEgl(): Boolean {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
            Log.e(TAG, "eglGetDisplay failed")
            return false
        }

        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            Log.e(TAG, "eglInitialize failed")
            return false
        }

        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 0,
            EGL14.EGL_STENCIL_SIZE, 0,
            EGL14.EGL_NONE,
        )

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            Log.e(TAG, "eglChooseConfig RGBA8888 failed")
            return false
        }
        val config = configs[0] ?: return false

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE,
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            Log.e(TAG, "eglCreateContext failed")
            return false
        }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surfaceTexture, surfaceAttribs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            Log.e(TAG, "eglCreateWindowSurface failed")
            return false
        }

        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            Log.e(TAG, "eglMakeCurrent failed")
            return false
        }

        // Pace rendering naturally to display refresh rate (vsync)
        EGL14.eglSwapInterval(eglDisplay, 1)
        return true
    }

    private fun initGl(): Boolean {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, ORB_VERTEX_SHADER)
        if (vertexShader == 0) return false

        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, ORB_FRAGMENT_SHADER)
        if (fragmentShader == 0) {
            GLES20.glDeleteShader(vertexShader)
            return false
        }

        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)

        if (linkStatus[0] == 0) {
            Log.e(TAG, "GL program link failed: ${GLES20.glGetProgramInfoLog(program)}")
            GLES20.glDeleteProgram(program)
            return false
        }

        programId = program
        aPositionLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        uResolutionLoc = GLES20.glGetUniformLocation(programId, "uResolution")
        uPhaseLoc = GLES20.glGetUniformLocation(programId, "uPhase")
        uFunnelDepthLoc = GLES20.glGetUniformLocation(programId, "uFunnelDepth")
        uRippleStrengthLoc = GLES20.glGetUniformLocation(programId, "uRippleStrength")
        uChromaticLoc = GLES20.glGetUniformLocation(programId, "uChromatic")
        uChromeMixLoc = GLES20.glGetUniformLocation(programId, "uChromeMix")
        uHorizonContrastLoc = GLES20.glGetUniformLocation(programId, "uHorizonContrast")
        uCameraTiltLoc = GLES20.glGetUniformLocation(programId, "uCameraTilt")
        uAudioLoc = GLES20.glGetUniformLocation(programId, "uAudio")
        uTimeLoc = GLES20.glGetUniformLocation(programId, "uTime")
        uUserVoiceLoc = GLES20.glGetUniformLocation(programId, "uUserVoice")
        uAgentVoiceLoc = GLES20.glGetUniformLocation(programId, "uAgentVoice")
        uLightningStrengthLoc = GLES20.glGetUniformLocation(programId, "uLightningStrength")
        uIdleWingGrowLoc = GLES20.glGetUniformLocation(programId, "uIdleWingGrow")
        uAgentSwellLoc = GLES20.glGetUniformLocation(programId, "uAgentSwell")
        uIdleBorderFitLoc = GLES20.glGetUniformLocation(programId, "uIdleBorderFit")
        uSplitMixLoc = GLES20.glGetUniformLocation(programId, "uSplitMix")
        uPrismMixLoc = GLES20.glGetUniformLocation(programId, "uPrismMix")
        uInkLoc = GLES20.glGetUniformLocation(programId, "uInk")
        uColCoreLoc = GLES20.glGetUniformLocation(programId, "uColCore")
        uColMidLoc = GLES20.glGetUniformLocation(programId, "uColMid")
        uColAccentLoc = GLES20.glGetUniformLocation(programId, "uColAccent")
        uColIceLoc = GLES20.glGetUniformLocation(programId, "uColIce")
        uInkAltLoc = GLES20.glGetUniformLocation(programId, "uInkAlt")
        uAltCoreLoc = GLES20.glGetUniformLocation(programId, "uAltCore")
        uAltMidLoc = GLES20.glGetUniformLocation(programId, "uAltMid")
        uAltAccentLoc = GLES20.glGetUniformLocation(programId, "uAltAccent")
        uAltIceLoc = GLES20.glGetUniformLocation(programId, "uAltIce")

        uShedProgressLoc = GLES20.glGetUniformLocation(programId, "uShedProgress")
        uShedDirLoc = GLES20.glGetUniformLocation(programId, "uShedDir")
        uFromSplitLoc = GLES20.glGetUniformLocation(programId, "uFromSplit")
        uFromPrismLoc = GLES20.glGetUniformLocation(programId, "uFromPrism")
        uFromInkLoc = GLES20.glGetUniformLocation(programId, "uFromInk")
        uFromCoreLoc = GLES20.glGetUniformLocation(programId, "uFromCore")
        uFromMidLoc = GLES20.glGetUniformLocation(programId, "uFromMid")
        uFromAccentLoc = GLES20.glGetUniformLocation(programId, "uFromAccent")
        uFromIceLoc = GLES20.glGetUniformLocation(programId, "uFromIce")
        uFromInkAltLoc = GLES20.glGetUniformLocation(programId, "uFromInkAlt")
        uFromCoreAltLoc = GLES20.glGetUniformLocation(programId, "uFromCoreAlt")
        uFromMidAltLoc = GLES20.glGetUniformLocation(programId, "uFromMidAlt")
        uFromAccentAltLoc = GLES20.glGetUniformLocation(programId, "uFromAccentAlt")
        uFromIceAltLoc = GLES20.glGetUniformLocation(programId, "uFromIceAlt")

        val quadVerts = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        )
        vertexBuffer = ByteBuffer.allocateDirect(quadVerts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(quadVerts)
                position(0)
            }

        // Write raw premultiplied RGBA directly into the transparent TextureView buffer
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        return true
    }

    private fun drawFrame(
        phase: Float,
        elapsedSec: Float,
        userVoice: Float,
        agentVoice: Float,
        idleWingGrow: Float,
        agentSwell: Float,
        idleBorderFit: Float,
        splitMix: Float,
        prismMix: Float,
        ink: FloatArray,
        colCore: FloatArray,
        colMid: FloatArray,
        colAccent: FloatArray,
        colIce: FloatArray,
        inkAlt: FloatArray,
        altCore: FloatArray,
        altMid: FloatArray,
        altAccent: FloatArray,
        altIce: FloatArray,
        shedProgress: Float,
        shedDirX: Float,
        shedDirY: Float,
        fromSplit: Float,
        fromPrism: Float,
        fromInk: FloatArray,
        fromCore: FloatArray,
        fromMid: FloatArray,
        fromAccent: FloatArray,
        fromIce: FloatArray,
        fromInkAlt: FloatArray,
        fromCoreAlt: FloatArray,
        fromMidAlt: FloatArray,
        fromAccentAlt: FloatArray,
        fromIceAlt: FloatArray,
    ) {
        val w = surfaceWidth
        val h = surfaceHeight

        GLES20.glViewport(0, 0, w, h)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(programId)

        GLES20.glUniform2f(uResolutionLoc, w.toFloat(), h.toFloat())
        GLES20.glUniform1f(uPhaseLoc, phase)
        GLES20.glUniform1f(uFunnelDepthLoc, params.funnelDepth)
        GLES20.glUniform1f(uRippleStrengthLoc, params.rippleStrength)
        GLES20.glUniform1f(uChromaticLoc, params.chromatic)
        GLES20.glUniform1f(uChromeMixLoc, params.chromeMix)
        GLES20.glUniform1f(uHorizonContrastLoc, params.horizonContrast)
        GLES20.glUniform1f(uCameraTiltLoc, params.cameraTiltDeg)
        GLES20.glUniform1f(uAudioLoc, params.audioLevel)
        GLES20.glUniform1f(uTimeLoc, elapsedSec)
        GLES20.glUniform1f(uUserVoiceLoc, userVoice)
        GLES20.glUniform1f(uAgentVoiceLoc, agentVoice)
        GLES20.glUniform1f(uLightningStrengthLoc, params.lightningStrength)
        GLES20.glUniform1f(uIdleWingGrowLoc, idleWingGrow)
        GLES20.glUniform1f(uAgentSwellLoc, agentSwell)
        GLES20.glUniform1f(uIdleBorderFitLoc, idleBorderFit)
        GLES20.glUniform1f(uSplitMixLoc, splitMix)
        GLES20.glUniform1f(uPrismMixLoc, prismMix)
        GLES20.glUniform3f(uInkLoc, ink[0], ink[1], ink[2])
        GLES20.glUniform3f(uColCoreLoc, colCore[0], colCore[1], colCore[2])
        GLES20.glUniform3f(uColMidLoc, colMid[0], colMid[1], colMid[2])
        GLES20.glUniform3f(uColAccentLoc, colAccent[0], colAccent[1], colAccent[2])
        GLES20.glUniform3f(uColIceLoc, colIce[0], colIce[1], colIce[2])
        GLES20.glUniform3f(uInkAltLoc, inkAlt[0], inkAlt[1], inkAlt[2])
        GLES20.glUniform3f(uAltCoreLoc, altCore[0], altCore[1], altCore[2])
        GLES20.glUniform3f(uAltMidLoc, altMid[0], altMid[1], altMid[2])
        GLES20.glUniform3f(uAltAccentLoc, altAccent[0], altAccent[1], altAccent[2])
        GLES20.glUniform3f(uAltIceLoc, altIce[0], altIce[1], altIce[2])

        GLES20.glUniform1f(uShedProgressLoc, shedProgress)
        GLES20.glUniform2f(uShedDirLoc, shedDirX, shedDirY)
        GLES20.glUniform1f(uFromSplitLoc, fromSplit)
        GLES20.glUniform1f(uFromPrismLoc, fromPrism)
        GLES20.glUniform3f(uFromInkLoc, fromInk[0], fromInk[1], fromInk[2])
        GLES20.glUniform3f(uFromCoreLoc, fromCore[0], fromCore[1], fromCore[2])
        GLES20.glUniform3f(uFromMidLoc, fromMid[0], fromMid[1], fromMid[2])
        GLES20.glUniform3f(uFromAccentLoc, fromAccent[0], fromAccent[1], fromAccent[2])
        GLES20.glUniform3f(uFromIceLoc, fromIce[0], fromIce[1], fromIce[2])
        GLES20.glUniform3f(uFromInkAltLoc, fromInkAlt[0], fromInkAlt[1], fromInkAlt[2])
        GLES20.glUniform3f(uFromCoreAltLoc, fromCoreAlt[0], fromCoreAlt[1], fromCoreAlt[2])
        GLES20.glUniform3f(uFromMidAltLoc, fromMidAlt[0], fromMidAlt[1], fromMidAlt[2])
        GLES20.glUniform3f(uFromAccentAltLoc, fromAccentAlt[0], fromAccentAlt[1], fromAccentAlt[2])
        GLES20.glUniform3f(uFromIceAltLoc, fromIceAlt[0], fromIceAlt[1], fromIceAlt[2])

        val vb = vertexBuffer ?: return
        GLES20.glEnableVertexAttribArray(aPositionLoc)
        GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, vb)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPositionLoc)

        if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
            val err = EGL14.eglGetError()
            if (err == EGL14.EGL_CONTEXT_LOST) {
                running = false
            }
        }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            Log.e(TAG, "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun releaseGl() {
        if (programId != 0) {
            GLES20.glDeleteProgram(programId)
            programId = 0
        }
        vertexBuffer = null
    }

    private fun releaseEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    companion object {
        private const val TAG = "VoxLiquidMetalOrbGLES"
    }
}

/**
 * Lightweight inspection placeholder shown ONLY inside Android Studio @Preview
 * (never executed on any real Android device or emulator).
 */
@Composable
private fun PreviewPlaceholderOrb(
    modifier: Modifier = Modifier,
    orbSize: Dp,
    colorTheme: OrbColorTheme = OrbColorTheme.RUBY,
) {
    val cInk = Color(colorTheme.ink[0], colorTheme.ink[1], colorTheme.ink[2])
    val cMid = Color(colorTheme.mid[0], colorTheme.mid[1], colorTheme.mid[2])
    val cAcc = Color(colorTheme.accent[0], colorTheme.accent[1], colorTheme.accent[2])
    val cIce = Color(colorTheme.ice[0], colorTheme.ice[1], colorTheme.ice[2])
    Canvas(modifier = modifier.size(orbSize)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val r = min(size.width, size.height) * 0.485f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(cMid, cInk),
                center = center,
                radius = r,
            ),
            radius = r,
            center = center,
        )
        drawCircle(
            brush = Brush.verticalGradient(
                colors = listOf(cIce, cAcc, cMid),
            ),
            radius = r,
            center = center,
            style = Stroke(width = 1.6.dp.toPx()),
        )
    }
}

private const val ORB_VERTEX_SHADER = """
attribute vec2 aPosition;
void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

// Exact single-pass GLSL ES 1.00 Aether Liquid-Pearl Orb Shader
// 100% synced with latest src/components/LiquidMetalOrbTest.tsx:
//   - Deep midnight-sapphire core + calm aurora silk + whisper-light rising smoke ("halka dua")
//   - Landmark A: Fixed-dome hinged eagle sapphire wing with:
//       * seamless continuous 9.5s slow-motion rounded U-bowl wave in IDLE (zero pause!)
//       * flush top/left/right border fit throughout IDLE (zero rim gap!)
//       * sleek central downward swell on real Agent speech (zero bouncing in IDLE duel!)
//       * 6.8s episodic wing-spread + 3 fanning satin feather highlights
//   - Bottom curved sapphire-azure-ice molten plasma lava (100% decoupled from voice energy!)
//   - Landmark B: True-3D tubular sapphire-chrome torus halo + drop shadow + sonar ripples
//   - Landmark E: Dual magnetic plasma lava domes + bold mobile-proof 3-strand bijli arc
//   - User's floating 3D bioluminescent ice-sapphire plasma pearl ball riding the lava crest
//   - Double-edge optical glass Fresnel rim + premultiplied alpha transparency outside r <= 1.0
private const val ORB_FRAGMENT_SHADER = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif

uniform vec2  uResolution;
uniform float uPhase;
uniform float uFunnelDepth;
uniform float uRippleStrength;
uniform float uChromatic;
uniform float uChromeMix;
uniform float uHorizonContrast;
uniform float uCameraTilt;
uniform float uAudio;
uniform float uTime;
uniform float uUserVoice;
uniform float uAgentVoice;
uniform float uLightningStrength;
uniform float uIdleWingGrow;
uniform float uAgentSwell;
uniform float uIdleBorderFit;
uniform float uSplitMix;
uniform float uPrismMix;
uniform vec3  uInk;
uniform vec3  uColCore;
uniform vec3  uColMid;
uniform vec3  uColAccent;
uniform vec3  uColIce;
uniform vec3  uInkAlt;
uniform vec3  uAltCore;
uniform vec3  uAltMid;
uniform vec3  uAltAccent;
uniform vec3  uAltIce;

uniform float uShedProgress;
uniform vec2  uShedDir;
uniform float uFromSplit;
uniform float uFromPrism;
uniform vec3  uFromInk;
uniform vec3  uFromCore;
uniform vec3  uFromMid;
uniform vec3  uFromAccent;
uniform vec3  uFromIce;
uniform vec3  uFromInkAlt;
uniform vec3  uFromCoreAlt;
uniform vec3  uFromMidAlt;
uniform vec3  uFromAccentAlt;
uniform vec3  uFromIceAlt;

const float TAU = 6.28318530718;
const float PI  = 3.14159265359;

float safePow(float x, float e) {
    return pow(max(x, 0.0001), e);
}

// Seamless periodic pulse peaking at center in [0, 1)
float loopPeak(float ph, float center, float width) {
    float d = abs(ph - center);
    d = min(d, 1.0 - d);
    return exp(-(d * d) / max(width * width, 0.0001));
}

// GLSL ES 1.00 safe hashes & fractal noise for rising smoke, plasma lava & bijli arcs
float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float noise1D(float x) {
    float i = floor(x);
    float f = fract(x);
    float u = f * f * (3.0 - 2.0 * f);
    return mix(hash21(vec2(i, 1.73)), hash21(vec2(i + 1.0, 1.73)), u);
}

float fbm1D(float x) {
    float v = 0.0;
    float a = 0.52;
    for (int i = 0; i < 4; i++) {
        v += a * (noise1D(x) * 2.0 - 1.0);
        x *= 2.18;
        a *= 0.48;
    }
    return v;
}

float noise2D(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

// Fast 2-octave rotated FBM for silky rising smoke & smooth plasma flames at half the GPU cost
float fbm2D(vec2 p) {
    float v = 0.0;
    float a = 0.56;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int i = 0; i < 2; i++) {
        v += a * noise2D(p);
        p = rot * p * 2.06 + vec2(17.1, 31.7);
        a *= 0.48;
    }
    return v;
}

// Whisper-light rising vapor/smoke ("halka dua") drifting smoothly upward inside the orb
float evalSoftSmoke(vec2 p, float t) {
    float sway = sin(p.y * 2.2 - t * 0.42) * 0.14;
    vec2 sp1 = vec2(p.x * 1.15 + sway, p.y * 1.38 - t * 0.16);
    float s1 = fbm2D(sp1);
    vec2 sp2 = vec2(p.x * 1.85 - sway * 0.75 + 3.1, p.y * 1.95 - t * 0.24 + 1.4);
    float s2 = fbm2D(sp2);
    float smoke = s1 * 0.65 + s2 * 0.35;
    return smoothstep(0.39, 0.72, smoke);
}

// Silky 2-ribbon flowing aurora-silk currents inside optical sapphire glass
vec2 evalAuroraSilk(vec2 p, float t) {
    float spd = t * 0.52;
    float w1 = sin(p.x * 2.3 + spd + sin(p.y * 1.9 - spd * 0.65) * 0.85);
    float w2 = cos(p.y * 2.6 - spd * 0.72 + sin(p.x * 2.0 + spd * 0.50) * 0.72);
    float b1 = (p.y + 0.14 - w1 * 0.28) / 0.28;
    float b2 = (p.x * 0.72 + p.y * 0.48 - w2 * 0.24) / 0.30;
    float band1 = exp(-(b1 * b1));
    float band2 = exp(-(b2 * b2));
    float fold = 0.5 + 0.5 * sin(w1 * 1.9 + w2 * 1.6 - spd * 0.55);
    return vec2(clamp(band1 * 0.78 + band2 * 0.42, 0.0, 1.0), fold);
}

// Smooth 3D volumetric internal liquid-light aura with lateral feathering (zero flat bars!)
float evalMagneticDome(
    vec2 p,
    float anchorY,
    float reachY,
    float dirSign,
    float widthX,
    float power,
    float tTime
) {
    if (power < 0.01) return 0.0;
    float swayX = sin(tTime * 2.3 + dirSign * 0.8) * 0.032 * power;
    float dx = (p.x - swayX) / max(widthX, 0.08);
    float bell = exp(-dx * dx * 1.95);
    float latFade = smoothstep(0.03, 0.30, bell);
    float targetY = anchorY + dirSign * (reachY * bell);
    float signedIn = (targetY - p.y) * dirSign;

    float bodyMask = smoothstep(-0.020, 0.032, signedIn) * latFade;
    float internalDepth = exp(-max(signedIn, 0.0) / (0.13 + 0.11 * power));
    float sg = signedIn / (0.020 + 0.014 * bell);
    float rimGlow = exp(-(sg * sg)) * (0.35 + 0.65 * bell) * latFade;
    float ie = (signedIn - 0.048) / 0.032;
    float innerEcho = exp(-(ie * ie)) * bodyMask * bell * 0.34;

    return (bodyMask * internalDepth * 0.30 + rimGlow * 0.86 + innerEcho) * smoothstep(0.01, 0.20, power);
}

// Bold mobile-proof single strand of electric bijli lightning arcing between two moving lava tips
float evalBijliStrand(vec2 p, vec2 a, vec2 b, float tTime, float seed, float width, float amp) {
    vec2 ba = b - a;
    float segLen = length(ba);
    if (segLen < 0.025) return 0.0;
    vec2 dir = ba / segLen;
    vec2 perp = vec2(-dir.y, dir.x);

    // Round glowing anchor pearls evaluated BEFORE span early-out so tips never clip flat!
    float endRad = max(0.036 + width * 2.8, 0.005);
    float la = length(p - a) / endRad;
    float lb = length(p - b) / endRad;
    float endGlow = (exp(-(la * la)) + exp(-(lb * lb))) * 0.58;

    float h = dot(p - a, dir) / segLen;
    float inSpan = smoothstep(-0.02, 0.08, h) * smoothstep(1.02, 0.92, h);
    if (inSpan < 0.001) return endGlow * 0.72;

    float hc = clamp(h, 0.0, 1.0);
    float env = sin(hc * PI);
    float stepT = floor(tTime * 15.0 + seed * 3.7);
    float bolt = (
        fbm1D(hc * 7.2 + stepT * 4.13 + seed * 11.7) * 0.85 +
        fbm1D(hc * 15.0 - stepT * 6.7 + seed * 5.3) * 0.35
    ) * amp * env;

    float dist = abs(dot(p - (a + ba * hc), perp) - bolt);
    float core = exp(-dist / max(width, 0.0055));
    float glow = exp(-dist / max(width * 3.8, 0.022));
    return (core * 1.38 + glow * 0.62) * inSpan + endGlow;
}

// 3-strand crackling plasma bijli arc clearly visible at any mobile dp size
float evalBijliArc(vec2 p, vec2 botTip, vec2 topTip, float strength, float tTime) {
    if (strength < 0.02) return 0.0;
    float span = length(topTip - botTip);
    float ampScale = clamp(span * 0.17, 0.032, 0.095);
    float wMain = mix(0.0085, 0.0135, clamp(strength, 0.0, 1.0));

    float b0 = evalBijliStrand(p, botTip, topTip, tTime, 1.0, wMain, ampScale);
    float b1 = evalBijliStrand(p, botTip, topTip, tTime * 1.15, 3.4, wMain * 0.74, ampScale * 1.42);
    float b2 = evalBijliStrand(p, botTip, topTip, tTime * 0.92, 6.9, wMain * 0.62, ampScale * 1.82);

    float flicker = 0.80 + 0.20 * sin(tTime * 31.0 + floor(tTime * 14.0) * 1.7);
    return (b0 + b1 * 0.72 + b2 * 0.52) * flicker * strength;
}

// Internal-only studio + ripple field sampled strictly by Snell refraction inside the orb
vec3 evalInternalGlassField(vec2 p, float ph, float rippleAmp, float chrom) {
    float r = length(p);
    vec3 botCol = vec3(0.008, 0.013, 0.028);
    vec3 midCol = vec3(0.16, 0.19, 0.24);
    vec3 topCol = vec3(0.92, 0.93, 0.95);
    vec3 baseSweep = mix(botCol, midCol, smoothstep(-1.95, -0.10, p.y));
    baseSweep = mix(baseSweep, topCol, smoothstep(-0.14, 1.72, p.y));

    float waveEnv = 1.0 - loopPeak(ph, 0.0, 0.21);
    float domeR = 1.62 + 0.62 * smoothstep(0.0, 0.38, ph) * (1.0 - smoothstep(0.68, 1.0, ph));
    float dDome = r - domeR;

    float domeIn = smoothstep(0.11, -0.18, dDome);
    vec3 domeInCol = mix(
        vec3(0.014, 0.022, 0.042),
        vec3(0.38, 0.42, 0.47),
        smoothstep(-1.45, 0.90, p.y)
    );
    domeInCol = mix(domeInCol, vec3(0.88, 0.90, 0.93), smoothstep(0.65, 1.62, p.y) * 0.80);
    vec3 domeCol = mix(baseSweep, domeInCol, domeIn * 0.92);

    float dg = dDome / 0.11;
    domeCol += vec3(0.34, 0.38, 0.44) * exp(-(dg * dg)) * (0.50 + 0.50 * smoothstep(-0.8, 1.5, p.y));

    float ny = p.y / max(r, 0.2);
    float lowerArc = smoothstep(0.32, -0.82, ny);
    float upperArc = smoothstep(0.55, 0.96, ny);
    float ab = (dDome - 0.032) / 0.085;
    float bb = (dDome + 0.052) / 0.089;
    domeCol += vec3(0.98, 0.46, 0.06) * exp(-(ab * ab)) * (0.64 * lowerArc + 0.22 * upperArc) * chrom;
    domeCol += vec3(0.08, 0.48, 1.04) * exp(-(bb * bb)) * (0.72 * lowerArc + 0.10 * upperArc) * chrom;

    float radialMask = smoothstep(0.92, 1.15, r);
    float arg = r * 9.2 - ph * TAU * 2.0 - 1.35;
    float w1 = sin(arg);
    float w2 = sin(arg * 0.55 + 0.8);
    float waveH = w1 * 0.74 + w2 * 0.26;
    float dWave = cos(arg) * 0.74 + 0.55 * cos(arg * 0.55 + 0.8) * 0.26;

    float crest = smoothstep(0.08, 0.92, waveH);
    float trough = smoothstep(-0.08, -0.92, waveH);
    vec3 waveCol = mix(vec3(0.24, 0.28, 0.34), vec3(0.93, 0.94, 0.96), crest);
    waveCol = mix(waveCol, vec3(0.010, 0.015, 0.030), trough * 0.92);
    waveCol *= mix(0.45, 1.14, smoothstep(-2.1, 1.8, p.y));
    waveCol = mix(baseSweep, waveCol, 0.82 * radialMask);

    float steep = smoothstep(0.40, 0.96, abs(dWave)) * radialMask * chrom;
    waveCol += vec3(0.84, 0.38, 0.08) * max(dWave, 0.0) * steep * 0.22 * smoothstep(0.45, -1.65, p.y);
    waveCol += vec3(0.08, 0.44, 0.98) * max(-dWave, 0.0) * steep * 0.26;

    float ripBlend = clamp(waveEnv * rippleAmp * (0.20 + 0.80 * radialMask), 0.0, 0.96);
    return clamp(mix(domeCol, waveCol, ripBlend), 0.0, 1.0);
}

// Soft 6-band spectral lens weights
vec3 spectralWeight(float t) {
    vec3 w0 = vec3(1.00, 0.26, 0.02);
    vec3 w1 = vec3(1.00, 0.62, 0.12);
    vec3 w2 = vec3(0.76, 0.96, 0.86);
    vec3 w3 = vec3(0.18, 0.78, 1.00);
    vec3 w4 = vec3(0.08, 0.44, 1.00);
    vec3 w5 = vec3(0.20, 0.18, 0.92);
    if (t < 0.2) return mix(w0, w1, t / 0.2);
    if (t < 0.4) return mix(w1, w2, (t - 0.2) / 0.2);
    if (t < 0.6) return mix(w2, w3, (t - 0.4) / 0.2);
    if (t < 0.8) return mix(w3, w4, (t - 0.6) / 0.2);
    return mix(w4, w5, (t - 0.8) / 0.2);
}

// Smooth max for C2-continuous rounded SDF intersection (zero kinks/shelves!)
float sMax(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / max(k, 0.0001), 0.0, 1.0);
    return mix(a, b, h) + k * h * (1.0 - h);
}

void main() {
    // Full-size isotropic circular framing fitting ANY Android screen / ANY dp size cleanly
    float orbR = min(uResolution.x, uResolution.y) * 0.485;
    vec2 p = (gl_FragCoord.xy - 0.5 * uResolution) / max(orbR, 1.0);

    float r = length(p);
    float aa = 1.55 / max(orbR, 1.0);

    // 100% transparent outside the circular orb (works identically on white, black, or photo bg)
    if (r > 1.0 + aa) {
        gl_FragColor = vec4(0.0);
        return;
    }

    // Analytic unit sphere (replaces 48-step raymarch + calcNormal + calcAO; ~80% less GPU cost)
    vec3 rd = vec3(0.0, 0.0, -1.0);
    float safeR = min(r, 0.996);
    vec2 q = r > 0.0001 ? p * (safeR / r) : vec2(0.0);
    vec3 pos = vec3(q, sqrt(max(1.0 - dot(q, q), 0.0001)));
    vec3 n = normalize(pos);

    vec3 viewDir = -rd;
    float ndv = clamp(dot(n, viewDir), 0.0, 1.0);
    float fresnel = safePow(1.0 - ndv, 3.0);

    // Fast 2-tap Snell refraction whisper inside the optical glass sphere
    float glassPow = 0.56;
    float dispEdge = 0.18 + 0.82 * clamp(fresnel * 1.45, 0.0, 1.25);
    float dispAmt = 0.068 * uChromatic * dispEdge;

    vec3 rDir0 = refract(rd, n, 1.0 / (1.34 - 0.5 * dispAmt * 2.6));
    vec3 rDir1 = refract(rd, n, 1.0 / (1.34 + 0.5 * dispAmt * 2.6));
    vec3 s0 = evalInternalGlassField(pos.xy + rDir0.xy * glassPow, uPhase, uRippleStrength, uChromatic);
    vec3 s1 = evalInternalGlassField(pos.xy + rDir1.xy * glassPow, uPhase, uRippleStrength, uChromatic);
    vec3 w0 = spectralWeight(0.15);
    vec3 w1 = spectralWeight(0.85);
    vec3 refrCol = (s0 * w0 + s1 * w1) / max(w0 + w1, vec3(0.001));

    // Snake-Shed skin morphing & dynamic theme calculation
    float needPrism = max(uPrismMix, uShedProgress < 0.999 ? uFromPrism : 0.0);
    vec3 pInk = vec3(0.0);
    vec3 pCore = vec3(0.0);
    vec3 pMid = vec3(0.0);
    vec3 pAccent = vec3(0.0);
    vec3 pIce = vec3(0.0);

    if (needPrism > 0.002) {
        float pAng = uTime * 0.34;
        float pCs = cos(pAng);
        float pSn = sin(pAng);
        vec2 pUv = vec2(pos.x * pCs - pos.y * pSn, pos.x * pSn + pos.y * pCs);
        pUv += vec2(sin(pos.y * 2.4 - uTime * 0.52), cos(pos.x * 2.2 + uTime * 0.44)) * 0.14;

        float px = smoothstep(-0.78, 0.78, pUv.x);
        float py = smoothstep(-0.78, 0.78, pUv.y);

        vec3 cBotL = vec3(0.06, 0.88, 0.62);
        vec3 cBotR = vec3(1.00, 0.62, 0.12);
        vec3 cTopL = vec3(0.10, 0.56, 1.00);
        vec3 cTopR = vec3(0.99, 0.16, 0.34);
        vec3 pHue  = mix(mix(cBotL, cBotR, px), mix(cTopL, cTopR, px), py);

        float pLen = length(pUv) / 0.62;
        float vBridge = exp(-(pLen * pLen)) * (0.42 + 0.18 * sin(uTime * 0.68 + pos.x * 2.0));
        pHue = mix(pHue, vec3(0.68, 0.24, 1.00), vBridge * 0.68);
        float pRich = 0.88 + 0.20 * smoothstep(0.15, 0.92, r);
        vec3 pVivid = clamp(pHue * pRich, 0.0, 1.0);

        pInk    = pVivid * 0.062;
        pCore   = pVivid * 0.115;
        pMid    = mix(pVivid * 0.56, pVivid * 0.68, smoothstep(0.25, 0.95, r));
        pAccent = clamp(pVivid * 1.06, 0.0, 1.0);
        pIce    = mix(vec3(0.96, 0.98, 1.00), pVivid, 0.24);
    }

    float splitWave = sin(pos.y * 2.1 - uTime * 0.55) * 0.08 * uSplitMix;
    float splitT = smoothstep(-0.24, 0.24, pos.x + splitWave) * uSplitMix;

    vec3 newInk    = mix(uInk, uInkAlt, splitT);
    vec3 newCore   = mix(uColCore, uAltCore, splitT);
    vec3 newMid    = mix(uColMid, uAltMid, splitT);
    vec3 newAccent = mix(uColAccent, uAltAccent, splitT);
    vec3 newIce    = mix(uColIce, uAltIce, splitT);

    if (uPrismMix > 0.002) {
        float pm = clamp(uPrismMix, 0.0, 1.0);
        newInk    = mix(newInk, pInk, pm);
        newCore   = mix(newCore, pCore, pm);
        newMid    = mix(newMid, pMid, pm);
        newAccent = mix(newAccent, pAccent, pm);
        newIce    = mix(newIce, pIce, pm);
    }

    vec3 inkBlack    = newInk;
    vec3 glassCore   = newCore;
    vec3 glassCobalt = newMid;
    vec3 glassAzure  = newAccent;
    vec3 glassIce    = newIce;

    float shedActive = 0.0;
    float shedSeam = 0.0;
    float shedCurl = 0.0;
    float shedShadow = 0.0;

    if (uShedProgress < 0.999) {
        float sp = clamp(uShedProgress, 0.0, 1.0);
        shedActive = sin(sp * PI);

        float oldSplitT = smoothstep(-0.24, 0.24, pos.x + splitWave * uFromSplit) * uFromSplit;
        vec3 oldInk    = mix(uFromInk, uFromInkAlt, oldSplitT);
        vec3 oldCore   = mix(uFromCore, uFromCoreAlt, oldSplitT);
        vec3 oldMid    = mix(uFromMid, uFromMidAlt, oldSplitT);
        vec3 oldAccent = mix(uFromAccent, uFromAccentAlt, oldSplitT);
        vec3 oldIce    = mix(uFromIce, uFromIceAlt, oldSplitT);
        if (uFromPrism > 0.002) {
            float pmO = clamp(uFromPrism, 0.0, 1.0);
            oldInk    = mix(oldInk, pInk, pmO);
            oldCore   = mix(oldCore, pCore, pmO);
            oldMid    = mix(oldMid, pMid, pmO);
            oldAccent = mix(oldAccent, pAccent, pmO);
            oldIce    = mix(oldIce, pIce, pmO);
        }

        vec2 shedDirN = normalize(length(uShedDir) > 0.001 ? uShedDir : vec2(0.0, -1.0));
        vec2 shedPerp = vec2(-shedDirN.y, shedDirN.x);
        float shedAlong = dot(pos.xy, shedDirN);
        float shedCross = dot(pos.xy, shedPerp);
        float shedWave = sin(shedCross * 3.8 + uTime * 2.1) * 0.10
                       + sin(shedCross * 7.6 - uTime * 1.4) * 0.045
                       + (noise2D(pos.xy * 3.2 + shedPerp * (uTime * 0.35)) - 0.5) * 0.16;
        float shedLine = mix(-1.42, 1.42, sp) + shedWave - 0.14 * shedCross * shedCross;
        float shedDelta = shedLine - shedAlong;

        float newSkinMask = smoothstep(-0.14, 0.14, shedDelta);
        inkBlack    = mix(oldInk, newInk, newSkinMask);
        glassCore   = mix(oldCore, newCore, newSkinMask);
        glassCobalt = mix(oldMid, newMid, newSkinMask);
        glassAzure  = mix(oldAccent, newAccent, newSkinMask);
        glassIce    = mix(oldIce, newIce, newSkinMask);

        float sSeamD = shedDelta / 0.072;
        shedSeam = exp(-(sSeamD * sSeamD)) * shedActive;
        float sCurlD = (shedDelta + 0.042) / 0.026;
        shedCurl = exp(-(sCurlD * sCurlD)) * shedActive;
        float sShadD = (shedDelta - 0.048) / 0.048;
        shedShadow = exp(-(sShadD * sShadD)) * shedActive;
    }

    vec3 silverIce = glassIce;

    vec2 gPos = pos.xy + (n.xy - pos.xy) * 0.16;
    float gx = abs(gPos.x);

    // ------------------------------------------------------------------------
    // FLAGSHIP "AETHER LIQUID-PEARL" INTERIOR
    //   - Calm constant aurora silk & whisper-light rising smoke ("halka dua")
    // ------------------------------------------------------------------------
    vec2 silk = evalAuroraSilk(gPos * 1.05 + vec2(0.0, -0.04), uTime);
    float silkBand = silk.x;
    float silkFold = silk.y;

    float smokeRadial = smoothstep(0.95, 0.30, r);
    float smokeVert = smoothstep(-0.82, -0.18, pos.y) * smoothstep(0.94, 0.22, pos.y);
    float smokeRaw = evalSoftSmoke(gPos, uTime);
    float smokeMask = smokeRaw * smokeRadial * smokeVert;

    float coreDepth = smoothstep(0.0, 0.92, r);
    float upperLight = smoothstep(-0.78, 0.88, pos.y);
    vec3 baseSphere = mix(glassCore, glassCobalt, coreDepth * 0.50 + upperLight * 0.28);

    vec3 silkTone = mix(glassCobalt * 1.15, mix(glassAzure, glassIce, 0.24), smoothstep(0.20, 0.86, silkFold));
    float innerMask = smoothstep(0.96, 0.30, r);
    baseSphere = mix(baseSphere, silkTone, silkBand * innerMask * 0.09);

    vec3 smokeCol = mix(glassAzure * 0.92, glassIce, smoothstep(0.18, 0.88, smokeRaw));
    baseSphere = mix(baseSphere, smokeCol, smokeMask * 0.38);

    vec2 sbD = (gPos - vec2(-0.30, 0.42)) * vec2(1.05, 1.48) / 0.46;
    float softBox = exp(-dot(sbD, sbD));
    baseSphere += mix(glassAzure, glassIce, 0.65) * softBox * 0.18;

    float refrLum = dot(refrCol, vec3(0.299, 0.587, 0.114));
    vec3 orbCol = mix(baseSphere, mix(glassCore, glassIce, refrLum), 0.05 + 0.05 * (1.0 - ndv));

    float furTip = clamp(silkBand * 0.72 + softBox * 0.45, 0.0, 1.0);
    float furSpike = furTip;

    // ------------------------------------------------------------------------
    // SMOOTH CONTINUOUS STATEFUL WING MOTION (ZERO PAUSE, ZERO BREAK!)
    // ------------------------------------------------------------------------
    float idleWingGrow = clamp(uIdleWingGrow, 0.0, 1.0);
    // Balanced descent near orb equator (frames rising lava, flapping wing & 3D arc cleanly!)
    float idleFullDrop = idleWingGrow * 0.44;

    float agentWingSwell = clamp(uAgentSwell, 0.0, 1.0);
    float meltSagSway = sin(uTime * 1.45) * 0.020 * agentWingSwell;
    float mx = gPos.x - meltSagSway;
    float meltDist = mx / 0.34;
    float ab1 = mx / 0.54;
    float ab2 = mx / 0.27;
    float centerLiquidSag = idleFullDrop + agentWingSwell * (0.18 * exp(-(ab1 * ab1)) + 0.28 * exp(-(ab2 * ab2)));
    float wingLiquidDroop = agentWingSwell * 0.032 * smoothstep(0.28, 0.76, gx);

    // Episodic eagle/kite wing-spread (6.8s cycle), gently cushioned during IDLE wave & Agent swell
    float cyc = mod(uTime, 6.8);
    float liftRaw = smoothstep(1.9, 2.85, cyc) * (1.0 - smoothstep(3.05, 4.15, cyc));
    float wristLift = liftRaw * liftRaw * (3.0 - 2.0 * liftRaw) * (1.0 - max(agentWingSwell, idleWingGrow) * 0.72);
    float spreadRaw = smoothstep(2.65, 3.65, cyc) * (1.0 - smoothstep(4.85, 6.35, cyc));
    float wingSpread = spreadRaw * spreadRaw * (3.0 - 2.0 * spreadRaw) * (1.0 - max(agentWingSwell, idleWingGrow) * 0.72);
    float glideSway = sin(uTime * 3.1) * 0.014 * wingSpread;

    // ------------------------------------------------------------------------
    // LANDMARK A: FIXED-DOME HINGED EAGLE CHROME VISOR
    // ------------------------------------------------------------------------
    float borderFit = clamp(uIdleBorderFit, 0.0, 1.0);
    float fixedOuterX = mix(0.855, 1.08, borderFit);
    float fixedOuterY = mix(0.875, 1.08, borderFit);
    vec2 oNorm = vec2(gPos.x / fixedOuterX, (gPos.y - mix(0.025, 0.0, borderFit)) / fixedOuterY);
    float outerD = (length(oNorm) - 1.0) * 0.86;

    float bellyCurveY0 = 0.410 + 0.014 * wristLift;
    float shD = (gx - 0.29) / 0.14;
    float shoulderHinge = (0.048 * wristLift + 0.072 * wingSpread) * exp(-(shD * shD));

    float wingCenterX = 0.54 + 0.09 * wingSpread;
    float wingWidthX = 0.18 + 0.04 * wingSpread;
    float wingDipAmp = 0.032 + 0.178 * wingSpread;
    float cd = (gx - wingCenterX) / wingWidthX;
    float cheekDip = -wingDipAmp * exp(-(cd * cd));
    float tipFlare = (0.012 + 0.115 * wingSpread) * safePow(max(gx - 0.36, 0.0) / 0.50, 1.45);

    // Sculptural balanced shallow glass meniscus at peak IDLE descent (never a sagging U-pouch!)
    float restCurveK = mix(0.285, 0.215, borderFit);
    float closeRoundBlend = smoothstep(0.08, 0.92, idleWingGrow);
    float wingCurveK = mix(restCurveK, -0.18, closeRoundBlend);
    float curveProfile = (gx * gx) * (0.72 + 0.28 * gx * gx);
    float bellyCurveY = bellyCurveY0 - wingCurveK * mix(gx * gx, curveProfile, closeRoundBlend)
                      + shoulderHinge + cheekDip - tipFlare
                      + glideSway * smoothstep(0.28, 0.78, gx)
                      - centerLiquidSag - wingLiquidDroop;
    float bellyD = bellyCurveY - gPos.y;
    float visorSdf = sMax(outerD, bellyD, mix(0.095, 0.056, borderFit) + agentWingSwell * 0.022 + idleWingGrow * 0.012);

    // Flush border seal in IDLE; framed glass margin during voice modes
    float outerEdgeLo = mix(0.956, 1.004, borderFit);
    float outerEdgeHi = mix(0.860, 0.990, borderFit);
    float visorMask = smoothstep(0.008, -0.006, visorSdf) * smoothstep(outerEdgeLo, outerEdgeHi, r);

    float vDistIn = max(-visorSdf, 0.0);
    float sideBroad = smoothstep(0.18, 0.74, gx) * smoothstep(0.80, 0.02, gPos.y);
    float brc = vDistIn / (0.042 + 0.010 * wingSpread + 0.016 * agentWingSwell + 0.008 * idleWingGrow);
    float src = vDistIn / (0.078 + 0.016 * wingSpread + 0.014 * agentWingSwell);
    float ssw = vDistIn / (0.215 + 0.032 * agentWingSwell + 0.025 * idleWingGrow);
    float bottomRimCore = exp(-(brc * brc)) * smoothstep(0.76, -0.06, gPos.y);
    float sideRimCore = exp(-(src * src)) * sideBroad;
    float softSilverWrap = exp(-(ssw * ssw)) * smoothstep(0.82, -0.04, gPos.y);
    float domeCenterSatin = smoothstep(0.36, 0.80, gPos.y) * smoothstep(0.72, 0.12, gx);
    float meltPoolDark = smoothstep(0.02, 0.18, vDistIn) * exp(-(meltDist * meltDist) * 1.15) * agentWingSwell * 0.38;

    float fZone = smoothstep(0.28, 0.44, gx) * smoothstep(0.86, 0.66, gx) * smoothstep(0.18, 0.56, wingSpread);
    float ff1 = (gPos.y - (bellyCurveY + 0.055 + 0.032 * wingSpread)) / 0.014;
    float ff2 = (gPos.y - (bellyCurveY + 0.118 + 0.062 * wingSpread)) / 0.016;
    float ff3 = (gPos.y - (bellyCurveY + 0.185 + 0.088 * wingSpread)) / 0.018;
    float featherFan = (
        exp(-(ff1 * ff1)) * 0.48 +
        exp(-(ff2 * ff2)) * 0.38 * smoothstep(0.34, 0.52, gx) +
        exp(-(ff3 * ff3)) * 0.28 * smoothstep(0.42, 0.60, gx)
    ) * fZone;

    vec3 wingValleyBase = mix(mix(inkBlack, glassCobalt, 0.24), mix(inkBlack, glassCobalt, 0.56), softSilverWrap * 0.56);
    float fiberRimGlow = 0.88 + 0.12 * furTip;
    vec3 visorCol = wingValleyBase;
    visorCol = mix(visorCol, smokeCol, smokeMask * (0.24 + 0.12 * idleWingGrow));

    float alg = vDistIn / 0.068;
    float amx = mx / 0.28;
    float agx = gx / 0.72;
    float agentLipGlow = exp(-(alg * alg)) * (
        exp(-(amx * amx)) * agentWingSwell * 1.15 +
        exp(-(agx * agx)) * idleWingGrow * 0.46
    );
    float tipCoreD = vDistIn / 0.042;
    float tipCoreX = mx / 0.19;
    float tipCoreGlow = exp(-(tipCoreD * tipCoreD)) * exp(-(tipCoreX * tipCoreX)) * agentWingSwell;

    visorCol = mix(visorCol, glassAzure, clamp((softSilverWrap * 0.42 + sideBroad * (0.30 + 0.20 * wingSpread) + idleWingGrow * softSilverWrap * 0.16 + agentLipGlow * 0.32), 0.0, 0.88));
    visorCol = mix(visorCol, mix(inkBlack, glassCore, 0.65), clamp(domeCenterSatin * 0.30 + meltPoolDark * 0.32, 0.0, 0.48));
    visorCol += glassIce * clamp((bottomRimCore * (0.94 + 0.14 * agentWingSwell + 0.06 * idleWingGrow) + sideRimCore * (0.68 + 0.22 * wingSpread) + featherFan * 1.18 + agentLipGlow * 0.52 + tipCoreGlow * 0.65) * fiberRimGlow, 0.0, 1.0);
    orbCol = mix(orbCol, visorCol, visorMask * mix(0.88, 0.80, idleWingGrow));

    // Read voice/duel energy & compute live lava reach early so User's pearl rides the crest
    float uRaw = clamp(uUserVoice * uLightningStrength, 0.0, 1.25);
    float aRaw = clamp(uAgentVoice * uLightningStrength, 0.0, 1.25);
    float leadE = max(uRaw, aRaw);
    float userGlow = clamp(uRaw, 0.0, 1.0);
    float agentGlow = clamp(aRaw, 0.0, 1.0);

    float hoverY = -0.465 + 0.012 * sin(uTime * 1.85);
    float haloRx = 0.245 + 0.036 * userGlow + 0.012 * agentGlow;
    float haloRy = 0.056 + 0.012 * userGlow + 0.005 * agentGlow;

    float topPow = clamp(max(agentGlow, userGlow * 0.62), 0.0, 1.0);
    float botPow = clamp(max(userGlow, agentGlow * 0.42), 0.0, 1.0);
    float liveTopCenterDrop = idleFullDrop + agentWingSwell * 0.46;
    float topAnchorCenter = bellyCurveY0 - liveTopCenterDrop;
    float botAnchorCenter = hoverY + haloRy * 0.78 + 0.008;
    float liveGap = max(topAnchorCenter - botAnchorCenter, 0.18);
    float maxTotalReach = max(liveGap - 0.13, 0.07);
    float botReach = 0.014 + safePow(botPow, 1.48) * 0.40;
    botReach = min(botReach, maxTotalReach);

    float topSwayX = mix(sin(uTime * 2.3 - 0.8) * 0.024 * topPow, meltSagSway, smoothstep(0.02, 0.25, agentWingSwell));
    float botSwayX = sin(uTime * 2.3 + 0.8) * 0.028 * botPow;
    float topApexY = topAnchorCenter;
    float botApexY = min(botAnchorCenter + botReach, topAnchorCenter - 0.125);

    // Clearer, crisper 3D pearl ball floating cleanly right above the small bottom wing
    float pearlRide = smoothstep(0.02, 0.22, botPow);
    float pearlR = 0.056 + 0.020 * userGlow + 0.008 * agentGlow;
    vec2 pearlCenter = mix(vec2(0.0, hoverY + 0.044), vec2(botSwayX, botApexY + 0.006), pearlRide);
    pearlCenter.y = min(pearlCenter.y, topAnchorCenter - pearlR - 0.068);

    // ------------------------------------------------------------------------
    // BOTTOM CURVED TRANSLUCENT GLASS LAVA (SAME LAVA RISES SMOOTHLY IN IDLE!)
    // ------------------------------------------------------------------------
    float rimIn = max(1.0 - r, 0.0);
    float bAng = atan(gPos.x, max(-gPos.y, 0.001));
    float bSpan = smoothstep(mix(-0.14, 0.26, idleWingGrow), mix(-0.68, -0.36, idleWingGrow), pos.y)
                * smoothstep(1.0, 0.985, r);
    float chx = gPos.x / mix(0.72, 0.88, idleWingGrow);
    float centerHeat = exp(-(chx * chx));

    float fireT = uTime * 1.08;
    float fWarp = fbm2D(vec2(bAng * 3.0, rimIn * 3.8 - fireT * 0.65));
    float fLayer1 = fbm2D(vec2(bAng * 4.4 + fWarp * 1.15, rimIn * 4.8 - fireT * 1.05));
    float fLayer2 = fbm2D(vec2(bAng * 8.0 - fWarp * 0.90, rimIn * 8.2 - fireT * 1.55));
    float flameNoise = clamp(fLayer1 * 0.66 + fLayer2 * 0.44, 0.0, 1.0);

    float flameReach = mix(0.205 + 0.170 * centerHeat, 0.56 + 0.30 * centerHeat, idleWingGrow);
    float flameField = clamp((1.0 - rimIn / max(flameReach, 0.01)) + (flameNoise - 0.36) * 0.95, 0.0, 1.0);
    float flameMask = smoothstep(0.16, 0.82, flameField) * bSpan;

    float lbD = rimIn / (0.082 + 0.032 * centerHeat + 0.085 * idleWingGrow);
    float lgD = rimIn / (0.265 + 0.095 * centerHeat + 0.18 * idleWingGrow);
    float lavaBed = exp(-(lbD * lbD)) * bSpan;
    float lavaGlow = exp(-(lgD * lgD)) * bSpan * 0.40;

    float fireHeat = clamp(flameField * 0.68 + lavaBed * 0.70 + flameNoise * 0.26 * lavaBed, 0.0, 1.0);
    vec3 fCrust  = mix(inkBlack, vec3(0.032, 0.042, 0.062), 0.35);
    vec3 fRed    = mix(vec3(0.160, 0.190, 0.240), glassCobalt, 0.42);
    vec3 fOrange = mix(vec3(0.420, 0.470, 0.545), glassAzure, 0.44);
    vec3 fGold   = mix(vec3(0.760, 0.810, 0.880), glassIce, 0.65);
    vec3 fHot    = mix(vec3(0.955, 0.975, 1.000), glassIce, 0.50);

    vec3 fireCol = mix(fCrust, fRed, smoothstep(0.08, 0.36, fireHeat));
    fireCol = mix(fireCol, fOrange, smoothstep(0.34, 0.64, fireHeat));
    fireCol = mix(fireCol, fGold, smoothstep(0.62, 0.86, fireHeat));
    fireCol = mix(fireCol, fHot, smoothstep(0.84, 0.98, fireHeat));

    orbCol += mix(fRed, fOrange, 0.62) * lavaGlow * 0.34;
    orbCol = mix(orbCol, fireCol, clamp(flameMask * 0.68 + lavaBed * 0.50, 0.0, 0.88));
    orbCol += fGold * safePow(clamp(lavaBed * (0.56 + 0.44 * flameNoise), 0.0, 1.0), 1.9) * 0.38;

    // ------------------------------------------------------------------------
    // LANDMARK B: SMALL BOTTOM EAGLE WING (FIXED SPAN, TRUE UP/DOWN FLAPPING!)
    // ------------------------------------------------------------------------
    float bwY = hoverY - 0.056 + 0.006 * sin(uTime * 1.55);
    float bwAx = abs(gPos.x);
    float bwHalfSpan = 0.49;
    float bwNormX = clamp(bwAx / bwHalfSpan, 0.0, 1.25);
    float bwSpan = max(1.0 - bwNormX * bwNormX, 0.0);

    float bwPivot = smoothstep(0.08, 0.28, bwNormX);
    float bwBeatPhase = uTime * 3.15;
    float bwArmWave = sin(bwBeatPhase - bwNormX * 1.25) + 0.22 * sin(bwBeatPhase * 2.0 - bwNormX * 2.1);
    float bwFlapY = bwArmWave * 0.118 * bwPivot * safePow(clamp(bwNormX, 0.0, 1.0), 1.12);
    float bwElbowD = (bwNormX - 0.48) / 0.22;
    float bwElbowBend = bwArmWave * 0.022 * exp(-(bwElbowD * bwElbowD));

    float bwDipD = (bwAx - 0.20) / 0.095;
    float bwBaseArch = 0.018 * (bwNormX * bwNormX) - 0.024 * exp(-(bwDipD * bwDipD));
    float bwTopY = bwY + 0.024 + bwBaseArch + bwFlapY + bwElbowBend;
    float bwThick = 0.068 * sqrt(bwSpan) + 0.018 * bwSpan;
    float bwBotY = bwTopY - bwThick;
    float bwMidY = 0.5 * (bwTopY + bwBotY);
    float bwHalfH = max(0.5 * bwThick, 0.0001);
    float bwDistEdge = bwHalfH - abs(gPos.y - bwMidY);
    float bwMask = smoothstep(1.0, 0.90, bwNormX) * smoothstep(-0.006, 0.006, bwDistEdge);

    float shadowD = length(vec2((gPos.x - pearlCenter.x * 0.22) / 0.36, (gPos.y - (bwY - 0.118)) / 0.044));
    float floatShadow = exp(-(shadowD * shadowD) * 1.55) * mix(0.36, 0.20, pearlRide);
    orbCol = mix(orbCol, inkBlack, floatShadow);

    float bwTopD = max(bwTopY - gPos.y, 0.0) / 0.015;
    float bwBotD = max(gPos.y - bwBotY, 0.0) / 0.020;
    float bwWrapD = max(bwDistEdge, 0.0) / 0.038;
    float bwTopRim = exp(-(bwTopD * bwTopD)) * bwMask;
    float bwBotRim = exp(-(bwBotD * bwBotD)) * bwMask;
    float bwSoftWrap = exp(-(bwWrapD * bwWrapD)) * bwMask;

    float bwFZone = smoothstep(0.24, 0.42, bwNormX) * smoothstep(0.96, 0.72, bwNormX) * bwMask;
    float bwF1d = (gPos.y - (bwTopY - 0.020)) / 0.0085;
    float bwF2d = (gPos.y - (bwTopY - 0.044)) / 0.0095;
    float bwF3d = (gPos.y - (bwTopY - 0.068)) / 0.0105;
    float bwFeatherFan = (
        exp(-(bwF1d * bwF1d)) * 0.58 +
        exp(-(bwF2d * bwF2d)) * 0.46 * smoothstep(0.36, 0.52, bwNormX) +
        exp(-(bwF3d * bwF3d)) * 0.34 * smoothstep(0.46, 0.64, bwNormX)
    ) * bwFZone;

    vec3 bwCol = mix(mix(inkBlack, glassCobalt, 0.22), mix(inkBlack, glassCobalt, 0.56), bwSoftWrap * 0.62);
    bwCol = mix(bwCol, smokeCol, smokeMask * 0.18);
    bwCol = mix(bwCol, glassAzure, clamp(bwSoftWrap * 0.44 + bwBotRim * 0.30, 0.0, 0.84));
    float bwPrx = (gPos.x - pearlCenter.x * 0.65) / 0.12;
    float bwPearlRefl = exp(-(bwPrx * bwPrx)) * bwTopRim * (0.45 + 0.35 * userGlow);
    bwCol += glassIce * clamp(bwTopRim * 0.94 + bwBotRim * 0.30 + bwFeatherFan * 1.12 + bwPearlRefl * 0.55, 0.0, 1.0);
    orbCol = mix(orbCol, bwCol, bwMask * 0.90);

    float bwAuraD = length(vec2(gPos.x / 0.44, (gPos.y - bwY) / 0.105));
    float bwAura = exp(-(bwAuraD * bwAuraD) * 2.1) * (0.16 + 0.14 * userGlow);
    orbCol += glassAzure * bwAura * 0.34;

    // Double-edge optical glass Fresnel rim (razor crisp on ANY dark/light mobile screen!)
    float rimTight = safePow(clamp(1.0 - ndv, 0.0, 1.0), 4.2);
    float rimSoft  = safePow(clamp(1.0 - ndv, 0.0, 1.0), 2.1);
    float topRimArc = smoothstep(-0.35, 0.85, pos.y);
    float botRimArc = smoothstep(0.15, -0.92, pos.y);
    orbCol += mix(glassAzure, glassIce, topRimArc) * rimTight * 0.86;
    orbCol += glassCobalt * rimSoft * (0.28 + 0.16 * botRimArc);

    // ------------------------------------------------------------------------
    // LANDMARK E: BOTTOM MAGNETIC DOME + BOLD 3-STRAND BIJLI ARC
    // ------------------------------------------------------------------------
    if (leadE > 0.012) {
        vec2 bp = pos.xy;
        float bAx = abs(bp.x);
        float outsideVisor = smoothstep(-0.003, 0.016, visorSdf);
        float aboveCradle = smoothstep(-0.74, -0.52, bp.y);
        float insideGlass = smoothstep(0.92, 0.78, r) * outsideVisor * aboveCradle;

        float hNormX = clamp(bAx / max(haloRx, 0.08), 0.0, 1.0);
        float botAnchorAtX = hoverY + haloRy * sqrt(max(1.0 - hNormX * hNormX, 0.0)) * 0.78 + 0.008;

        float botWidth = mix(0.14, 0.24, safePow(botPow, 1.12));
        float botDome = evalMagneticDome(bp, botAnchorAtX, botReach, 1.0, botWidth, botPow, uTime);

        // Pin bijli bolt cleanly from pearl top pole straight into wing's live dipping center tip
        vec2 topTipPt = vec2(topSwayX, topApexY + 0.006);
        vec2 botTipPt = pearlCenter + vec2(0.0, pearlR * 0.92);

        float gapDist = max(topTipPt.y - botTipPt.y, 0.04);
        float arcProximity = mix(0.55, 1.0, smoothstep(0.92, 0.16, gapDist));
        float bijliPower = smoothstep(0.10, 0.34, leadE) * arcProximity * clamp(0.70 + 0.40 * leadE, 0.0, 1.12);
        float bijliArc = evalBijliArc(bp, botTipPt, topTipPt, bijliPower, uTime);

        float bellyGlow = exp(-dot(bp * vec2(1.05, 0.88), bp * vec2(1.05, 0.88)) / 0.34) * leadE * 0.09;
        float avrd = max(visorSdf, 0.0) / 0.026;
        float archVoiceRim = exp(-(avrd * avrd)) * smoothstep(0.015, 0.22, topPow)
                           * smoothstep(0.40, 0.08, bAx) * outsideVisor * 0.62;

        float lum = clamp(botDome * 0.62 + bellyGlow + archVoiceRim, 0.0, 1.0) * insideGlass;
        vec3 glowCol = mix(glassAzure * 0.92, glassIce, smoothstep(0.18, 0.88, lum)) * (0.82 + 0.24 * furSpike);
        orbCol = mix(orbCol, glowCol, clamp(lum * 0.78, 0.0, 0.86));

        float bMask = clamp(bijliArc * insideGlass, 0.0, 1.0);
        vec3 bijliCol = mix(glassAzure, vec3(1.0, 1.0, 1.0), smoothstep(0.08, 0.62, bMask));
        orbCol += glassAzure * bMask * 0.42;
        orbCol = mix(orbCol, bijliCol, clamp(bMask * 0.98, 0.0, 1.0));
    }

    // ------------------------------------------------------------------------
    // USER'S FLOATING 3D BIOLUMINESCENT THEMED PLASMA PEARL BALL
    // ------------------------------------------------------------------------
    vec2 pVec = gPos - pearlCenter;
    float pDist = length(pVec);
    float pearlMask = smoothstep(pearlR + 0.005, pearlR - 0.004, pDist);
    vec2 pNormXY = pVec / max(pearlR, 0.001);
    vec3 pN = normalize(vec3(pNormXY, sqrt(max(1.0 - min(dot(pNormXY, pNormXY), 1.0), 0.001))));
    float pKey = clamp(dot(pN, normalize(vec3(-0.34, 0.60, 0.72))), 0.0, 1.0);
    float pSpec = safePow(max(dot(pN, normalize(vec3(-0.32, 0.64, 0.70))), 0.0), 16.0);
    float pearlCore = safePow(max(pN.z, 0.0), 2.0);
    float pFres = safePow(clamp(1.0 - pN.z, 0.0, 1.0), 2.8);
    vec3 pearlCol = mix(glassCobalt * 0.58, glassAzure, pKey * 0.72 + pearlCore * 0.28);
    pearlCol = mix(pearlCol, mix(glassIce, vec3(1.0), 0.72), clamp(pSpec * 1.10 + pFres * (0.42 + 0.16 * userGlow), 0.0, 1.0));
    float pad = pDist / (pearlR * 1.92);
    float pearlAura = exp(-(pad * pad)) * (0.24 + 0.36 * userGlow + 0.14 * agentGlow);
    orbCol += glassAzure * pearlAura * (0.44 + 0.24 * furTip);
    orbCol = mix(orbCol, pearlCol, pearlMask * 0.99);

    if (shedActive > 0.002) {
        float edgeFade = smoothstep(1.0, 0.82, r);
        orbCol *= 1.0 - shedShadow * 0.24 * edgeFade;
        orbCol += mix(glassAzure, glassIce, 0.58) * (shedSeam * 0.24 + shedCurl * 0.36) * (0.65 + 0.35 * (1.0 - ndv));
    }

    // Anti-aliased premultiplied alpha output (outside orb stays 100% transparent on ANY bg)
    float orbAlpha = 1.0 - smoothstep(1.0 - aa, 1.0 + aa, r);
    float dither = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5;
    vec3 outCol = clamp(orbCol + dither / 255.0, 0.0, 1.0);
    gl_FragColor = vec4(outCol * orbAlpha, orbAlpha);
}
"""

@Preview(name = "Master 3D Glass Orb GLES Preview")
@Composable
fun Master3DGlassOrbGlesPreview() {
    KoraTheme(darkTheme = true) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF040A1E)),
            contentAlignment = Alignment.Center,
        ) {
            VoxLiquidMetalOrbTest(
                voiceMode = OrbVoiceMode.BOTH,
                overrideProgress = 0.25f,
            )
        }
    }
}
