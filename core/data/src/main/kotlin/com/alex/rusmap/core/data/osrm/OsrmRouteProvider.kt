package com.alex.rusmap.core.data.osrm

import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteCapabilities
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.provider.RouteProvider
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.TtlLruCache
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl
import java.util.Locale

/**
 * OSRM HTTP API v5 adapter. Each travel mode has its own OSRM instance (FOSSGIS runs one per profile);
 * modes without an endpoint (public transport) are reported as unsupported, never approximated.
 */
class OsrmRouteProvider(
    private val endpoints: Map<TravelMode, HttpUrl>,
    private val http: HttpGateway,
    private val limiter: RateLimiter,
    override val info: ProviderInfo = ProviderCatalog.OSRM_FOSSGIS,
    private val cache: TtlLruCache<String, List<Route>> = TtlLruCache(maxEntries = 30, ttlMillis = CACHE_TTL_MS),
) : RouteProvider {

    override fun capabilities(mode: TravelMode): RouteCapabilities {
        val supported = mode in endpoints
        return RouteCapabilities(
            mode = mode,
            supported = supported,
            supportsAlternatives = supported,
            maxViaPoints = if (supported) MAX_VIA else 0,
            // Verified 2026-09-25: routing.openstreetmap.de answers `exclude=…` with
            // "InvalidValue: Exclude flag combination is not supported."
            supportedAvoidances = emptySet(),
            considersLiveTraffic = false,
            limitationNote = if (supported) {
                "Маршрут без учёта пробок. Исключение платных дорог, магистралей и паромов этим поставщиком не поддерживается."
            } else {
                "Для этого способа передвижения нужен отдельный поставщик данных."
            },
        )
    }

    override suspend fun route(request: RouteRequest): Outcome<List<Route>> {
        val base = endpoints[request.mode]
            ?: return Outcome.Failure(AppError.ProviderRequired("route:${request.mode.name.lowercase()}"))
        val coordinates = request.allWaypoints.joinToString(";") {
            "%.6f,%.6f".format(Locale.ROOT, it.point.longitude, it.point.latitude)
        }
        val alternatives = request.options.alternatives && request.via.isEmpty()
        val url = base.newBuilder()
            .addPathSegments("route/v1/driving")
            .addPathSegment(coordinates)
            .addQueryParameter("alternatives", alternatives.toString())
            .addQueryParameter("steps", "true")
            .addQueryParameter("overview", "full")
            .addQueryParameter("geometries", "polyline6")
            .addQueryParameter("annotations", "false")
            .build()
        val key = url.toString()
        // A copy kept from an earlier answer: not live while the device is offline.
        cache.get(key)?.let { routes ->
            val origin = http.cachedOrigin()
            return Outcome.Success(routes.map { it.copy(origin = origin) }, origin)
        }
        return when (val answer = http.get(url, limiter)) {
            is Outcome.Failure -> answer
            is Outcome.Success -> {
                val response = answer.value
                val parsed = try {
                    OsrmParser.parse(response.body, request.mode, info.id)
                } catch (_: SerializationException) {
                    return Outcome.Failure(if (response.code in 200..299) AppError.Parse else AppError.Http(response.code))
                } catch (_: IllegalArgumentException) {
                    return Outcome.Failure(if (response.code in 200..299) AppError.Parse else AppError.Http(response.code))
                }
                when (parsed) {
                    is OsrmParseResult.Error -> Outcome.Failure(parsed.error)
                    is OsrmParseResult.Routes -> {
                        if (response.code !in 200..299) return Outcome.Failure(AppError.Http(response.code))
                        if (response.origin == DataOrigin.LIVE) cache.put(key, parsed.routes) // a stale copy is not kept as fresh
                        Outcome.Success(parsed.routes.map { it.copy(origin = response.origin) }, response.origin)
                    }
                }
            }
        }
    }

    companion object {
        const val MAX_VIA = 3
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val MIN_INTERVAL_MS = 1_100L
    }
}
