package com.alex.rusmap.core.data.photon

import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.osm.OsmTagLabels
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.Address
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.OsmRef
import com.alex.rusmap.core.domain.model.OsmType
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.provider.AutocompleteProvider
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.provider.SuggestRequest
import com.alex.rusmap.core.domain.search.TextNormalizer
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.TtlLruCache
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import java.util.Locale

/**
 * Search-as-you-type through a Photon-compatible API (`GET {base}api?q=…&limit=…&lat=…&lon=…`, GeoJSON answer), as run
 * by self-hosted Photon instances. The endpoint is configured by the user; nothing is shipped by default. Requests go
 * through the shared [HttpGateway] (identifying User-Agent, disk cache) and a per-host [RateLimiter] that fails fast
 * instead of queueing, so fast typing drops requests rather than building a backlog.
 */
class PhotonAutocompleteProvider(
    private val baseUrl: HttpUrl,
    private val http: HttpGateway,
    private val limiter: RateLimiter,
    private val cache: TtlLruCache<String, List<Place>> = TtlLruCache(maxEntries = 200, ttlMillis = CACHE_TTL_MS),
) : AutocompleteProvider {

    override val info: ProviderInfo = ProviderCatalog.PHOTON

    override suspend fun suggest(request: SuggestRequest): Outcome<List<Place>> {
        val query = TextNormalizer.sanitizeQuery(request.query)
        if (query.length < MIN_QUERY_LENGTH) return Outcome.Success(emptyList())
        val url = baseUrl.newBuilder()
            .addPathSegment("api")
            .addQueryParameter("q", query)
            .addQueryParameter("limit", request.limit.coerceIn(1, MAX_LIMIT).toString())
            .apply {
                request.near?.let { point ->
                    // Rounded (~1 km) so that small pans reuse cached answers and the exact position is not sent.
                    addQueryParameter("lat", "%.2f".format(Locale.ROOT, point.latitude))
                    addQueryParameter("lon", "%.2f".format(Locale.ROOT, point.longitude))
                }
            }
            .build()
        val key = url.toString()
        // A copy kept from an earlier answer: not live while the device is offline.
        cache.get(key)?.let { return Outcome.Success(it, http.cachedOrigin()) }
        return when (val answer = http.get(url, limiter)) {
            is Outcome.Failure -> answer
            is Outcome.Success -> {
                val response = answer.value
                if (response.code !in 200..299) return Outcome.Failure(AppError.Http(response.code))
                val places = try {
                    PhotonParser.parse(response.body, request.limit.coerceIn(1, MAX_LIMIT))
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

    companion object {
        const val MIN_QUERY_LENGTH = 3
        const val MAX_LIMIT = 10
        const val CACHE_TTL_MS = 6 * 60 * 60 * 1000L

        /** At most 2 requests per second per host, and never a queue longer than one interval. */
        const val MIN_INTERVAL_MS = 500L
        const val MAX_WAIT_MS = 500L
    }
}

/** Parses Photon GeoJSON (FeatureCollection of points with OSM properties); malformed features are skipped. */
object PhotonParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String, limit: Int = PhotonAutocompleteProvider.MAX_LIMIT): List<Place> {
        val root = json.parseToJsonElement(body) as? JsonObject ?: throw IllegalArgumentException("not a FeatureCollection")
        val features = root["features"] as? JsonArray ?: throw IllegalArgumentException("no features")
        return features.asSequence().mapNotNull { runCatching { toPlace(it.jsonObject) }.getOrNull() }.take(limit).toList()
    }

    private fun toPlace(feature: JsonObject): Place? {
        val coordinates = feature["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return null
        val longitude = (coordinates.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return null
        val latitude = (coordinates.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return null
        if (!GeoPoint.isValid(latitude, longitude)) return null
        val p = feature["properties"]?.jsonObject ?: return null
        fun text(key: String): String? = (p[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TEXT)
        val osmRef = OsmType.parse(text("osm_type"))?.let { type -> (p["osm_id"] as? JsonPrimitive)?.longOrNull?.let { OsmRef(type, it) } }
        val key = text("osm_key")
        val value = text("osm_value")
        val name = text("name")
        val road = text("street")
        val house = text("housenumber")
        val city = text("city")
        val formatted = listOfNotNull(
            listOfNotNull(road, house).joinToString(" ").takeIf { it.isNotEmpty() },
            text("district"),
            city,
            text("state"),
            text("country"),
        ).distinct().joinToString(", ").takeIf { it.isNotEmpty() }
        if (name == null && formatted == null) return null
        return Place(
            id = osmRef?.key ?: "photon:%.6f,%.6f".format(Locale.ROOT, latitude, longitude),
            names = PlaceNames(local = name ?: formatted),
            location = GeoPoint(latitude, longitude),
            typeLabel = OsmTagLabels.label(key, value),
            rawCategory = key,
            rawType = value,
            category = OsmTagLabels.category(key, value),
            address = Address(
                houseNumber = house,
                road = road,
                district = text("district"),
                city = city,
                region = text("state"),
                postcode = text("postcode"),
                country = text("country"),
                countryCode = text("countrycode")?.lowercase(Locale.ROOT),
                formatted = formatted,
            ),
            osmRef = osmRef,
            providerId = ProviderCatalog.PHOTON.id,
        )
    }

    private const val MAX_TEXT = 200
}
