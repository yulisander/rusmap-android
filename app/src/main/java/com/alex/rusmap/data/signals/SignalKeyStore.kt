package com.alex.rusmap.data.signals

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * The user's own key for the official traffic-signal API. Kept in one private file under `no_backup` (never in backups,
 * the JSON export, logs or the settings store) and only sent to the signal service's own host. [buildTimeKey] is an
 * optional key a developer passes to their own build (`-Prusmap.signalApiKey=…`, never committed); the one entered in
 * the app wins.
 */
class SignalKeyStore(private val file: File, private val buildTimeKey: String = "") {
    /** The key in use (null without one) and whether it was entered in the app (and can be removed there). */
    data class State(val key: String?, val enteredInApp: Boolean)

    private val saved = MutableStateFlow(read())

    val state: StateFlow<State> = saved.asStateFlow()

    /** The key in use, or null without one. */
    val key: Flow<String?> = saved.map { it.key }.distinctUntilChanged()

    private fun read(): State {
        val stored = normalize(runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull())
        return State(stored ?: normalize(buildTimeKey), enteredInApp = stored != null)
    }

    /** Stores [value] (null or blank removes the entered key). Returns false when it could not be written. */
    suspend fun save(value: String?): Boolean = withContext(Dispatchers.IO) {
        val key = normalize(value)
        try {
            if (key == null) {
                file.delete()
            } else {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(key)
                if (!tmp.renameTo(file)) throw IOException("rename failed")
            }
            saved.value = read()
            true
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    companion object {
        const val MAX_KEY_LENGTH = 512

        /** Keys are printable ASCII without spaces; anything else is not a key. */
        fun normalize(value: String?): String? =
            value?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_KEY_LENGTH && it.all { c -> c.code in 0x21..0x7e } }
    }
}
