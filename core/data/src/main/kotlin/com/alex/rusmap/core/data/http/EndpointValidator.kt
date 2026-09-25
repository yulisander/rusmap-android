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
}
