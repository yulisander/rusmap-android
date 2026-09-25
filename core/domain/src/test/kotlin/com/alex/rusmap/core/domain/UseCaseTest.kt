package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.RouteOptions
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.testing.FakePoiProvider
import com.alex.rusmap.core.domain.testing.FakeRouteProvider
import com.alex.rusmap.core.domain.testing.testLRoute
import com.alex.rusmap.core.domain.testing.testPlace
import com.alex.rusmap.core.domain.usecase.NearbySearchUseCase
import com.alex.rusmap.core.domain.usecase.PlanRouteUseCase
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
}
