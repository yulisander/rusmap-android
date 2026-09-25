package com.alex.rusmap.platform

import android.content.Context
import android.speech.tts.TextToSpeech
import com.alex.rusmap.core.domain.route.VoiceAvailability
import com.alex.rusmap.core.domain.route.VoiceGuide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/** On-device Russian speech via the platform TextToSpeech engine (no network use by the app). */
class AndroidVoiceGuide(private val context: Context) : VoiceGuide {
    private val state = MutableStateFlow(VoiceAvailability.NOT_INITIALIZED)
    override val availability: StateFlow<VoiceAvailability> = state
    private var tts: TextToSpeech? = null

    override fun prepare() {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            val engine = tts
            state.value = when {
                status != TextToSpeech.SUCCESS || engine == null -> VoiceAvailability.UNAVAILABLE
                engine.setLanguage(RUSSIAN) < TextToSpeech.LANG_AVAILABLE -> VoiceAvailability.NO_RUSSIAN_VOICE
                else -> VoiceAvailability.READY
            }
        }
    }

    override fun speak(text: String) {
        if (state.value != VoiceAvailability.READY) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "rusmap-${text.hashCode()}")
    }

    override fun stop() {
        tts?.stop()
    }

    override fun release() {
        tts?.shutdown()
        tts = null
        state.value = VoiceAvailability.NOT_INITIALIZED
    }

    private companion object {
        val RUSSIAN: Locale = Locale.forLanguageTag("ru-RU")
    }
}
