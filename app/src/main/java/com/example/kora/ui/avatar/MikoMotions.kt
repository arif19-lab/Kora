package com.example.kora.ui.avatar

import kotlin.math.max

/**
 * Port of ref_rustdesk's miko_motions.dart (mesh-avatar-studio motion.js + motions.js):
 * Keyframed reaction motions, idle choreographies, and Cubic Hermite interpolation.
 */
internal data class MikoMotionDef(
    val id: String,
    val label: String,
    val dur: Float,
    val idle: Boolean,
    val tracks: Map<String, List<FloatArray>>,
)

internal object MikoMotions {
    val additiveTracks = setOf(
        "angleX", "angleY", "angleZ",
        "bodyAngleX", "bodyAngleZ",
        "armAngle", "handAngle",
        "gazeX", "gazeY",
    )

    val faceTracks = setOf(
        "eyeOpen", "eyeOpenL", "eyeSmileL", "eyeSmile",
        "mouthOpen", "mouthForm", "blush", "browY", "browAngle",
    )

    val tapReactionIds = listOf("wink", "giggle", "tilt", "shy", "nod", "surprise")

    private fun k(vararg pairs: Pair<Float, Float>): List<FloatArray> =
        pairs.map { floatArrayOf(it.first, it.second) }

    val reactions: Map<String, MikoMotionDef> = mapOf(
        "nod" to MikoMotionDef(
            id = "nod", label = "Nod", dur = 1.7f, idle = false,
            tracks = mapOf(
                "angleY" to k(0f to 0f, 0.32f to -13f, 0.62f to 2f, 0.95f to -9f, 1.3f to 1f, 1.7f to 0f),
                "angleZ" to k(0f to 0f, 0.4f to -2f, 1.0f to -1f, 1.7f to 0f),
                "bodyAngleX" to k(0f to 0f, 0.5f to -1.5f, 1.7f to 0f),
                "eyeSmile" to k(0f to 0f, 0.3f to 0.45f, 1.3f to 0.45f, 1.7f to 0f),
                "eyeOpen" to k(0f to 1f, 0.3f to 0.72f, 1.3f to 0.72f, 1.7f to 1f),
                "mouthOpen" to k(0f to 0f, 0.3f to 0.12f, 1.3f to 0.12f, 1.7f to 0f),
                "mouthForm" to k(0f to 0f, 0.3f to -0.6f, 1.7f to -0.3f),
            ),
        ),
        "tilt" to MikoMotionDef(
            id = "tilt", label = "Head tilt", dur = 2.6f, idle = false,
            tracks = mapOf(
                "angleZ" to k(0f to 0f, 0.55f to 17f, 2.0f to 15f, 2.6f to 0f),
                "angleX" to k(0f to 0f, 0.6f to 8f, 2.0f to 7f, 2.6f to 0f),
                "angleY" to k(0f to 0f, 0.6f to 4f, 2.6f to 0f),
                "bodyAngleZ" to k(0f to 0f, 0.8f to 3f, 2.0f to 3f, 2.6f to 0f),
                "gazeX" to k(0f to 0f, 0.4f to 0.5f, 2.1f to 0.4f, 2.6f to 0f),
                "gazeY" to k(0f to 0f, 0.4f to 0.35f, 2.1f to 0.3f, 2.6f to 0f),
                "browAngle" to k(0f to 0f, 0.5f to -0.7f, 2.1f to -0.6f, 2.6f to 0f),
                "browY" to k(0f to 0f, 0.5f to 0.35f, 2.1f to 0.3f, 2.6f to 0f),
            ),
        ),
        "think" to MikoMotionDef(
            id = "think", label = "Thinking", dur = 3.6f, idle = false,
            tracks = mapOf(
                "angleX" to k(0f to 0f, 0.7f to -11f, 3.0f to -9f, 3.6f to 0f),
                "angleY" to k(0f to 0f, 0.7f to 9f, 3.0f to 8f, 3.6f to 0f),
                "angleZ" to k(0f to 0f, 0.8f to 6f, 3.0f to 5f, 3.6f to 0f),
                "gazeX" to k(0f to 0f, 0.35f to -0.8f, 3.1f to -0.7f, 3.6f to 0f),
                "gazeY" to k(0f to 0f, 0.35f to 0.7f, 3.1f to 0.6f, 3.6f to 0f),
                "handAngle" to k(0f to 0f, 0.6f to 3f, 3.0f to 3f, 3.6f to 0f),
                "fingerTap" to k(0f to 0f, 0.9f to 0f, 1.05f to 1f, 1.2f to 0f, 1.4f to 1f, 1.55f to 0f, 1.75f to 1f, 1.9f to 0f, 2.3f to 0f, 2.45f to 1f, 2.6f to 0f, 3.6f to 0f),
                "browY" to k(0f to 0f, 0.6f to 0.25f, 3.0f to 0.2f, 3.6f to 0f),
                "browAngle" to k(0f to 0f, 0.6f to -0.3f, 3.0f to -0.3f, 3.6f to 0f),
                "mouthForm" to k(0f to 0f, 0.6f to 0.4f, 3.6f to 0f),
            ),
        ),
        "giggle" to MikoMotionDef(
            id = "giggle", label = "Chuckle", dur = 2.2f, idle = false,
            tracks = mapOf(
                "eyeOpen" to k(0f to 1f, 0.2f to 0f, 1.8f to 0f, 2.2f to 1f),
                "eyeSmile" to k(0f to 0f, 0.2f to 1f, 1.8f to 1f, 2.2f to 0f),
                "mouthOpen" to k(0f to 0f, 0.2f to 0.5f, 0.45f to 0.32f, 0.7f to 0.55f, 0.95f to 0.34f, 1.2f to 0.5f, 1.8f to 0.3f, 2.1f to 0f),
                "mouthForm" to k(0f to 0f, 0.2f to -0.8f, 2.2f to -0.2f),
                "blush" to k(0f to 0f, 0.3f to 0.7f, 1.8f to 0.7f, 2.2f to 0.1f),
                "angleY" to k(0f to 0f, 0.2f to -5f, 0.45f to -1f, 0.7f to -6f, 0.95f to -2f, 1.2f to -5f, 1.6f to -2f, 2.2f to 0f),
                "angleZ" to k(0f to 0f, 0.3f to -6f, 1.8f to -5f, 2.2f to 0f),
                "bodyAngleZ" to k(0f to 0f, 0.25f to 2f, 0.5f to -1f, 0.75f to 2f, 1.0f to -1f, 1.3f to 1.5f, 2.2f to 0f),
                "browY" to k(0f to 0f, 0.3f to 0.3f, 1.8f to 0.3f, 2.2f to 0f),
            ),
        ),
        "surprise" to MikoMotionDef(
            id = "surprise", label = "Surprise", dur = 2.0f, idle = false,
            tracks = mapOf(
                "angleY" to k(0f to 0f, 0.12f to 10f, 0.5f to 6f, 1.5f to 5f, 2.0f to 0f),
                "angleX" to k(0f to 0f, 0.12f to -4f, 2.0f to 0f),
                "bodyAngleX" to k(0f to 0f, 0.15f to -4f, 1.5f to -3f, 2.0f to 0f),
                "eyeOpen" to k(0f to 1f, 0.1f to 1.25f, 1.5f to 1.2f, 2.0f to 1f),
                "browY" to k(0f to 0f, 0.1f to 1f, 1.5f to 0.9f, 2.0f to 0f),
                "mouthOpen" to k(0f to 0f, 0.12f to 0.6f, 1.4f to 0.45f, 2.0f to 0f),
                "mouthForm" to k(0f to 0f, 0.12f to 0.6f, 1.5f to 0.55f, 2.0f to 0f),
                "armAngle" to k(0f to 0f, 0.15f to -4f, 1.5f to -3f, 2.0f to 0f),
            ),
        ),
        "shy" to MikoMotionDef(
            id = "shy", label = "Shy", dur = 3.2f, idle = false,
            tracks = mapOf(
                "angleX" to k(0f to 0f, 0.6f to 14f, 2.6f to 12f, 3.2f to 0f),
                "angleY" to k(0f to 0f, 0.6f to -9f, 2.6f to -8f, 3.2f to 0f),
                "angleZ" to k(0f to 0f, 0.7f to -8f, 2.6f to -7f, 3.2f to 0f),
                "gazeX" to k(0f to 0f, 0.3f to 0.8f, 1.6f to 0.8f, 1.9f to -0.3f, 2.2f to 0.8f, 2.8f to 0.6f, 3.2f to 0f),
                "gazeY" to k(0f to 0f, 0.3f to -0.5f, 2.8f to -0.4f, 3.2f to 0f),
                "eyeOpen" to k(0f to 1f, 0.5f to 0.75f, 2.7f to 0.75f, 3.2f to 1f),
                "eyeSmile" to k(0f to 0f, 0.5f to 0.5f, 2.7f to 0.5f, 3.2f to 0f),
                "blush" to k(0f to 0f, 0.8f to 1f, 2.7f to 1f, 3.2f to 0f),
                "browAngle" to k(0f to 0f, 0.5f to -0.6f, 2.7f to -0.5f, 3.2f to 0f),
                "mouthForm" to k(0f to 0f, 0.5f to -0.4f, 3.2f to 0f),
                "handAngle" to k(0f to 0f, 0.8f to 4f, 2.6f to 4f, 3.2f to 0f),
            ),
        ),
        "no" to MikoMotionDef(
            id = "no", label = "Shake head", dur = 1.9f, idle = false,
            tracks = mapOf(
                "angleX" to k(0f to 0f, 0.2f to 13f, 0.45f to -13f, 0.7f to 12f, 0.95f to -10f, 1.2f to 5f, 1.5f to 0f),
                "angleY" to k(0f to 0f, 0.2f to -3f, 1.3f to -3f, 1.9f to 0f),
                "bodyAngleX" to k(0f to 0f, 0.3f to 1.5f, 0.6f to -1.5f, 0.9f to 1f, 1.3f to 0f),
                "eyeOpen" to k(0f to 1f, 0.15f to 0f, 1.4f to 0f, 1.9f to 1f),
                "eyeSmile" to k(0f to 0f, 0.15f to 1f, 1.4f to 1f, 1.9f to 0f),
                "browAngle" to k(0f to 0f, 0.2f to -0.5f, 1.4f to -0.5f, 1.9f to 0f),
            ),
        ),
        "wink" to MikoMotionDef(
            id = "wink", label = "Wink", dur = 2.0f, idle = false,
            tracks = mapOf(
                "angleZ" to k(0f to 0f, 0.35f to -13f, 1.5f to -12f, 2.0f to 0f),
                "angleX" to k(0f to 0f, 0.35f to 9f, 1.5f to 8f, 2.0f to 0f),
                "bodyAngleZ" to k(0f to 0f, 0.5f to -2f, 1.5f to -2f, 2.0f to 0f),
                "eyeOpenL" to k(0f to 1f, 0.25f to 1f, 0.4f to 0f, 1.4f to 0f, 1.6f to 1f),
                "eyeSmileL" to k(0f to 0f, 0.3f to 1f, 1.5f to 1f, 1.7f to 0f),
                "mouthOpen" to k(0f to 0f, 2.0f to 0f),
                "mouthForm" to k(0f to 0f, 0.35f to -0.8f, 2.0f to 0f),
                "blush" to k(0f to 0f, 0.4f to 0.5f, 1.6f to 0.5f, 2.0f to 0f),
            ),
        ),
        "greet" to MikoMotionDef(
            id = "greet", label = "Greeting", dur = 2.6f, idle = false,
            tracks = mapOf(
                "angleY" to k(0f to 0f, 0.7f to -18f, 1.2f to -17f, 1.9f to 2f, 2.6f to 0f),
                "bodyAngleX" to k(0f to 0f, 0.8f to 2f, 1.8f to 0f),
                "bodyAngleZ" to k(0f to 0f, 0.8f to 1.5f, 2.0f to 0f),
                "armAngle" to k(0f to 0f, 0.8f to 3f, 2.0f to 0f),
                "eyeOpen" to k(0f to 1f, 0.5f to 0f, 1.4f to 0f, 1.8f to 1f),
                "eyeSmile" to k(0f to 0f, 0.5f to 1f, 1.6f to 1f, 2.3f to 0.4f, 2.6f to 0f),
                "mouthOpen" to k(0f to 0f, 1.6f to 0f, 1.8f to 0.3f, 2.3f to 0.2f, 2.6f to 0f),
                "mouthForm" to k(0f to 0f, 1.6f to -0.8f, 2.6f to -0.3f),
                "blush" to k(0f to 0f, 1.6f to 0.3f, 2.6f to 0f),
            ),
        ),
    )

