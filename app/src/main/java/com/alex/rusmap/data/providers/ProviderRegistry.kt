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
import com.alex.rusmap.core.data.signal.DailyRequestBudget
import com.alex.rusmap.core.data.signal.NoSignalTileCache
import com.alex.rusmap.core.data.signal.NoStaticSignals
import com.alex.rusmap.core.data.signal.NoTrafficSignals
import com.alex.rusmap.core.data.signal.OverpassEndpoint
import com.alex.rusmap.core.data.signal.OverpassStaticSignalProvider
import com.alex.rusmap.core.data.signal.RequestCountStore
import com.alex.rusmap.core.data.signal.SeoulSignalProvider
import com.alex.rusmap.core.data.signal.SignalSiteCache
import com.alex.rusmap.core.data.signal.StaticSignalTileCache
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
import com.alex.rusmap.core.domain.provider.StaticSignalProvider
import com.alex.rusmap.core.domain.provider.TrafficProvider
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.provider.TransitProvider
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.WallClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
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
    /** Live traffic signal timing: a real source with the user's key, or none (never a demo). */
    val trafficSignals: TrafficSignalProvider = NoTrafficSignals,
    /** Where traffic lights stand (OpenStreetMap): positions only. */
    val staticSignals: StaticSignalProvider = NoStaticSignals,
)

/** Current providers; implemented by [ProviderRegistry] and by fakes in tests. */
interface ProviderSource {
    val providers: StateFlow<Providers>
    fun current(): Providers = providers.value
}

/**
 * What the traffic signal sources keep between runs: the live source's intersection list and the day's request count,
 * and the tiles of OpenStreetMap traffic lights.
 */
class SignalStorage(
    val sites: SignalSiteCache,
    val requestCounts: RequestCountStore,
    val staticTiles: StaticSignalTileCache = NoSignalTileCache,
)

/**
 * Builds provider adapters from settings. Endpoints are user-configurable (policy requirement: services
 * must be switchable without an app update). Rate limiters are shared per host and survive rebuilds.
 *
 * Traffic signals come from Seoul's T-DATA with the user's own key ([signalKey]); without one there is no source. In a
 * debug build a fake source for UI checks can be switched on ([debugSignals]); release builds have none.
 */
class ProviderRegistry(
    settings: Flow<AppSettings>,
    private val http: HttpGateway,
    scope: CoroutineScope,
    private val wallClock: WallClock,
    signalKey: Flow<String?> = flowOf(null),
    private val signalStorage: SignalStorage? = null,
    private val debugSignals: TrafficSignalProvider? = null,
) : ProviderSource {
    private data class Key(
        val endpoints: ProviderEndpoints,
        val demoMode: Boolean,
        val poiSource: PoiSource,
        val signalKey: String? = null,
        val signalDailyLimit: Int = AppSettings.DEFAULT_SIGNAL_DAILY_LIMIT,
    )

    private val limiters = ConcurrentHashMap<String, RateLimiter>()

    /** The key's limit of the latest settings, read by the one shared [signalBudget]. */
    @Volatile
    private var signalDailyLimit = AppSettings.DEFAULT_SIGNAL_DAILY_LIMIT

    /** Shared by every rebuilt signal provider, so that two of them never count the same day separately. */
    private val signalBudget: DailyRequestBudget? = signalStorage?.let { DailyRequestBudget({ signalDailyLimit }, it.requestCounts, wallClock) }

    override val providers: StateFlow<Providers> = combine(settings, signalKey) { s, apiKey ->
        Key(s.endpoints, s.demoMode, s.poiSource, apiKey, s.signalDailyLimit)
    }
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
                val overpassUrl = OverpassStaticSignalProvider.interpreterBase(safeUrl(e.overpassUrl, defaults.overpassUrl))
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
            trafficSignals = trafficSignals(key),
            staticSignals = staticSignals(e.overpassUrl),
        )
    }

    /**
     * OpenStreetMap traffic lights from the configured Overpass server (an address ending in `/interpreter` is the same
     * server). The public default is load-balanced over two servers, and one of them can be overloaded (HTTP 504 for
     * minutes): then the two are asked directly in turn. A server of the user's own is asked alone: the areas looked at
     * go to no other service.
     */
    private fun staticSignals(overpassUrl: String): StaticSignalProvider {
        val configured = OverpassStaticSignalProvider.interpreterBase(safeUrl(overpassUrl, ProviderEndpoints.DEFAULT.overpassUrl))
        val urls = listOf(configured) + if (configured.toString() == ProviderEndpoints.DEFAULT.overpassUrl) DEFAULT_OVERPASS_SERVERS.map { it.toHttpUrl() } else emptyList()
        return OverpassStaticSignalProvider(
            endpoints = urls.map { OverpassEndpoint(it, limiter(it, OverpassPoiProvider.MIN_INTERVAL_MS)) },
            http = http,
            tiles = signalStorage?.staticTiles ?: NoSignalTileCache,
            wallClock = wallClock,
        )
    }

    private fun trafficSignals(key: Key): TrafficSignalProvider {
        debugSignals?.let { return it }
        val apiKey = key.signalKey ?: return NoTrafficSignals
        val storage = signalStorage ?: return NoTrafficSignals
        val budget = signalBudget ?: return NoTrafficSignals
        signalDailyLimit = key.signalDailyLimit
        val url = SeoulSignalProvider.DEFAULT_BASE_URL.toHttpUrl()
        return SeoulSignalProvider(
            baseUrl = url,
            apiKey = apiKey,
            http = http,
            limiter = limiter(url, SeoulSignalProvider.MIN_INTERVAL_MS),
            sites = storage.sites,
            budget = budget,
            wallClock = wallClock,
        )
    }

    private companion object {
        const val DEFAULT_MAX_WAIT_MS = 5_000L

        /** The two servers behind the default public Overpass address (same service and terms). */
        val DEFAULT_OVERPASS_SERVERS = listOf("https://z.overpass-api.de/api/", "https://lz4.overpass-api.de/api/")
    }

    private fun safeUrl(value: String, fallback: String): HttpUrl =
        ((EndpointValidator.validate(value) as? EndpointValidator.Result.Valid)?.normalized ?: fallback).toHttpUrl()
}
