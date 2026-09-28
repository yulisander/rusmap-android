package com.alex.rusmap.core.data.overpass

import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.osm.OsmTagLabels
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.OsmRef
import com.alex.rusmap.core.domain.model.OsmType
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PlaceContact
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.provider.PoiProvider
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.TtlLruCache
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
internal data class OverpassResponse(val elements: List<OverpassElement> = emptyList(), val remark: String? = null)

@Serializable
internal data class OverpassElement(
    val type: String,
    val id: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val center: OverpassCenter? = null,
    val tags: Map<String, String> = emptyMap(),
)

@Serializable
internal data class OverpassCenter(val lat: Double, val lon: Double)

/**
 * Optional Overpass API category search. Disabled by default: public Overpass instances ask apps not to
 * use them as a backend, so users must opt in (ideally with their own instance) in Settings → Поставщики.
 */
class OverpassPoiProvider(
    private val interpreterBaseUrl: HttpUrl,
    private val http: HttpGateway,
    private val limiter: RateLimiter,
    private val cache: TtlLruCache<String, List<Place>> = TtlLruCache(maxEntries = 50, ttlMillis = 30 * 60 * 1000L),
) : PoiProvider {
    override val info: ProviderInfo = ProviderCatalog.OVERPASS

    override suspend fun nearby(
        category: PoiCategory,
        center: GeoPoint,
        radiusMeters: Double,
        languages: List<String>,
        limit: Int,
    ): Outcome<List<Place>> {
        val url = interpreterBaseUrl.newBuilder()
            .addPathSegment("interpreter")
            .addQueryParameter("data", buildQuery(category, center, radiusMeters, limit.coerceIn(1, 100)))
            .build()
        val key = url.toString()
        // A copy kept from an earlier answer: not live while the device is offline.
        cache.get(key)?.let { return Outcome.Success(it, http.cachedOrigin()) }
        return when (val answer = http.get(url, limiter)) {
            is Outcome.Failure -> answer
            is Outcome.Success -> {
                val response = answer.value
                if (response.code !in 200..299) {
                    // 504 = server overloaded/timeout: treat like a rate limit so the UI suggests waiting.
                    return Outcome.Failure(if (response.code == 504) AppError.RateLimited(null) else AppError.Http(response.code))
                }
                val places = try {
                    parse(response.body)
                } catch (_: SerializationException) {
                    return Outcome.Failure(AppError.Parse)
                } catch (_: IllegalArgumentException) {
                    return Outcome.Failure(AppError.Parse)
                } ?: return Outcome.Failure(AppError.RateLimited(null))
                if (response.origin == DataOrigin.LIVE) cache.put(key, places) // a stale copy is not kept as fresh
                Outcome.Success(places, response.origin)
            }
        }
    }

    companion object {
        const val MIN_INTERVAL_MS = 5_000L
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

        /** Places this close are asked for on their own first, so that a dense area's limit does not drop the nearest. */
        const val INNER_RADIUS_METERS = 500.0

        /**
         * Overpass filters by a true radius (`around`), but its output limit takes any [limit] matches, not the nearest:
         * the places within [INNER_RADIUS_METERS] are output first, then up to [limit] from the whole circle (the
         * duplicates are dropped by the caller, which sorts by distance).
         */
        fun buildQuery(category: PoiCategory, center: GeoPoint, radiusMeters: Double, limit: Int): String {
            val point = "%.5f,%.5f".format(Locale.ROOT, center.latitude, center.longitude)
            fun within(meters: Double) =
                OsmTagLabels.overpassFilters(category).joinToString("") { "nwr$it(around:${meters.roundToInt()},$point);" }
            val inner = minOf(INNER_RADIUS_METERS, radiusMeters)
            return "[out:json][timeout:20];(${within(inner)});out center tags $limit;(${within(radiusMeters)});out center tags $limit;"
        }

        /** Returns null when Overpass reports a runtime error/timeout in `remark`. */
        internal fun parse(body: String): List<Place>? {
            val response = json.decodeFromString<OverpassResponse>(body)
            if (response.remark?.contains("error", ignoreCase = true) == true) return null
            return response.elements.mapNotNull { it.toPlace() }
        }

        private fun OverpassElement.toPlace(): Place? {
            val latitude = lat ?: center?.lat ?: return null
            val longitude = lon ?: center?.lon ?: return null
            if (!GeoPoint.isValid(latitude, longitude)) return null
            val osmType = OsmType.parse(type) ?: return null
            val (key, value) = listOf("amenity", "shop", "tourism", "railway", "highway", "public_transport")
                .firstNotNullOfOrNull { k -> tags[k]?.let { k to it } } ?: (null to null)
            val ref = OsmRef(osmType, id)
            return Place(
                id = ref.key,
                names = PlaceNames(
                    local = tags["name"],
                    russian = tags["name:ru"],
                    english = tags["name:en"],
                    korean = tags["name:ko"],
                    latin = tags["name:ko-Latn"],
                ),
                location = GeoPoint(latitude, longitude),
                typeLabel = OsmTagLabels.label(key, value, tags),
                rawCategory = key,
                rawType = value,
                category = OsmTagLabels.category(key, value),
                contact = PlaceContact(
                    phone = OsmTagLabels.safePhone(tags["phone"] ?: tags["contact:phone"]),
                    website = OsmTagLabels.safeWebUrl(tags["website"] ?: tags["contact:website"]),
                ),
                openingHours = tags["opening_hours"]?.take(300),
                wheelchair = tags["wheelchair"],
                cuisine = tags["cuisine"],
                osmRef = ref,
                providerId = ProviderCatalog.OVERPASS.id,
            )
        }
    }
}
