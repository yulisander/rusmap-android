package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.osrm.OsrmParser
import com.alex.rusmap.core.data.osrm.OsrmRouteProvider
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.util.RateLimiter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OsrmTest {
    private val server = MockWebServer()
    private val from = Waypoint(GeoPoint(37.5547, 126.9707), "Вокзал")
    private val to = Waypoint(GeoPoint(37.5663, 126.9779), "Мэрия")

    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    private fun provider() = OsrmRouteProvider(
        endpoints = mapOf(
            TravelMode.CAR to server.url("/routed-car/"),
            TravelMode.WALK to server.url("/routed-foot/"),
            TravelMode.BIKE to server.url("/routed-bike/"),
        ),
        http = testGateway(),
        limiter = RateLimiter(minIntervalMillis = 0),
    )

    @Test
    fun `parses a real car route into russian steps`() = runTest {
        server.enqueue(jsonResponse(Fixtures.read("osrm_car_route.json")))
        val routes = assertIs<Outcome.Success<List<Route>>>(provider().route(RouteRequest(from, to, mode = TravelMode.CAR))).value
        val route = routes.single()
        assertEquals(1988.0, route.distanceMeters, 1.0)
        assertEquals(154.0, route.durationSeconds, 1.0)
        assertTrue(route.geometry.size > 10)
        assertEquals(ManeuverType.DEPART, route.steps.first().maneuver.type)
        assertEquals(ManeuverType.ARRIVE, route.steps.last().maneuver.type)
        assertEquals("Вы прибыли в пункт назначения", route.steps.last().instruction.substringBefore(","))
        assertTrue(route.steps.all { it.instruction.isNotBlank() && it.spokenInstruction.isNotBlank() })
        assertTrue(route.steps.none { Regex("[가-힣]").containsMatchIn(it.spokenInstruction) }, "Korean names are not spoken")

        val url = server.takeRequest().requestUrl!!
        assertEquals("/routed-car/route/v1/driving/126.970700,37.554700;126.977900,37.566300", url.encodedPath)
        assertEquals("true", url.queryParameter("alternatives"))
        assertEquals("polyline6", url.queryParameter("geometries"))
        assertEquals("full", url.queryParameter("overview"))
        assertEquals("true", url.queryParameter("steps"))
    }

    @Test
    fun `alternatives are parsed and via points disable them`() = runTest {
        server.enqueue(jsonResponse(Fixtures.read("osrm_car_alternatives_synthetic.json")))
        val routes = (provider().route(RouteRequest(from, to, mode = TravelMode.CAR)) as Outcome.Success).value
        assertEquals(2, routes.size)
        server.takeRequest()

        server.enqueue(jsonResponse(Fixtures.read("osrm_car_route.json")))
        val via = listOf(Waypoint(GeoPoint(37.56, 126.974), "Через"))
        provider().route(RouteRequest(from, to, via = via, mode = TravelMode.WALK))
        val url = server.takeRequest().requestUrl!!
        assertTrue(url.encodedPath.startsWith("/routed-foot/route/v1/driving/"))
        assertEquals(3, url.encodedPath.substringAfterLast('/').split(';').size)
        assertEquals("false", url.queryParameter("alternatives"))
    }

    @Test
    fun `provider errors are mapped to structured errors`() = runTest {
        server.enqueue(jsonResponse(Fixtures.read("osrm_noroute.json"), code = 400))
        assertEquals(Outcome.Failure(AppError.NoRoute), provider().route(RouteRequest(from, to, mode = TravelMode.CAR)))
        server.enqueue(jsonResponse(Fixtures.read("osrm_exclude_unsupported.json"), code = 400))
        assertEquals(
            Outcome.Failure(AppError.InvalidInput("InvalidValue")),
            provider().route(RouteRequest(from, to, mode = TravelMode.BIKE)),
        )
        server.enqueue(jsonResponse("<html>bad gateway</html>", code = 502))
        assertEquals(Outcome.Failure(AppError.Http(502)), provider().route(RouteRequest(from, to, mode = TravelMode.WALK)))
        assertEquals(AppError.PointNotRoutable, OsrmParser.mapErrorCode("NoSegment"))
    }

    @Test
    fun `capabilities are honest about unsupported features`() = runTest {
        val p = provider()
        TravelMode.entries.filter { it != TravelMode.TRANSIT }.forEach { mode ->
            val caps = p.capabilities(mode)
            assertTrue(caps.supported)
            assertTrue(caps.supportedAvoidances.isEmpty(), "FOSSGIS OSRM rejects exclude=…")
            assertFalse(caps.considersLiveTraffic)
        }
        assertFalse(p.capabilities(TravelMode.TRANSIT).supported)
        assertIs<AppError.ProviderRequired>((p.route(RouteRequest(from, to, mode = TravelMode.TRANSIT)) as Outcome.Failure).error)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `remembered routes say they are cached while offline, each route too, and stale copies are not remembered`() = runTest {
        var online = true
        val cacheDir = kotlin.io.path.createTempDirectory("osrm-cache").toFile()
        val gateway = HttpGateway(testClient(cacheDir, mapOf(server.url("/").host to 0L)), isOnline = { online })
        fun osrm() = OsrmRouteProvider(mapOf(TravelMode.CAR to server.url("/routed-car/")), gateway, RateLimiter(minIntervalMillis = 0))
        val request = RouteRequest(from, to, mode = TravelMode.CAR)
        val first = osrm()
        server.enqueue(jsonResponse(Fixtures.read("osrm_car_route.json")))
        assertEquals(DataOrigin.LIVE, assertIs<Outcome.Success<List<Route>>>(first.route(request)).origin)
        online = false
        val remembered = assertIs<Outcome.Success<List<Route>>>(first.route(request))
        assertEquals(DataOrigin.CACHED, remembered.origin, "from memory, offline")
        assertTrue(remembered.value.all { it.origin == DataOrigin.CACHED }, "the routes themselves, too")
        assertEquals(1, server.requestCount)

        // A stale copy after a failed request is not remembered as fresh (the server drops every request).
        online = true
        val stale = osrm()
        repeat(6) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        assertEquals(DataOrigin.CACHED, assertIs<Outcome.Success<List<Route>>>(stale.route(request)).origin, "stale disk copy")
        assertEquals(DataOrigin.CACHED, assertIs<Outcome.Success<List<Route>>>(stale.route(request)).origin, "not from memory as live")
        cacheDir.deleteRecursively()
    }
}

