package com.alex.rusmap.core.data.style

import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.LabelLanguage
import com.alex.rusmap.core.domain.util.RateLimiter
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/** A style ready to hand to MapLibre. */
sealed interface StyleLoad {
    data class Remote(val url: String, val json: String, val facts: StyleFacts, val origin: DataOrigin) : StyleLoad
    data class Unavailable(val url: String, val error: AppError) : StyleLoad
}

/** Source of map styles (the real loader, or a fake in view-model tests). */
fun interface StyleSource {
    /**
     * [palette]: repaint the provider's style with the RusMap colours; null keeps the provider's own colours. The
     * administrative boundaries are always RusMap's: the palette's, or [borders] without one.
     */
    suspend fun load(url: String, language: LabelLanguage, palette: MapPalette?, borders: BoundaryColors): StyleLoad
}

/**
 * Downloads a style JSON (through the cached API client, so it also works offline after the first
 * start), localises its labels, paints it with a [MapPalette] if asked (else only its borders) and extracts the facts
 * the map layer needs.
 */
class MapStyleLoader(private val http: HttpGateway) : StyleSource {
    /** Style hosts are user-configurable, so requests are paced per host even though OpenFreeMap has no limit. */
    private val limiters = ConcurrentHashMap<String, RateLimiter>()

    override suspend fun load(url: String, language: LabelLanguage, palette: MapPalette?, borders: BoundaryColors): StyleLoad {
        val httpUrl = url.toHttpUrlOrNull() ?: return StyleLoad.Unavailable(url, AppError.InvalidInput("style-url"))
        val limiter = limiters.getOrPut(httpUrl.host) { RateLimiter(MIN_INTERVAL_MS) }
        // The map shows its own offline banner: a fresh style from the cache is not marked as cached offline.
        return when (val answer = http.get(httpUrl, limiter, markCachedWhileOffline = false)) {
            is Outcome.Failure -> StyleLoad.Unavailable(url, answer.error)
            is Outcome.Success -> {
                val response = answer.value
                if (response.code !in 200..299) return StyleLoad.Unavailable(url, AppError.Http(response.code))
                val facts = runCatching { StyleInspector.inspect(response.body) }.getOrNull()
                    ?: return StyleLoad.Unavailable(url, AppError.Parse)
                val localized = StyleLocalizer.localize(response.body, language)
                val painted = palette?.let { StylePainter.paint(localized, it) } ?: StylePainter.borders(localized, borders)
                StyleLoad.Remote(url, painted, facts, response.origin)
            }
        }
    }

    private companion object {
        const val MIN_INTERVAL_MS = 1_000L
    }
}
