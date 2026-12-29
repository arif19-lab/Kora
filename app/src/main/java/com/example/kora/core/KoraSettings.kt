package com.example.kora.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class KoraConfig(
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL,
    val voice: String = DEFAULT_VOICE,
    val customPrompt: String = "",
) {
    val isReady: Boolean get() = apiKey.isNotBlank()

    companion object {
        const val DEFAULT_MODEL = "gemini-4-live"
        const val DEFAULT_VOICE = "Kore"
        // Ordered to match Google AI Studio's official prebuilt voice lineup.
        val AVAILABLE_VOICES = listOf(
            "Zephyr", "Puck", "Charon", "Kore", "Fenrir", "Leda",
            "Orus", "Aoede", "Callirrhoe", "Autonoe", "Enceladus", "Iapetus",
            "Umbriel", "Algieba", "Despina", "Erinome", "Algenib", "Rasalgethi",
            "Laomedeia", "Achernar", "Alnilam", "Schedar", "Gacrux", "Pulcherrima",
            "Achird", "Zubenelgenubi", "Vindemiatrix", "Sadachbia", "Sadaltager", "Sulafat",
        )
        val AVAILABLE_MODELS = listOf("gemini-4-live", "gemini-2.5-flash-native-audio-preview-09-2025")
    }
}

class KoraSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("kora_settings", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(load())
    val config: StateFlow<KoraConfig> = _config.asStateFlow()

    private fun load(): KoraConfig = KoraConfig(
        apiKey = prefs.getString("api_key", "").orEmpty(),
        model = prefs.getString("model", KoraConfig.DEFAULT_MODEL).orEmpty().ifBlank { KoraConfig.DEFAULT_MODEL },
        voice = prefs.getString("voice", KoraConfig.DEFAULT_VOICE).orEmpty().ifBlank { KoraConfig.DEFAULT_VOICE },
        customPrompt = prefs.getString("custom_prompt", "").orEmpty(),
    )

    fun save(apiKey: String, model: String, voice: String, customPrompt: String) {
        val clean = KoraConfig(
            apiKey = apiKey.trim(),
            model = model.trim().ifBlank { KoraConfig.DEFAULT_MODEL },
            voice = voice.trim().ifBlank { KoraConfig.DEFAULT_VOICE },
            customPrompt = customPrompt.trim(),
        )
        prefs.edit()
            .putString("api_key", clean.apiKey)
            .putString("model", clean.model)
            .putString("voice", clean.voice)
            .putString("custom_prompt", clean.customPrompt)
            .apply()
        _config.value = clean
    }
}
