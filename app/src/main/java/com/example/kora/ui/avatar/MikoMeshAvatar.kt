package com.example.kora.ui.avatar

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** Compose wrapper hosting the hardware-accelerated Miko 2D Mesh Avatar with motion triggers. */
@Composable
fun MikoMeshAvatar(
    speaking: Boolean,
    audioLevel: Float,
    expr: String = "normal",
    motion: String? = null,
    motionTrigger: Int = 0,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { ctx ->
            MikoAvatarView(ctx).also { it.tag = 0 }
        },
        update = { view ->
            view.isSpeaking = speaking
            view.audioLevel = audioLevel
            view.expr = expr
            val prevTrigger = (view.tag as? Int) ?: 0
            if (motion != null && motionTrigger != prevTrigger) {
                view.tag = motionTrigger
                view.playMotion(motion)
            }
        },
        modifier = modifier,
    )
}
