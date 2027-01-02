package com.example.kora

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import com.example.kora.core.KoraLog
import com.example.kora.core.KoraSettings
import com.example.kora.core.RecoveryManager
import com.example.kora.core.ShizukuHelper
import com.example.kora.core.WirelessAdbManager

class KoraApp : Application() {
    lateinit var settings: KoraSettings
        private set
    val deviceAccess by lazy { com.example.kora.device.AndroidDeviceAccess(this) { ShizukuHelper.shell } }
    @Volatile
    private var unlockedInitialized = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        val um = getSystemService(UserManager::class.java)
        if (um == null || um.isUserUnlocked) {
            initAfterUnlock()
        } else {
            // Defer credential-encrypted SharedPreferences until the user unlocks after reboot.
            registerReceiver(
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        runCatching { unregisterReceiver(this) }
                        initAfterUnlock()
                    }
                },
                IntentFilter(Intent.ACTION_USER_UNLOCKED),
            )
        }
    }

    private fun initAfterUnlock() {
        if (unlockedInitialized) return
        unlockedInitialized = true
        KoraLog.init(this)
        com.example.kora.core.KoraSounds.init(this)
        com.example.kora.core.AppAccessStore.init(this)
        settings = KoraSettings(this)
        ShizukuHelper.start(this)
        RecoveryManager.init(this)
        WirelessAdbManager.init(this)
        com.example.kora.mcp.KoraMcpServer.ensureLoaded(this)
    }

    companion object {
        @Volatile
        lateinit var instance: KoraApp
            private set

        @Volatile
        private var cachedNotifIcon: android.graphics.Bitmap? = null

        fun notificationLogo(context: android.content.Context): android.graphics.Bitmap? {
            cachedNotifIcon?.let { return it }
            val drawable = androidx.core.content.ContextCompat.getDrawable(
                context,
                R.mipmap.ic_launcher,
            ) ?: return null
            val size = (context.resources.displayMetrics.density * 48f).toInt().coerceIn(96, 256)
            val raw = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val rawCanvas = android.graphics.Canvas(raw)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(rawCanvas)

            val out = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(out)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            paint.shader = android.graphics.BitmapShader(
                raw,
                android.graphics.Shader.TileMode.CLAMP,
                android.graphics.Shader.TileMode.CLAMP,
            )
            val radius = size * 0.22f
            canvas.drawRoundRect(
                android.graphics.RectF(0f, 0f, size.toFloat(), size.toFloat()),
                radius,
                radius,
                paint,
            )
            raw.recycle()
            cachedNotifIcon = out
            return out
        }
    }
}
