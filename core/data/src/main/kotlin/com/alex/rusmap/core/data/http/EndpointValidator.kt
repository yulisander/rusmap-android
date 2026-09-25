package com.alex.rusmap.core.data.http

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Validates user-entered provider base URLs (Settings → Поставщики). */
object EndpointValidator {
    sealed interface Result {
        data class Valid(val normalized: String) : Result
        data class Invalid(val reason: String) : Result
    }

    fun validate(raw: String): Result {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Result.Invalid("Укажите адрес")
        if (trimmed.length > 300) return Result.Invalid("Слишком длинный адрес")
        val url = trimmed.toHttpUrlOrNull() ?: return Result.Invalid("Некорректный адрес")
        if (url.scheme != "https") return Result.Invalid("Разрешены только адреса https://")
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            return Result.Invalid("Адрес не должен содержать логин или пароль")
        }
        if (url.query != null || url.fragment != null) return Result.Invalid("Адрес не должен содержать параметры")
        val normalized = url.toString().let { if (it.endsWith("/")) it else "$it/" }
        return Result.Valid(normalized)
    }

    /**
     * The optional autocomplete endpoint: empty means "off"; otherwise a regular endpoint that must not point at
     * Nominatim, whose usage policy forbids sending keystrokes (it stays submit-only).
     */
    fun validateAutocomplete(raw: String, nominatimUrl: String): Result {
        if (raw.isBlank()) return Result.Valid("")
        val result = validate(raw)
        if (result !is Result.Valid) return result
        // Hosts are compared without a trailing dot and case-insensitively ("nominatim.openstreetmap.org." is the same host).
        val host = result.normalized.toHttpUrlOrNull()?.host?.trimEnd('.')?.lowercase() ?: return Result.Invalid("Некорректный адрес")
        val configuredNominatim = nominatimUrl.trim().toHttpUrlOrNull()?.host?.trimEnd('.')?.lowercase()
        // The configured geocoder and every OSMF-run host (nominatim.openstreetmap.org and friends) are off limits.
        if (host == configuredNominatim || host == OSMF_DOMAIN || host.endsWith(".$OSMF_DOMAIN")) {
            return Result.Invalid("Nominatim запрещает автодополнение — укажите другой сервис")
        }
        return result
    }

    private const val OSMF_DOMAIN = "openstreetmap.org"
}
