package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.RouteOptions
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.testing.FakeGeocoder
import com.alex.rusmap.core.domain.testing.FakePoiProvider
import com.alex.rusmap.core.domain.testing.FakeRouteProvider
import com.alex.rusmap.core.domain.testing.PoiCall
import com.alex.rusmap.core.domain.testing.testLRoute
import com.alex.rusmap.core.domain.testing.testPlace
import com.alex.rusmap.core.domain.usecase.NearbySearchUseCase
import com.alex.rusmap.core.domain.usecase.PlaceSearchResult
import com.alex.rusmap.core.domain.usecase.PlaceSearchUseCase
import com.alex.rusmap.core.domain.usecase.PlanRouteUseCase
import com.alex.rusmap.core.domain.usecase.SearchScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.math.cos
import kotlin.random.Random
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
    fun `nearby search keeps places up to 2 000 m away, nearest first`() = runTest {
        val centre = GeoPoint(37.5665, 126.9780)
        fun at(id: String, bearing: Double, meters: Double) =
            GeoMath.destination(centre, bearing, meters).let { testPlace(id, id, it.latitude, it.longitude) }
        val inside = at("1999", 45.0, 1_999.0)
        val edge = at("2000", 180.0, 2_000.0)
        val outside = at("2001", 270.0, 2_001.0)
        val close = at("50", 10.0, 50.0)
        val corner = at("corner", 45.0, 2_800.0) // a box query's corner
        assertEquals(1_999.0, GeoMath.distanceMeters(centre, inside.location), 1e-6)
        assertEquals(2_000.0, GeoMath.distanceMeters(centre, edge.location), 1e-6)
        assertEquals(2_001.0, GeoMath.distanceMeters(centre, outside.location), 1e-6)
        val provider = FakePoiProvider(result = Outcome.Success(listOf(outside, edge, corner, inside, close, close)))
        val result = assertIs<Outcome.Success<List<Place>>>(NearbySearchUseCase { provider }(PoiCategory.CAFE, centre))
        assertEquals(listOf("50", "1999", "2000"), result.value.map { it.id }, "within 2 000 m, nearest first, once each")
        assertEquals(PoiCall(PoiCategory.CAFE, centre, 2_000.0), provider.calls.single(), "the provider is asked around the point")
    }

    @Test
    fun `nearby search passes failures and the answer's origin through`() = runTest {
        val centre = GeoPoint(37.5665, 126.9780)
        val provider = FakePoiProvider(result = Outcome.Failure(AppError.Network))
        assertEquals(Outcome.Failure(AppError.Network), NearbySearchUseCase { provider }(PoiCategory.FUEL, centre))
        provider.result = Outcome.Success(listOf(testPlace("x", "АЗС", 37.567, 126.979)), DataOrigin.CACHED)
        assertEquals(DataOrigin.CACHED, assertIs<Outcome.Success<List<Place>>>(NearbySearchUseCase { provider }(PoiCategory.FUEL, centre)).origin)
    }

    @Test
    fun `the box around the search circle holds the whole circle`() {
        val centre = GeoPoint(37.5665, 126.9780)
        val box = GeoMath.boxAround(centre, 2_000.0)
        GeoMath.circle(centre, 2_000.0, 360).forEach { assertTrue(it in box, "$it") }
        assertEquals(2_000.0, GeoMath.distanceMeters(centre, GeoPoint(box.north, centre.longitude)), 0.5)
        assertEquals(2_000.0, GeoMath.distanceMeters(centre, GeoPoint(centre.latitude, box.east)), 5.0)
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

    private fun sides(box: BoundingBox): Pair<Double, Double> {
        val mid = box.center.latitude
        return GeoMath.distanceMeters(GeoPoint(box.south, box.west), GeoPoint(box.north, box.west)) to
            GeoMath.distanceMeters(GeoPoint(mid, box.west), GeoPoint(mid, box.east))
    }

    /** Metres from [point] to the nearest edge of [box], as a share of that direction's side. */
    private fun margin(box: BoundingBox, point: GeoPoint): Double {
        val metersPerDegreeLon = 111_320.0 * cos(Math.toRadians(box.center.latitude))
        val height = (box.north - box.south) * 111_320.0
        val width = (box.east - box.west) * metersPerDegreeLon
        return minOf(
            (box.north - point.latitude) * 111_320.0 / height,
            (point.latitude - box.south) * 111_320.0 / height,
            (box.east - point.longitude) * metersPerDegreeLon / width,
            (point.longitude - box.west) * metersPerDegreeLon / width,
        )
    }

    @Test
    fun `nearby area stays around the centre and between 3 and 50 km per side`() {
        val zoomedIn = PlaceSearchUseCase.nearbyArea(BoundingBox(37.5630, 126.9820, 37.5640, 126.9830))
        sides(zoomedIn).toList().forEach { assertEquals(PlaceSearchUseCase.MIN_NEARBY_SIDE_METERS, it, 30.0) }
        assertTrue(margin(zoomedIn, GeoPoint(37.5635, 126.9825)) >= 7.0 / 16 - 1e-6, "the centre moves by 1/16 of a side at most")

        val wholeCountry = PlaceSearchUseCase.nearbyArea(BoundingBox(33.0, 124.5, 38.7, 131.0))
        sides(wholeCountry).toList().forEach { assertEquals(PlaceSearchUseCase.MAX_NEARBY_SIDE_METERS, it, 500.0) }

        val city = BoundingBox(37.50, 126.90, 37.60, 127.05) // ~11 × 13 km: in range, only rounded up to the next step
        val snapped = PlaceSearchUseCase.nearbyArea(city)
        sides(snapped).toList().zip(sides(city).toList()).forEach { (area, visible) ->
            assertTrue(area >= visible * 0.999 && area <= visible * 1.19, "side $area m for a visible $visible m")
        }
        assertTrue(margin(snapped, city.center) >= 7.0 / 16 - 1e-6)

        val nearPole = PlaceSearchUseCase.nearbyArea(BoundingBox(89.99, -10.0, 90.0, 10.0))
        assertEquals(90.0, nearPole.north)
        assertTrue(nearPole.west >= -180.0 && nearPole.east <= 180.0)
    }

    @Test
    fun `nearby area stays the same after a small pan or zoom so a repeated search hits the cache`() {
        // QA-002: the bounded search box followed every pan (viewbox rounded to ~11 m), so the same search a few metres
        // away was never answered from the cache — offline it failed with «Нет соединения» instead.
        val street = PlaceSearchUseCase.nearbyArea(BoundingBox(37.5620, 126.9810, 37.5650, 126.9840))
        assertEquals(street, PlaceSearchUseCase.nearbyArea(street), "snapping a snapped area changes nothing (geo: links)")
        val grid = street.center
        val metersPerDegreeLon = 111_320.0 * cos(Math.toRadians(grid.latitude))
        fun view(centre: GeoPoint, halfMeters: Double) = BoundingBox(
            centre.latitude - halfMeters / 111_320.0,
            centre.longitude - halfMeters / metersPerDegreeLon,
            centre.latitude + halfMeters / 111_320.0,
            centre.longitude + halfMeters / metersPerDegreeLon,
        )
        for (north in listOf(-50.0, 0.0, 50.0)) {
            for (east in listOf(-50.0, 0.0, 50.0)) {
                val panned = GeoPoint(grid.latitude + north / 111_320.0, grid.longitude + east / metersPerDegreeLon)
                assertEquals(street, PlaceSearchUseCase.nearbyArea(view(panned, 150.0)), "a 50 m pan ($north, $east)")
                assertEquals(street, PlaceSearchUseCase.nearbyArea(view(panned, 450.0)), "zoomed out, still street level")
            }
        }
        // Zoomed out to ~4.4 and ~4.9 km: both round up to the same side.
        assertEquals(PlaceSearchUseCase.nearbyArea(view(grid, 2_200.0)), PlaceSearchUseCase.nearbyArea(view(grid, 2_450.0)))

        // A real move gives a new area around the new place.
        val moved = GeoPoint(grid.latitude + 1_000.0 / 111_320.0, grid.longitude)
        val there = PlaceSearchUseCase.nearbyArea(view(moved, 150.0))
        assertTrue(there != street)
        assertTrue(margin(there, moved) >= 7.0 / 16 - 1e-6)
    }

    @Test
    fun `a snapped nearby area never searches another region`() {
        val random = Random(33)
        repeat(2_000) {
            val latitude = random.nextDouble(-80.0, 80.0)
            val longitude = random.nextDouble(-179.0, 179.0)
            val halfLat = random.nextDouble(0.0005, 0.4)
            val halfLon = random.nextDouble(0.0005, 0.4)
            val visible = BoundingBox(latitude - halfLat, longitude - halfLon, latitude + halfLat, longitude + halfLon)
            val area = PlaceSearchUseCase.nearbyArea(visible)
            assertTrue(margin(area, visible.center) >= 7.0 / 16 - 1e-6, "$visible → $area")
            assertEquals(area, PlaceSearchUseCase.nearbyArea(area), "snapping twice changes nothing: $visible")
            val (height, width) = sides(area)
            assertTrue(height in 2_990.0..50_010.0 && width in 2_990.0..50_010.0, "$visible → $area")
        }
    }
}
