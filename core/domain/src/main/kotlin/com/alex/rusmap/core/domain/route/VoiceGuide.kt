package com.alex.rusmap.core.domain.route

import kotlinx.coroutines.flow.StateFlow

enum class VoiceAvailability { NOT_INITIALIZED, READY, NO_RUSSIAN_VOICE, UNAVAILABLE }

/** Voice instruction output (Android TextToSpeech in the app, a recording fake in tests). */
interface VoiceGuide {
    val availability: StateFlow<VoiceAvailability>

    /** Starts the engine lazily; safe to call repeatedly. */
    fun prepare()
    fun speak(text: String)
    fun stop()
    fun release()
}