    val idles: Map<String, MikoMotionDef> = mapOf(
        "lookAround" to MikoMotionDef(
            id = "lookAround", label = "Look around", dur = 5.2f, idle = true,
            tracks = mapOf(
                "gazeX" to k(0f to 0f, 0.25f to -0.85f, 1.5f to -0.8f, 1.8f to 0.1f, 2.1f to 0.85f, 3.4f to 0.8f, 3.7f to 0f, 5.2f to 0f),
                "gazeY" to k(0f to 0f, 0.25f to 0.15f, 1.8f to 0.25f, 2.1f to 0.1f, 3.7f to 0f, 5.2f to 0f),
                "angleX" to k(0f to 0f, 0.7f to -20f, 1.6f to -18f, 2.5f to 19f, 3.5f to 17f, 4.4f to 0f, 5.2f to 0f),
                "angleY" to k(0f to 0f, 0.7f to 3f, 1.8f to 5f, 2.5f to 3f, 4.4f to 0f),
                "angleZ" to k(0f to 0f, 0.8f to 4f, 1.8f to 0f, 2.6f to -4f, 4.4f to 0f),
                "bodyAngleX" to k(0f to 0f, 1.0f to -4f, 2.8f to 4f, 4.6f to 0f),
                "bodyAngleZ" to k(0f to 0f, 1.0f to 1.5f, 2.8f to -1.5f, 4.6f to 0f),
                "handAngle" to k(0f to 0f, 1.0f to -2f, 2.8f to 2f, 4.6f to 0f),
                "browY" to k(0f to 0f, 0.5f to 0.35f, 3.6f to 0.3f, 4.4f to 0f),
                "breath" to k(0f to 0.2f, 0.6f to 0.85f, 3.6f to 0.7f, 4.6f to 0f, 5.2f to 0.1f),
            ),
        ),
        "glance" to MikoMotionDef(
            id = "glance", label = "Side glance", dur = 4.6f, idle = true,
            tracks = mapOf(
                "gazeX" to k(0f to 0f, 0.18f to 0.9f, 2.6f to 0.85f, 2.9f to 0.15f, 3.2f to 0f, 4.6f to 0f),
                "gazeY" to k(0f to 0f, 0.18f to 0.4f, 2.6f to 0.35f, 3.2f to 0f),
                "angleX" to k(0f to 0f, 0.6f to 13f, 2.6f to 11f, 3.6f to 0f),
                "angleY" to k(0f to 0f, 0.6f to 6f, 2.6f to 5f, 3.6f to 0f),
                "angleZ" to k(0f to 0f, 0.7f to -5f, 2.6f to -4f, 3.6f to 0f),
                "bodyAngleX" to k(0f to 0f, 1.0f to 2.5f, 2.8f to 2f, 4.0f to 0f),
                "eyeOpen" to k(0f to 1f, 0.3f to 1.06f, 2.5f to 1.05f, 2.8f to 0.85f, 3.4f to 1f),
                "browY" to k(0f to 0f, 0.4f to 0.4f, 2.5f to 0.35f, 3.4f to 0f),
                "browAngle" to k(0f to 0f, 0.4f to -0.2f, 2.5f to -0.2f, 3.4f to 0f),
                "breath" to k(0f to 0f, 0.5f to 0.6f, 2.6f to 0.55f, 3.8f to 0f, 4.6f to 0.3f),
            ),
        ),
        "sway" to MikoMotionDef(
            id = "sway", label = "Sway", dur = 7.0f, idle = true,
            tracks = mapOf(
                "bodyAngleZ" to k(0f to 0f, 1.6f to 6f, 3.4f to -6f, 5.2f to 5f, 7.0f to 0f),
                "bodyAngleX" to k(0f to 0f, 1.6f to 3f, 3.4f to -3f, 5.2f to 2.5f, 7.0f to 0f),
                "angleZ" to k(0f to 0f, 1.8f to -10f, 3.6f to 10f, 5.4f to -8f, 7.0f to 0f),
                "angleX" to k(0f to 0f, 1.8f to 6f, 3.6f to -6f, 5.4f to 5f, 7.0f to 0f),
                "angleY" to k(0f to 0f, 0.9f to 3f, 1.8f to 0f, 2.7f to 3f, 3.6f to 0f, 4.5f to 3f, 5.4f to 0f, 7.0f to 0f),
                "armAngle" to k(0f to 0f, 1.6f to 3f, 3.4f to -3f, 5.2f to 2f, 7.0f to 0f),
                "handAngle" to k(0f to 0f, 1.8f to -4f, 3.6f to 4f, 5.4f to -3f, 7.0f to 0f),
                "gazeX" to k(0f to 0f, 1.8f to -0.3f, 3.6f to 0.3f, 5.4f to -0.2f, 7.0f to 0f),
                "eyeOpen" to k(0f to 1f, 0.8f to 0.82f, 6.2f to 0.82f, 7.0f to 1f),
                "eyeSmile" to k(0f to 0f, 0.8f to 0.35f, 6.2f to 0.35f, 7.0f to 0f),
                "breath" to k(0f to 0f, 0.9f to 1f, 1.8f to 0f, 2.7f to 1f, 3.6f to 0f, 4.5f to 1f, 5.4f to 0f, 6.3f to 0.8f, 7.0f to 0f),
            ),
        ),
        "sigh" to MikoMotionDef(
            id = "sigh", label = "Sigh", dur = 5.6f, idle = true,
            tracks = mapOf(
                "breath" to k(0f to 0f, 1.3f to 1.25f, 1.9f to 1.25f, 3.6f to 0f, 5.6f to 0f),
                "angleY" to k(0f to 0f, 1.3f to 9f, 1.9f to 9f, 3.3f to -9f, 4.6f to -6f, 5.6f to 0f),
                "angleZ" to k(0f to 0f, 1.3f to -3f, 3.3f to 5f, 5.6f to 0f),
                "bodyAngleX" to k(0f to 0f, 1.3f to -2.5f, 3.3f to 2.5f, 5.6f to 0f),
                "bodyAngleZ" to k(0f to 0f, 1.9f to 1f, 3.3f to -1.5f, 5.6f to 0f),
                "armAngle" to k(0f to 0f, 1.3f to -2.5f, 3.3f to 2f, 5.6f to 0f),
                "gazeY" to k(0f to 0f, 1.2f to 0.4f, 2.0f to 0.3f, 3.2f to -0.4f, 4.8f to -0.2f, 5.6f to 0f),
                "eyeOpen" to k(0f to 1f, 1.0f to 0.95f, 1.9f to 0.6f, 3.4f to 0.6f, 4.6f to 0.78f, 5.6f to 1f),
                "browY" to k(0f to 0f, 1.3f to 0.35f, 3.2f to -0.2f, 5.6f to 0f),
                "browAngle" to k(0f to 0f, 1.9f to -0.4f, 4.6f to -0.35f, 5.6f to 0f),
            ),
        ),
        "doze" to MikoMotionDef(
            id = "doze", label = "Drowsy", dur = 7.2f, idle = true,
            tracks = mapOf(
                "eyeOpen" to k(0f to 1f, 1.8f to 0.78f, 3.2f to 0.62f, 4.5f to 0.55f, 4.75f to 1.1f, 5.6f to 1.05f, 7.2f to 1f),
                "angleY" to k(0f to 0f, 1.8f to -6f, 3.2f to -9f, 4.5f to -17f, 4.75f to 5f, 5.6f to 2f, 7.2f to 0f),
                "angleZ" to k(0f to 0f, 2.0f to 4f, 4.5f to 10f, 4.75f to -2f, 7.2f to 0f),
                "angleX" to k(0f to 0f, 4.5f to -4f, 4.75f to 3f, 5.4f to -6f, 6.2f to 5f, 7.2f to 0f),
                "bodyAngleZ" to k(0f to 0f, 4.5f to 3f, 4.8f to -2f, 7.2f to 0f),
                "bodyAngleX" to k(0f to 0f, 4.5f to 2f, 4.8f to -1.5f, 7.2f to 0f),
                "armAngle" to k(0f to 0f, 4.5f to 3f, 4.8f to -2f, 7.2f to 0f),
                "handAngle" to k(0f to 0f, 4.5f to 5f, 4.8f to -1f, 7.2f to 0f),
                "gazeY" to k(0f to 0f, 4.5f to -0.4f, 4.75f to 0.2f, 7.2f to 0f),
                "gazeX" to k(0f to 0f, 4.8f to 0f, 5.3f to -0.6f, 6.1f to 0.6f, 6.8f to 0f),
                "browY" to k(0f to 0f, 4.5f to -0.35f, 4.75f to 0.8f, 5.8f to 0.3f, 7.2f to 0f),
                "breath" to k(0f to 0f, 1.1f to 0.7f, 2.6f to 0f, 3.8f to 0.6f, 4.5f to 0.2f, 4.8f to 1.1f, 6.0f to 0.2f, 7.2f to 0f),
            ),
        ),
        "stretch" to MikoMotionDef(
            id = "stretch", label = "Stretch", dur = 6.2f, idle = true,
            tracks = mapOf(
                "angleZ" to k(0f to 0f, 1.3f to -22f, 2.3f to -21f, 3.8f to 20f, 4.8f to 19f, 6.2f to 0f),
                "angleY" to k(0f to 0f, 1.3f to 5f, 2.3f to 7f, 3.1f to -3f, 3.8f to 5f, 4.8f to 6f, 6.2f to 0f),
                "angleX" to k(0f to 0f, 1.3f to -5f, 3.8f to 5f, 6.2f to 0f),
                "bodyAngleZ" to k(0f to 0f, 1.3f to 4f, 3.8f to -4f, 6.2f to 0f),
                "bodyAngleX" to k(0f to 0f, 1.3f to -2f, 3.8f to 2f, 6.2f to 0f),
                "armAngle" to k(0f to 0f, 1.3f to 2f, 3.8f to -2f, 6.2f to 0f),
                "eyeOpen" to k(0f to 1f, 0.8f to 0.62f, 4.9f to 0.62f, 5.6f to 1f),
                "browAngle" to k(0f to 0f, 1.0f to -0.3f, 4.9f to -0.3f, 5.8f to 0f),
                "breath" to k(0f to 0f, 1.3f to 1.1f, 2.3f to 0.9f, 3.1f to 0.2f, 3.8f to 1.1f, 4.8f to 0.9f, 6.2f to 0f),
            ),
        ),
        "lean" to MikoMotionDef(
            id = "lean", label = "Peek", dur = 4.8f, idle = true,
            tracks = mapOf(
                "bodyAngleX" to k(0f to 0f, 0.9f to 6f, 3.4f to 6f, 4.4f to 0f),
                "bodyAngleZ" to k(0f to 0f, 0.9f to -3f, 3.4f to -3f, 4.4f to 0f),
                "angleX" to k(0f to 0f, 0.9f to 9f, 2.0f to 7f, 2.6f to 10f, 3.4f to 8f, 4.4f to 0f),
                "angleY" to k(0f to 0f, 0.9f to -6f, 3.4f to -5f, 4.4f to 0f),
                "angleZ" to k(0f to 0f, 0.9f to 10f, 2.2f to 12f, 3.4f to 9f, 4.4f to 0f),
                "armAngle" to k(0f to 0f, 0.9f to -3f, 3.4f to -3f, 4.4f to 0f),
                "handAngle" to k(0f to 0f, 0.9f to 3f, 3.4f to 3f, 4.4f to 0f),
                "gazeY" to k(0f to 0f, 0.6f to 0.45f, 3.4f to 0.4f, 4.2f to 0f),
                "gazeX" to k(0f to 0f, 1.5f to 0f, 1.8f to -0.3f, 2.3f to 0.2f, 2.8f to 0f, 4.2f to 0f),
                "eyeOpen" to k(0f to 1f, 0.6f to 1.1f, 3.4f to 1.08f, 4.2f to 1f),
                "browY" to k(0f to 0f, 0.6f to 0.45f, 3.4f to 0.4f, 4.2f to 0f),
                "browAngle" to k(0f to 0f, 0.6f to -0.3f, 3.4f to -0.3f, 4.2f to 0f),
                "blush" to k(0f to 0f, 1.2f to 0.25f, 3.4f to 0.25f, 4.4f to 0f),
                "breath" to k(0f to 0f, 0.8f to 0.8f, 3.4f to 0.6f, 4.4f to 0f, 4.8f to 0.2f),
            ),
        ),
        "hum" to MikoMotionDef(
            id = "hum", label = "Listen", dur = 5.6f, idle = true,
            tracks = mapOf(
                "angleY" to k(0f to 0f, 0.45f to -5f, 0.9f to 2f, 1.35f to -5f, 1.8f to 2f, 2.25f to -5f, 2.7f to 2f, 3.15f to -5f, 3.6f to 2f, 4.05f to -4f, 4.8f to 0f),
                "angleZ" to k(0f to 0f, 0.9f to 8f, 1.8f to -8f, 2.7f to 8f, 3.6f to -8f, 4.6f to 0f),
                "angleX" to k(0f to 0f, 0.9f to 4f, 1.8f to -4f, 2.7f to 4f, 3.6f to -4f, 4.6f to 0f),
                "bodyAngleZ" to k(0f to 0f, 0.9f to -3f, 1.8f to 3f, 2.7f to -3f, 3.6f to 3f, 4.6f to 0f),
                "bodyAngleX" to k(0f to 0f, 1.8f to 2f, 3.6f to -2f, 4.8f to 0f),
                "handAngle" to k(0f to 0f, 0.9f to 3f, 1.8f to -3f, 2.7f to 3f, 3.6f to -3f, 4.6f to 0f),
                "fingerTap" to k(0f to 0f, 0.45f to 1f, 0.9f to 0f, 1.35f to 1f, 1.8f to 0f, 2.25f to 1f, 2.7f to 0f, 3.15f to 1f, 3.6f to 0f, 5.6f to 0f),
                "gazeX" to k(0f to 0f, 0.9f to 0.3f, 1.8f to -0.3f, 2.7f to 0.3f, 3.6f to -0.3f, 4.6f to 0f),
                "eyeOpen" to k(0f to 1f, 0.4f to 0.72f, 4.6f to 0.72f, 5.3f to 1f),
                "eyeSmile" to k(0f to 0f, 0.4f to 0.55f, 4.6f to 0.55f, 5.3f to 0f),
                "blush" to k(0f to 0f, 0.8f to 0.3f, 4.6f to 0.3f, 5.6f to 0f),
                "browY" to k(0f to 0f, 0.5f to 0.25f, 4.6f to 0.25f, 5.4f to 0f),
                "breath" to k(0f to 0f, 0.9f to 0.9f, 1.8f to 0.2f, 2.7f to 0.9f, 3.6f to 0.2f, 4.6f to 0.8f, 5.6f to 0f),
            ),
        ),
        "waiting" to MikoMotionDef(
            id = "waiting", label = "Fidget", dur = 6.4f, idle = true,
            tracks = mapOf(
                "bodyAngleZ" to k(0f to 0f, 0.9f to 5f, 2.4f to 4f, 3.3f to -5f, 5.2f to -4f, 6.4f to 0f),
                "bodyAngleX" to k(0f to 0f, 0.9f to 3f, 3.3f to -3f, 5.2f to -2f, 6.4f to 0f),
                "angleZ" to k(0f to 0f, 1.0f to -6f, 2.4f to -4f, 3.4f to 6f, 5.2f to 5f, 6.4f to 0f),
                "angleX" to k(0f to 0f, 1.2f to -8f, 2.2f to 2f, 3.6f to 12f, 5.0f to 10f, 6.2f to 0f),
                "angleY" to k(0f to 0f, 1.2f to -3f, 2.2f to 2f, 3.6f to -2f, 6.2f to 0f),
                "armAngle" to k(0f to 0f, 0.9f to 3f, 3.3f to -3f, 5.2f to -2f, 6.4f to 0f),
                "handAngle" to k(0f to 0f, 1.2f to 3f, 3.4f to -3f, 6.4f to 0f),
                "fingerTap" to k(0f to 0f, 4.2f to 0f, 4.35f to 1f, 4.5f to 0f, 4.7f to 1f, 4.85f to 0f, 6.4f to 0f),
                "gazeX" to k(0f to 0f, 0.9f to -0.7f, 1.9f to -0.6f, 2.1f to 0f, 2.7f to 0f, 2.9f to 0.8f, 5.0f to 0.7f, 5.4f to 0f, 6.4f to 0f),
                "gazeY" to k(0f to 0f, 0.9f to -0.2f, 2.1f to 0f, 2.9f to 0.3f, 5.4f to 0f),
                "eyeOpen" to k(0f to 1f, 2.0f to 1f, 2.2f to 1.06f, 2.8f to 1.05f, 3.1f to 0.85f, 5.4f to 0.85f, 6.2f to 1f),
                "browAngle" to k(0f to 0f, 0.9f to -0.35f, 2.0f to -0.35f, 2.3f to 0f, 3.1f to -0.4f, 5.4f to -0.35f, 6.4f to 0f),
                "browY" to k(0f to 0f, 2.2f to 0.4f, 2.8f to 0.35f, 3.2f to 0f, 6.4f to 0f),
                "breath" to k(0f to 0.3f, 0.9f to 0.8f, 2.0f to 0.3f, 2.6f to 0.9f, 3.4f to 0.2f, 4.4f to 0.8f, 5.6f to 0f, 6.4f to 0.2f),
            ),
        ),
        "spaceOut" to MikoMotionDef(
            id = "spaceOut", label = "Daydream", dur = 7.4f, idle = true,
            tracks = mapOf(
                "gazeX" to k(0f to 0f, 1.4f to -0.55f, 4.8f to -0.6f, 5.6f to 0.1f, 7.0f to 0f),
                "gazeY" to k(0f to 0f, 1.4f to 0.6f, 4.8f to 0.55f, 5.6f to 0f, 7.0f to 0f),
                "angleX" to k(0f to 0f, 2.0f to -9f, 4.8f to -10f, 6.0f to 2f, 7.4f to 0f),
                "angleY" to k(0f to 0f, 2.0f to 7f, 4.8f to 8f, 6.0f to -2f, 7.4f to 0f),
                "angleZ" to k(0f to 0f, 2.0f to 9f, 4.8f to 11f, 6.0f to 2f, 7.4f to 0f),
                "bodyAngleZ" to k(0f to 0f, 2.2f to 3f, 4.8f to 3.5f, 6.4f to 0f),
                "bodyAngleX" to k(0f to 0f, 2.2f to -2f, 4.8f to -2f, 6.4f to 0f),
                "handAngle" to k(0f to 0f, 2.2f to 4f, 4.8f to 5f, 6.4f to 0f),
                "armAngle" to k(0f to 0f, 2.2f to 2f, 4.8f to 2f, 6.4f to 0f),
                "eyeOpen" to k(0f to 1f, 1.4f to 0.8f, 3.0f to 0.8f, 3.35f to 0.56f, 3.8f to 0.8f, 4.8f to 0.8f, 5.6f to 1.04f, 6.4f to 1f),
                "browY" to k(0f to 0f, 1.6f to 0.15f, 4.8f to 0.15f, 5.6f to 0.35f, 6.6f to 0f),
                "breath" to k(0f to 0f, 1.6f to 0.9f, 3.4f to 0f, 5.0f to 0.9f, 6.2f to 0.1f, 7.4f to 0f),
            ),
        ),
    )

    fun find(id: String): MikoMotionDef? = reactions[id] ?: idles[id]

    fun sampleTrack(keys: List<FloatArray>, t: Float): Float {
        if (keys.isEmpty()) return 0f
        if (t <= keys.first()[0]) return keys.first()[1]
        val n = keys.size - 1
        if (t >= keys[n][0]) return keys[n][1]
        var i = 0
        while (t > keys[i + 1][0]) i++
        val t0 = keys[i][0]
        val v0 = keys[i][1]
        val t1 = keys[i + 1][0]
        val v1 = keys[i + 1][1]
        fun tangent(j: Int): Float {
            if (j <= 0 || j >= n) return 0f
            return (keys[j + 1][1] - keys[j - 1][1]) / max(1e-5f, keys[j + 1][0] - keys[j - 1][0])
        }
        val h = max(1e-5f, t1 - t0)
        val u = (t - t0) / h
        val m0 = tangent(i) * h
        val m1 = tangent(i + 1) * h
        val u2 = u * u
        val u3 = u2 * u
        return (2f * u3 - 3f * u2 + 1f) * v0 +
            (u3 - 2f * u2 + u) * m0 +
            (-2f * u3 + 3f * u2) * v1 +
            (u3 - u2) * m1
    }
}
