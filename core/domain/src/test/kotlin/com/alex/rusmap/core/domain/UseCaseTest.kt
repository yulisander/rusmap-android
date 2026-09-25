package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.RouteOptions
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.testing.FakeGeocoder
import com.alex.rusmap.core.domain.testing.FakePoiProvider
import com.alex.rusmap.core.domain.testing.FakeRouteProvider
import com.alex.rusmap.core.domain.testing.testLRoute
import com.alex.rusmap.core.domain.testing.testPlace
import com.alex.rusmap.core.domain.usecase.NearbySearchUseCase
import com.alex.rusmap.core.domain.usecase.PlaceSearchResult
import com.alex.rusmap.core.domain.usecase.PlaceSearchUseCase
import com.alex.rusmap.core.domain.usecase.PlanRouteUseCase
import com.alex.rusmap.core.domain.usecase.SearchScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UseCaseTest {
    private val a = Waypoint(GeoPoint(37.55, 126.97), "A")
    private val b = Waypoint(GeoPoint(37.57, 126.99), "B")

    @Test
    fun `plan route returns normalised alternatives`() = runTest {
        val provider = FakeRouteProvider(result = Outcome.Success(listOf(testLRoute("slow", 900.0), testLRoute("fast", 300.0))))
        val result = PlanRouteUseCase { provider }(RouteRequest(a, b, mode = TravelMode.CAR))
        val routes = assertIs<Outcome.Success<List<com.alex.rusmap.core.domain.model.Route>>>(result).value
        assertEquals(listOf("fast", "slow"), routes.map { it.id })
        assertTrue(provider.requests.single().options.alternatives)
    }

    @Test
    fun `plan route refuses unsupported options instead of faking them`() = runTest {
        val provider = FakeRouteProvider()
        val useCase = PlanRouteUseCase { provider }
        val walkWithTolls = RouteRequest(a, b, mode = TravelMode.WALK, options = RouteOptions(avoid = setOf(Avoidance.TOLLS)))
        assertIs<AppError.InvalidInput>((useCase(walkWithTolls) as Outcome.Failure).error)
        assertIs<AppError.ProviderRequired>((useCase(RouteRequest(a, b, mode = TravelMode.TRANSIT)) as Outcome.Failure).error)
        val tooMany = RouteRequest(a, b, via = List(4) { Waypoint(GeoPoint(37.56, 126.98 + it * 0.001), "v$it") }, mode = TravelMode.CAR)
        assertIs<AppError.InvalidInput>((useCase(tooMany) as Outcome.Failure).error)
        assertIs<AppError.InvalidInput>((useCase(RouteRequest(a, a, mode = TravelMode.CAR)) as Outcome.Failure).error)
        assertTrue(provider.requests.isEmpty(), "no request must reach the provider")
    }

    @Test
    fun `plan route disables alternatives with via points and maps empty results to NoRoute`() = runTest {
        val provider = FakeRouteProvider(result = Outcome.Success(emptyList()))
        val via = listOf(Waypoint(GeoPoint(37.56, 126.98), "via"))
        val result = PlanRouteUseCase { provider }(RouteRequest(a, b, via = via, mode = TravelMode.BIKE))
        assertEquals(Outcome.Failure(AppError.NoRoute), result)
        assertFalse(provider.requests.single().options.alternatives)
    }

    @Test
    fun `nearby search sorts by distance and rejects huge areas`() = runTest {
        val ref = GeoPoint(37.5665, 126.9780)
        val near = testPlace("n", "Близко", 37.5670, 126.9785)
        val far = testPlace("f", "Далеко", 37.5800, 126.9900)
        val provider = FakePoiProvider(result = Outcome.Success(listOf(far, near, near)))
        val useCase = NearbySearchUseCase { provider }
        val small = BoundingBox(37.55, 126.96, 37.59, 127.00)
        val ok = assertIs<Outcome.Success<List<com.alex.rusmap.core.domain.model.Place>>>(useCase(PoiCategory.CAFE, small, ref))
        assertEquals(listOf("n", "f"), ok.value.map { it.id })

        val huge = BoundingBox(35.0, 125.0, 38.0, 130.0)
        assertTrue(GeoMath.distanceMeters(GeoPoint(35.0, 125.0), GeoPoint(38.0, 130.0)) > provider.maxAreaDiagonalMeters)
        val failure = assertIs<Outcome.Failure>(useCase(PoiCategory.CAFE, huge, ref))
        assertEquals(AppError.InvalidInput(NearbySearchUseCase.AREA_TOO_LARGE), failure.error)
        assertEquals(1, provider.calls.size)
    }

    // --- Place search: nearby first (field report: «кафе» in Seoul listed cafés in Belgrade and Vladivostok) ----------

    /** ~1 × 2 km around Myeongdong: a phone map zoomed to the user's location. */
    private val myeongdong = BoundingBox(37.5580, 126.9780, 37.5700, 126.9880)
    private val cafeNearby = testPlace("osm:N1", "카페개네", 37.5641, 126.9831, "Кафе")
    private val cafeFurther = testPlace("osm:N2", "Hollys Coffee", 37.5712, 126.9768, "Кафе")
    private val namesakeAbroad = testPlace("osm:W3", "Кафе", 43.1155, 131.8855)

    @Test
    fun `place search looks near the visible map first and sorts from its centre`() = runTest {
        val geocoder = FakeGeocoder(
            searchResults = Outcome.Success(listOf(namesakeAbroad)),
            boundedSearchResults = Outcome.Success(listOf(cafeFurther, cafeNearby, cafeFurther)),
        )
        val result = PlaceSearchUseCase { geocoder }("кафе", myeongdong)
        val found = assertIs<Outcome.Success<PlaceSearchResult>>(result).value
        assertEquals(listOf("osm:N1", "osm:N2"), found.places.map { it.id }, "nearest first, duplicates dropped")
        assertEquals(SearchScope.NEARBY, found.scope)
        assertFalse(found.nothingNearby)
        val request = geocoder.searchCalls.single()
        assertTrue(request.bounded, "the visible area restricts the search")
        assertEquals("кафе", request.query)
        assertTrue(cafeNearby.location in request.focusArea!!)
    }

    @Test
    fun `nearby places are listed from the user when the user is in the searched area`() = runTest {
        // Emulator QA: distances are shown from the user; sorting from the map centre listed 410 м, 480 м, 430 м.
        val user = GeoPoint(37.5712, 126.9768) // right next to cafeFurther, near the area's northern edge
        val geocoder = FakeGeocoder(boundedSearchResults = Outcome.Success(listOf(cafeNearby, cafeFurther)))
        val fromUser = assertIs<Outcome.Success<PlaceSearchResult>>(PlaceSearchUseCase { geocoder }("кафе", myeongdong, reference = user))
        assertEquals(listOf("osm:N2", "osm:N1"), fromUser.value.places.map { it.id })

        val farAway = GeoPoint(35.1796, 129.0756) // the user is in Busan, looking at Seoul: list from the map centre
        val fromCentre = assertIs<Outcome.Success<PlaceSearchResult>>(PlaceSearchUseCase { geocoder }("кафе", myeongdong, reference = farAway))
        assertEquals(listOf("osm:N1", "osm:N2"), fromCentre.value.places.map { it.id })
    }

    @Test
    fun `place search falls back to everywhere only when nothing is nearby`() = runTest {
        val moscow = testPlace("osm:R1", "Москва", 55.7558, 37.6173)
        val geocoder = FakeGeocoder(
            searchResults = Outcome.Success(listOf(moscow)),
            boundedSearchResults = Outcome.Success(emptyList()),
        )
        val result = assertIs<Outcome.Success<PlaceSearchResult>>(PlaceSearchUseCase { geocoder }("Москва", myeongdong))
        assertEquals(PlaceSearchResult(listOf(moscow), SearchScope.EVERYWHERE, nothingNearby = true), result.value)
        assertEquals(listOf(true, false), geocoder.searchCalls.map { it.bounded })
        assertEquals(myeongdong, geocoder.searchCalls.last().focusArea, "the visible area still ranks worldwide results")
    }

    @Test
    fun `place search everywhere or without a map area makes one unrestricted request`() = runTest {
        val geocoder = FakeGeocoder(
            searchResults = Outcome.Success(listOf(namesakeAbroad), DataOrigin.CACHED),
            boundedSearchResults = Outcome.Success(listOf(cafeNearby)),
        )
        val useCase = PlaceSearchUseCase { geocoder }
        val everywhere = assertIs<Outcome.Success<PlaceSearchResult>>(useCase("кафе", myeongdong, everywhere = true))
        assertEquals(PlaceSearchResult(listOf(namesakeAbroad), SearchScope.EVERYWHERE), everywhere.value)
        assertEquals(DataOrigin.CACHED, everywhere.origin)
        assertFalse(geocoder.searchCalls.single().bounded)
        assertEquals(myeongdong, geocoder.searchCalls.single().focusArea)

        geocoder.searchCalls.clear()
        val noArea = assertIs<Outcome.Success<PlaceSearchResult>>(useCase("кафе", null))
        assertEquals(SearchScope.EVERYWHERE, noArea.value.scope)
        assertFalse(noArea.value.nothingNearby)
        assertNull(geocoder.searchCalls.single().focusArea)
    }

    @Test
    fun `place search reports a failed nearby request instead of silently searching elsewhere`() = runTest {
        val geocoder = FakeGeocoder(
            searchResults = Outcome.Success(listOf(namesakeAbroad)),
            boundedSearchResults = Outcome.Failure(AppError.Network),
        )
        assertEquals(Outcome.Failure(AppError.Network), PlaceSearchUseCase { geocoder }("кафе", myeongdong))
        assertEquals(1, geocoder.searchCalls.size)
    }

    @Test
    fun `nearby area keeps the centre and stays between 3 and 50 km per side`() {
        fun sides(box: BoundingBox): Pair<Double, Double> {
            val mid = box.center.latitude
            return GeoMath.distanceMeters(GeoPoint(box.south, box.west), GeoPoint(box.north, box.west)) to
                GeoMath.distanceMeters(GeoPoint(mid, box.west), GeoPoint(mid, box.east))
        }
        val zoomedIn = PlaceSearchUseCase.nearbyArea(BoundingBox(37.5630, 126.9820, 37.5640, 126.9830))
        assertEquals(37.5635, zoomedIn.center.latitude, 1e-9)
        assertEquals(126.9825, zoomedIn.center.longitude, 1e-9)
        sides(zoomedIn).toList().forEach { assertEquals(PlaceSearchUseCase.MIN_NEARBY_SIDE_METERS, it, 30.0) }

        val wholeCountry = PlaceSearchUseCase.nearbyArea(BoundingBox(33.0, 124.5, 38.7, 131.0))
        sides(wholeCountry).toList().forEach { assertEquals(PlaceSearchUseCase.MAX_NEARBY_SIDE_METERS, it, 500.0) }

        val city = BoundingBox(37.50, 126.90, 37.60, 127.05) // ~11 × 13 km: already in range, unchanged
        val kept = PlaceSearchUseCase.nearbyArea(city)
        assertEquals(city.south, kept.south, 1e-9)
        assertEquals(city.west, kept.west, 1e-9)
        assertEquals(city.north, kept.north, 1e-9)
        assertEquals(city.east, kept.east, 1e-9)

        val nearPole = PlaceSearchUseCase.nearbyArea(BoundingBox(89.99, -10.0, 90.0, 10.0))
        assertEquals(90.0, nearPole.north)
        assertTrue(nearPole.west >= -180.0 && nearPole.east <= 180.0)
    }
}
