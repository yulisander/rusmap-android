package com.alex.rusmap.core.data.nominatim

import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.osm.OsmTagLabels
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.provider.Geocoder
import com.alex.rusmap.core.domain.provider.GeocoderCapabilities
import com.alex.rusmap.core.domain.provider.PoiProvider
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.provider.SearchRequest
import com.alex.rusmap.core.domain.search.TextNormalizer
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.TtlLruCache
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl
import java.util.Locale

/**
 * Nominatim adapter (forward/reverse geocoding and amenity search).
 *
 * Policy compliance: all calls share one [RateLimiter] (≥1 s spacing), answers are cached in memory
 * ([cache]) and on disk (HTTP cache), no keystroke autocomplete ([GeocoderCapabilities.supportsAutocomplete]
 * is false), and the base URL is configurable at runtime.
 */
class NominatimGeocoder(
    private val baseUrl: HttpUrl,
    private val http: HttpGateway,
    private val limiter: RateLimiter,
    private val cache: TtlLruCache<String, List<Place>> = TtlLruCache(maxEntries = 200, ttlMillis = CACHE_TTL_MS),
) : Geocoder, PoiProvider {

    override val info: ProviderInfo = ProviderCatalog.NOMINATIM
    override val capabilities = GeocoderCapabilities(supportsAutocomplete = false, maxResults = MAX_LIMIT)

    override suspend fun search(request: SearchRequest): Outcome<List<Place>> {
        val query = TextNormalizer.sanitizeQuery(request.query)
        if (query.length < MIN_QUERY_LENGTH) return Outcome.Failure(AppError.InvalidInput("query-too-short"))
        val bounded = request.bounded && request.focusArea != null
        val url = endpoint("search")
            .addQueryParameter("q", if (bounded) nearbyQuery(query) else query)
            .commonParams(request.languages)
            .addQueryParameter("limit", request.limit.coerceIn(1, MAX_LIMIT).toString())
            .apply {
                request.focusArea?.let { area ->
                    addQueryParameter("viewbox", area.toViewbox())
                    // Without it the viewbox is only a ranking hint and category words match names worldwide.
                    if (request.bounded) addQueryParameter("bounded", "1")
                }
            }
            .build()
        return fetch(url) { NominatimParser.parseSearch(it) }
    }

    override suspend fun reverse(point: GeoPoint, languages: List<String>): Outcome<Place?> {
        val url = endpoint("reverse")
            .addQueryParameter("lat", "%.6f".format(Locale.ROOT, point.latitude))
            .addQueryParameter("lon", "%.6f".format(Locale.ROOT, point.longitude))
            .addQueryParameter("zoom", "18")
            .commonParams(languages)
            .build()
        return when (val result = fetch(url) { body -> listOfNotNull(NominatimParser.parseReverse(body)) }) {
            is Outcome.Success -> Outcome.Success(result.value.firstOrNull(), result.origin)
            is Outcome.Failure -> result
        }
    }

    /**
     * The category as a hidden `[key=value]` filter followed by the coordinates of [center]: Nominatim then searches
     * *near* that point and answers with the nearest places first (checked against the public API: the nearest pharmacy
     * at Seoul City Hall was 318 m away, while the plain phrase `[pharmacy]` in the same box returned 40 pharmacies from
     * all over it, the nearest at 527 m). The box around the circle (`bounded=1`) keeps the answer near; places in its
     * corners are dropped by the caller.
     */
    override suspend fun nearby(
        category: PoiCategory,
        center: GeoPoint,
        radiusMeters: Double,
        languages: List<String>,
        limit: Int,
    ): Outcome<List<Place>> {
        val url = endpoint("search")
            .addQueryParameter("q", nearbyCategoryQuery(category, center))
            .commonParams(languages)
            .addQueryParameter("limit", limit.coerceIn(1, MAX_LIMIT).toString())
            .addQueryParameter("viewbox", GeoMath.boxAround(center, radiusMeters + VIEWBOX_MARGIN_METERS).toViewbox())
            .addQueryParameter("bounded", "1")
            .build()
        return fetch(url) { NominatimParser.parseSearch(it) }
    }

    private suspend fun fetch(url: HttpUrl, parse: (String) -> List<Place>): Outcome<List<Place>> {
        val key = url.toString()
        // A copy kept from an earlier answer: not live while the device is offline.
        cache.get(key)?.let { return Outcome.Success(it, http.cachedOrigin()) }
        return when (val answer = http.get(url, limiter)) {
            is Outcome.Failure -> answer
            is Outcome.Success -> {
                val response = answer.value
                if (response.code !in 200..299) return Outcome.Failure(AppError.Http(response.code))
                val places = try {
                    parse(response.body)
                } catch (_: SerializationException) {
                    return Outcome.Failure(AppError.Parse)
                } catch (_: IllegalArgumentException) {
                    return Outcome.Failure(AppError.Parse)
                }
                if (response.origin == DataOrigin.LIVE) cache.put(key, places) // a stale copy is not kept as fresh
                Outcome.Success(places, response.origin)
            }
        }
    }

    private fun endpoint(path: String): HttpUrl.Builder = baseUrl.newBuilder().addPathSegment(path)

    private fun HttpUrl.Builder.commonParams(languages: List<String>): HttpUrl.Builder = this
        .addQueryParameter("format", "jsonv2")
        .addQueryParameter("addressdetails", "1")
        .addQueryParameter("namedetails", "1")
        .addQueryParameter("extratags", "1")
        .addQueryParameter("accept-language", acceptLanguage(languages))

    companion object {
        const val MAX_LIMIT = 40
        const val MIN_QUERY_LENGTH = 2
        const val CACHE_TTL_MS = 6 * 60 * 60 * 1000L
        const val MIN_INTERVAL_MS = 1_100L

        fun acceptLanguage(languages: List<String>): String =
            languages.filter { it.matches(Regex("[a-zA-Z-]{2,10}")) }.distinct().mapIndexed { index, lang ->
                if (index == 0) lang else "$lang;q=${"%.1f".format(Locale.ROOT, (1.0 - index * 0.2).coerceAtLeast(0.1))}"
            }.joinToString(",").ifEmpty { "ru" }

        /**
         * Nominatim resolves «метро» (and «станция метро») to subway *track segments* — «2호선 · Железная дорога» —
         * rather than stations; nearby, these words are asked as the station phrase used by the «Станции» chip.
         */
        private val METRO_WORDS = setOf("метро", "станция метро", "станции метро", "метрополитен", "metro station", "subway station", "지하철역")

        internal fun nearbyQuery(query: String): String =
            if (TextNormalizer.normalize(query) in METRO_WORDS) OsmTagLabels.nominatimPhrase(PoiCategory.TRANSIT) else query

        /** Rounding the box to 4 decimals (up to 6 m) must not cut off the edge of the circle. */
        private const val VIEWBOX_MARGIN_METERS = 25.0

        /** E.g. `[amenity=pharmacy] 37.56630,126.97790` (latitude first, about 1 m precision). */
        internal fun nearbyCategoryQuery(category: PoiCategory, center: GeoPoint): String =
            "[${OsmTagLabels.osmTag(category)}] " +
                "%.5f,%.5f".format(Locale.ROOT, center.latitude, center.longitude)

        /** Rounded so small pans reuse cached answers; order: west,north,east,south. */
        fun BoundingBox.toViewbox(): String =
            listOf(west, north, east, south).joinToString(",") { "%.4f".format(Locale.ROOT, it) }
    }
}
