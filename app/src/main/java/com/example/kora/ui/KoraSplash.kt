package com.example.kora.ui

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import com.example.kora.R

private val SplashBackground = Color(0xFF020E14)

object KoraSplashPrefs {
    private const val PREF_FILE = "kora_settings"
    private const val KEY_ENABLED = "splash_video_enabled"

    fun isEnabled(context: android.content.Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREF_FILE, android.content.Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: android.content.Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREF_FILE, android.content.Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }
}

/**
 * Animated Responsive Video Splash Screen:
 * Plays `res/raw/splash_video.mp4` full-screen without cropping video content or leaving black bars.
 * Shows the video's exact first frame immediately until the first video frame renders, avoiding any black flash.
 */
@Composable
fun KoraSplash(onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val fade = remember { Animatable(1f) }
    var firstFrameRendered by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade.value }
            .background(SplashBackground)
            .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        private var mediaPlayer: MediaPlayer? = null
                        private var started = false

                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                            try {
                                val mp = MediaPlayer()
                                mediaPlayer = mp
                                val videoUri = Uri.parse("android.resource://${ctx.packageName}/${R.raw.splash_video}")
                                mp.setDataSource(ctx, videoUri)
                                mp.setSurface(Surface(surface))
                                mp.setOnInfoListener { _, what, _ ->
                                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                                        post { firstFrameRendered = true }
                                    }
                                    false
                                }
                                mp.setOnPreparedListener { player ->
                                    setTransform(null) // Responsive full-fill without cropping left/right content
                                    started = true
                                    player.start()
                                }
                                mp.setOnCompletionListener {
                                    onFinished()
                                }
                                mp.setOnErrorListener { _, _, _ ->
                                    onFinished()
                                    true
                                }
                                mp.prepareAsync()
                            } catch (_: Exception) {
                                onFinished()
                            }
                        }

                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                            mediaPlayer?.release()
                            mediaPlayer = null
                            return true
                        }

                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                            if (started && !firstFrameRendered) {
                                firstFrameRendered = true
                            }
                        }
                    }
                }
            },
        )
        if (!firstFrameRendered) {
            Image(
                painter = painterResource(R.drawable.splash_poster),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
