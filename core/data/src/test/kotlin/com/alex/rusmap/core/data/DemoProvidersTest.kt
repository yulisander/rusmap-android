package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.demo.DemoFixtures
import com.alex.rusmap.core.data.demo.DemoIndoorProvider
import com.alex.rusmap.core.data.demo.DemoPanoramaProvider
import com.alex.rusmap.core.data.demo.DemoTrafficProvider
import com.alex.rusmap.core.data.demo.DemoTransitProvider
import com.alex.rusmap.core.data.demo.ProviderRequired
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.TransitVehicle
import com.alex.rusmap.core.domain.testing.testLRoute
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoProvidersTest {
    private val clockMillis = Instant.parse("2026-09-25T09:00:00Z").toEpochMilli()
    private val transit = DemoTransitProvider { clockMillis }
    private val from = GeoPoint(37.5547, 126.9707)
    private val to = GeoMath.destination(from, 30.0, 6000.0)

    @Test
    fun `demo itineraries are deterministic, contiguous and tagged as demo`() = runTest {
        val departure = Instant.ofEpochMilli(clockMillis)
        val first = (transit.planItineraries(from, to, departure) as Outcome.Success)
        val second = (transit.planItineraries(from, to, departure) as Outcome.Success)
        assertEquals(first, second)
        assertEquals(DataOrigin.DEMO, first.origin)
        assertEquals(3, first.value.size)
        first.value.forEach { itinerary ->
            assertEquals(DataOrigin.DEMO, itinerary.origin)
            assertTrue(itinerary.departure >= departure)
            itinerary.legs.zipWithNext().forEach { (x, y) -> assertTrue(y.departure >= x.arrival) }
            itinerary.legs.filter { it.vehicle != TransitVehicle.WALK }.forEach { leg ->
                assertTrue(leg.line!!.longName.startsWith("Демо"), leg.line!!.longName)
            }
        }
        assertEquals(first.value.sortedBy { it.arrival }, first.value)
        val short = (transit.planItineraries(from, GeoMath.destination(from, 0.0, 300.0), departure) as Outcome.Success).value
        assertEquals(listOf(TransitVehicle.WALK), short.single().legs.map { it.vehicle })
    }

    @Test
    fun `demo stops, arrivals and alerts are clearly fictional`() = runTest {
        val stops = (transit.nearbyStops(from, 1000) as Outcome.Success).value
        assertEquals(4, stops.size)
        assertTrue(stops.all { it.name.startsWith("Демо") && it.origin == DataOrigin.DEMO })
        assertTrue(stops.zipWithNext().all { (x, y) -> GeoMath.distanceMeters(from, x.location) <= GeoMath.distanceMeters(from, y.location) })
        val arrivals = (transit.arrivals("demo-stop-central") as Outcome.Success).value
        assertEquals(4, arrivals.size)
        assertTrue(arrivals.all { it.arrivesAt >= Instant.ofEpochMilli(clockMillis) && it.origin == DataOrigin.DEMO })
        assertEquals(arrivals.sortedBy { it.arrivesAt }, arrivals)
        assertIs<Outcome.Failure>(transit.arrivals("real-stop"))
        val alerts = (transit.serviceAlerts() as Outcome.Success).value
        assertTrue(alerts.isNotEmpty() && alerts.all { it.title.startsWith("ДЕМО") && it.origin == DataOrigin.DEMO })
        assertEquals(FeatureAvailability.DemoOnly, transit.availability)
    }

    @Test
    fun `demo traffic covers the route deterministically`() = runTest {
        val route = testLRoute()
        val segments = (DemoTrafficProvider().trafficAlong(route) as Outcome.Success).value
        assertTrue(segments.size >= 7)
        assertEquals(route.geometry.first(), segments.first().geometry.first())
        assertEquals(route.geometry.last(), segments.last().geometry.last())
        assertTrue(segments.all { it.origin == DataOrigin.DEMO })
        assertEquals(segments, (DemoTrafficProvider().trafficAlong(route) as Outcome.Success).value)
    }

    @Test
    fun `demo panorama is synthetic and demo indoor building is not anchored to a real place`() = runTest {
        val pano = (DemoPanoramaProvider().nearest(from, 50) as Outcome.Success).value!!
        assertTrue(pano.synthetic)
        assertEquals(DataOrigin.DEMO, pano.origin)
        val building = (DemoIndoorProvider().buildings() as Outcome.Success).value.single()
        assertNull(building.location)
        assertEquals(listOf(-1, 1, 2), building.floors.map { it.level })
        assertTrue(building.name.startsWith("Демо"))
        assertEquals(DataOrigin.DEMO, building.origin)
        assertEquals(4, DemoFixtures.transitLines.size)
    }

    @Test
    fun `provider-required implementations never return data`() = runTest {
        assertEquals(FeatureAvailability.ProviderRequired, ProviderRequired.transit.availability)
        assertIs<AppError.ProviderRequired>((ProviderRequired.transit.planItineraries(from, to, Instant.EPOCH) as Outcome.Failure).error)
        assertIs<AppError.ProviderRequired>((ProviderRequired.transit.serviceAlerts() as Outcome.Failure).error)
        assertIs<AppError.ProviderRequired>((ProviderRequired.traffic.trafficAlong(testLRoute()) as Outcome.Failure).error)
        assertIs<AppError.ProviderRequired>((ProviderRequired.panorama.nearest(from, 10) as Outcome.Failure).error)
        assertIs<AppError.ProviderRequired>((ProviderRequired.indoor.buildings() as Outcome.Failure).error)
    }
}
