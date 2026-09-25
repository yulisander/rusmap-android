package com.alex.rusmap.core.domain.provider

import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.IndoorBuilding
import com.alex.rusmap.core.domain.model.Panorama
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteCapabilities
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.ServiceAlert
import com.alex.rusmap.core.domain.model.TrafficSegment
import com.alex.rusmap.core.domain.model.TransitArrival
import com.alex.rusmap.core.domain.model.TransitItinerary
import com.alex.rusmap.core.domain.model.TransitStop
import com.alex.rusmap.core.domain.model.TravelMode
import java.time.Instant

/** Static description of a data provider for attribution/licence screens. */
data class ProviderInfo(
    val id: String,
    val displayName: String,
    /** Attribution text that must stay visible where the data is shown. */
    val attribution: String,
    val termsUrl: String,
    /** Russian summary of limits (rate, SLA, coverage). */
    val limitations: String,
)

data class GeocoderCapabilities(
    /** Whether keystroke autocomplete is allowed by the provider's usage policy. */
    val supportsAutocomplete: Boolean,
    val maxResults: Int,
)

data class SearchRequest(
    val query: String,
    /** Prefer (not restrict) results in this area — usually the visible map. */
    val focusArea: BoundingBox? = null,
    val languages: List<String> = DEFAULT_LANGUAGES,
    val limit: Int = 20,
    /** Only return results inside [focusArea] (ignored without one). */
    val bounded: Boolean = false,
) {
    companion object {
        /** Russian first, then Korean originals, then English. */
        val DEFAULT_LANGUAGES = listOf("ru", "ko", "en")
    }
}

/** Forward and reverse geocoding. */
interface Geocoder {
    val info: ProviderInfo
    val capabilities: GeocoderCapabilities

    suspend fun search(request: SearchRequest): Outcome<List<Place>>

    /** Returns `null` inside [Outcome.Success] when nothing is known at the point (e.g. open sea). */
    suspend fun reverse(point: GeoPoint, languages: List<String> = SearchRequest.DEFAULT_LANGUAGES): Outcome<Place?>
}

data class SuggestRequest(
    val query: String,
    /** Prefer results near this point (usually the map centre). */
    val near: GeoPoint? = null,
    val limit: Int = 6,
)

/**
 * Optional search-as-you-type service configured by the user. Only services whose terms allow keystroke queries may
 * back it — never Nominatim, whose usage policy forbids autocomplete (Nominatim stays submit-only).
 */
interface AutocompleteProvider {
    val info: ProviderInfo
    suspend fun suggest(request: SuggestRequest): Outcome<List<Place>>
}

/** Category search around the visible map area. */
interface PoiProvider {
    val info: ProviderInfo

    /** Maximum bbox diagonal the provider accepts, to avoid heavy queries. */
    val maxAreaDiagonalMeters: Double

    suspend fun nearby(
        category: PoiCategory,
        area: BoundingBox,
        languages: List<String> = SearchRequest.DEFAULT_LANGUAGES,
        limit: Int = 40,
    ): Outcome<List<Place>>
}

interface RouteProvider {
    val info: ProviderInfo
    fun capabilities(mode: TravelMode): RouteCapabilities
    suspend fun route(request: RouteRequest): Outcome<List<Route>>
}

/** Public transport itineraries, stops, arrivals and alerts (Korean transit needs a licensed provider). */
interface TransitProvider {
    val availability: FeatureAvailability
    suspend fun planItineraries(from: GeoPoint, to: GeoPoint, departure: Instant): Outcome<List<TransitItinerary>>
    suspend fun nearbyStops(point: GeoPoint, radiusMeters: Int): Outcome<List<TransitStop>>
    suspend fun arrivals(stopId: String): Outcome<List<TransitArrival>>
    suspend fun serviceAlerts(): Outcome<List<ServiceAlert>>
}

interface TrafficProvider {
    val availability: FeatureAvailability
    suspend fun trafficAlong(route: Route): Outcome<List<TrafficSegment>>
}

/** Street-level imagery (Roadview-like). */
interface PanoramaProvider {
    val availability: FeatureAvailability
    suspend fun nearest(point: GeoPoint, radiusMeters: Int): Outcome<Panorama?>
}

interface IndoorProvider {
    val availability: FeatureAvailability
    suspend fun buildings(): Outcome<List<IndoorBuilding>>
}
