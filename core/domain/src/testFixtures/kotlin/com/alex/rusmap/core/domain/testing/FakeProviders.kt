package com.alex.rusmap.core.domain.testing

import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteCapabilities
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.provider.AutocompleteProvider
import com.alex.rusmap.core.domain.provider.Geocoder
import com.alex.rusmap.core.domain.provider.GeocoderCapabilities
import com.alex.rusmap.core.domain.provider.PoiProvider
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.provider.RouteProvider
import com.alex.rusmap.core.domain.provider.SearchRequest
import com.alex.rusmap.core.domain.provider.SuggestRequest

val FAKE_PROVIDER_INFO = ProviderInfo(
    id = "fake",
    displayName = "Тестовый поставщик",
    attribution = "© Test",
    termsUrl = "https://example.invalid/terms",
    limitations = "только для тестов",
)

fun testPlace(id: String, name: String, lat: Double, lon: Double, typeLabel: String? = null) = Place(
    id = id,
    names = PlaceNames(local = name),
    location = GeoPoint(lat, lon),
    typeLabel = typeLabel,
    providerId = "fake",
)

/**
 * Deterministic geocoder: answers from [searchResults]/[reverseResult] and records every call. Bounded requests are
 * answered from [boundedSearchResults] when set, like Nominatim answers `bounded=1` differently from a plain search.
 */
class FakeGeocoder(
    var searchResults: Outcome<List<Place>> = Outcome.Success(emptyList()),
    var reverseResult: Outcome<Place?> = Outcome.Success(null),
    override val capabilities: GeocoderCapabilities = GeocoderCapabilities(supportsAutocomplete = false, maxResults = 40),
    var boundedSearchResults: Outcome<List<Place>>? = null,
) : Geocoder {
    override val info: ProviderInfo = FAKE_PROVIDER_INFO
    val searchCalls = mutableListOf<SearchRequest>()
    val reverseCalls = mutableListOf<GeoPoint>()

    override suspend fun search(request: SearchRequest): Outcome<List<Place>> {
        searchCalls += request
        return boundedSearchResults?.takeIf { request.bounded && request.focusArea != null } ?: searchResults
    }

    override suspend fun reverse(point: GeoPoint, languages: List<String>): Outcome<Place?> {
        reverseCalls += point
        return reverseResult
    }
}

/** Records suggestion requests; stands in for an optional, user-configured autocomplete service. */
class FakeAutocompleteProvider(var result: Outcome<List<Place>> = Outcome.Success(emptyList())) : AutocompleteProvider {
    override val info: ProviderInfo = FAKE_PROVIDER_INFO.copy(
        id = "fake-autocomplete",
        displayName = "Тестовые подсказки",
        attribution = "Тестовая атрибуция подсказок",
    )
    val requests = mutableListOf<SuggestRequest>()

    override suspend fun suggest(request: SuggestRequest): Outcome<List<Place>> {
        requests += request
        return result
    }
}

/** One [FakePoiProvider.nearby] request. */
data class PoiCall(val category: PoiCategory, val center: GeoPoint, val radiusMeters: Double)

class FakePoiProvider(var result: Outcome<List<Place>> = Outcome.Success(emptyList())) : PoiProvider {
    override val info: ProviderInfo = FAKE_PROVIDER_INFO
    val calls = mutableListOf<PoiCall>()

    /** Answers per request when set (e.g. a cached search vs. a new one while offline); otherwise [result]. */
    var answer: ((PoiCall) -> Outcome<List<Place>>)? = null

    override suspend fun nearby(
        category: PoiCategory,
        center: GeoPoint,
        radiusMeters: Double,
        languages: List<String>,
        limit: Int,
    ): Outcome<List<Place>> {
        val call = PoiCall(category, center, radiusMeters)
        calls += call
        return answer?.invoke(call) ?: result
    }
}

class FakeRouteProvider(
    var result: Outcome<List<Route>> = Outcome.Success(emptyList()),
    var capabilitiesByMode: (TravelMode) -> RouteCapabilities = { mode ->
        RouteCapabilities(
            mode = mode,
            supported = mode != TravelMode.TRANSIT,
            supportsAlternatives = true,
            maxViaPoints = 3,
            supportedAvoidances = if (mode == TravelMode.CAR) setOf(Avoidance.TOLLS) else emptySet(),
            limitationNote = if (mode == TravelMode.TRANSIT) "Требуется поставщик данных" else null,
        )
    },
) : RouteProvider {
    override val info: ProviderInfo = FAKE_PROVIDER_INFO
    val requests = mutableListOf<RouteRequest>()

    override fun capabilities(mode: TravelMode): RouteCapabilities = capabilitiesByMode(mode)

    override suspend fun route(request: RouteRequest): Outcome<List<Route>> {
        requests += request
        return result
    }
}
