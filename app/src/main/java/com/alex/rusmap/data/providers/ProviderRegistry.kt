package com.alex.rusmap.data.providers

import com.alex.rusmap.core.data.demo.DemoIndoorProvider
import com.alex.rusmap.core.data.demo.DemoPanoramaProvider
import com.alex.rusmap.core.data.demo.DemoTrafficProvider
import com.alex.rusmap.core.data.demo.DemoTransitProvider
import com.alex.rusmap.core.data.demo.ProviderRequired
import com.alex.rusmap.core.data.http.EndpointValidator
import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.nominatim.NominatimGeocoder
import com.alex.rusmap.core.data.osrm.OsrmRouteProvider
import com.alex.rusmap.core.data.overpass.OverpassPoiProvider
import com.alex.rusmap.core.data.photon.PhotonAutocompleteProvider
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.PoiSource
import com.alex.rusmap.core.domain.model.ProviderEndpoints
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.provider.AutocompleteProvider
import com.alex.rusmap.core.domain.provider.Geocoder
import com.alex.rusmap.core.domain.provider.IndoorProvider
import com.alex.rusmap.core.domain.provider.PanoramaProvider
import com.alex.rusmap.core.domain.provider.PoiProvider
import com.alex.rusmap.core.domain.provider.RouteProvider
import com.alex.rusmap.core.domain.provider.TrafficProvider
import com.alex.rusmap.core.domain.provider.TransitProvider
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.WallClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.ConcurrentHashMap

/** The active set of providers; demo implementations are only used when demo mode is on. */
data class Providers(
    val geocoder: Geocoder,
    val poi: PoiProvider,
    val routes: RouteProvider,
    val transit: TransitProvider,
    val traffic: TrafficProvider,
    val panorama: PanoramaProvider,
    val indoor: IndoorProvider,
    val styleBaseUrl: String,
    val demoMode: Boolean,
    /** Optional search-as-you-type service; null unless the user configured one (never Nominatim). */
    val autocomplete: AutocompleteProvider? = null,
)

/** Current providers; implemented by [ProviderRegistry] and by fakes in tests. */
interface ProviderSource {
    val providers: StateFlow<Providers>
    fun current(): Providers = providers.value
}

/**
 * Builds provider adapters from settings. Endpoints are user-configurable (policy requirement: services
 * must be switchable without an app update). Rate limiters are shared per host and survive rebuilds.
 */
class ProviderRegistry(
    settings: Flow<AppSettings>,
    private val http: HttpGateway,
    scope: CoroutineScope,
    private val wallClock: WallClock,
) : ProviderSource {
    private data class Key(val endpoints: ProviderEndpoints, val demoMode: Boolean, val poiSource: PoiSource)

    private val limiters = ConcurrentHashMap<String, RateLimiter>()

    override val providers: StateFlow<Providers> = settings
        .map { Key(it.endpoints, it.demoMode, it.poiSource) }
        .distinctUntilChanged()
        .map(::build)
        .stateIn(scope, SharingStarted.Eagerly, build(Key(ProviderEndpoints.DEFAULT, demoMode = false, PoiSource.NOMINATIM)))

    private fun limiter(url: HttpUrl, minIntervalMillis: Long, maxWaitMillis: Long = DEFAULT_MAX_WAIT_MS): RateLimiter =
        limiters.getOrPut("${url.host}#$minIntervalMillis#$maxWaitMillis") { RateLimiter(minIntervalMillis, maxWaitMillis) }

    private fun build(key: Key): Providers {
        val e = key.endpoints
        val defaults = ProviderEndpoints.DEFAULT
        val nominatimUrl = safeUrl(e.nominatimUrl, defaults.nominatimUrl)
        val nominatim = NominatimGeocoder(nominatimUrl, http, limiter(nominatimUrl, NominatimGeocoder.MIN_INTERVAL_MS))
        val routeEndpoints = mapOf(
            TravelMode.CAR to safeUrl(e.osrmCarUrl, defaults.osrmCarUrl),
            TravelMode.BIKE to safeUrl(e.osrmBikeUrl, defaults.osrmBikeUrl),
            TravelMode.WALK to safeUrl(e.osrmFootUrl, defaults.osrmFootUrl),
        )
        // One limiter per routing host (FOSSGIS serves all three profiles from the same host).
        val routeLimiter = limiter(routeEndpoints.getValue(TravelMode.CAR), OsrmRouteProvider.MIN_INTERVAL_MS)
        val routes = OsrmRouteProvider(routeEndpoints, http, routeLimiter)
        val poi: PoiProvider = when (key.poiSource) {
            PoiSource.NOMINATIM -> nominatim
            PoiSource.OVERPASS -> {
                val overpassUrl = safeUrl(e.overpassUrl, defaults.overpassUrl)
                OverpassPoiProvider(overpassUrl, http, limiter(overpassUrl, OverpassPoiProvider.MIN_INTERVAL_MS))
            }
        }
        val autocomplete = (EndpointValidator.validateAutocomplete(e.autocompleteUrl, nominatimUrl.toString()) as? EndpointValidator.Result.Valid)
            ?.normalized
            ?.takeIf { it.isNotEmpty() }
            ?.toHttpUrl()
            ?.let { url ->
                PhotonAutocompleteProvider(
                    url,
                    http,
                    limiter(url, PhotonAutocompleteProvider.MIN_INTERVAL_MS, PhotonAutocompleteProvider.MAX_WAIT_MS),
                )
            }
        return Providers(
            geocoder = nominatim,
            poi = poi,
            routes = routes,
            transit = if (key.demoMode) DemoTransitProvider(wallClock) else ProviderRequired.transit,
            traffic = if (key.demoMode) DemoTrafficProvider() else ProviderRequired.traffic,
            panorama = if (key.demoMode) DemoPanoramaProvider() else ProviderRequired.panorama,
            indoor = if (key.demoMode) DemoIndoorProvider() else ProviderRequired.indoor,
            styleBaseUrl = (EndpointValidator.validate(e.styleBaseUrl) as? EndpointValidator.Result.Valid)?.normalized
                ?: defaults.styleBaseUrl,
            demoMode = key.demoMode,
            autocomplete = autocomplete,
        )
    }

    private companion object {
        const val DEFAULT_MAX_WAIT_MS = 5_000L
    }

    private fun safeUrl(value: String, fallback: String): HttpUrl =
        ((EndpointValidator.validate(value) as? EndpointValidator.Result.Valid)?.normalized ?: fallback).toHttpUrl()
}
