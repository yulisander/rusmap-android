package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.Maneuver
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteStep
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.route.FixAssessor
import com.alex.rusmap.core.domain.route.FixQuality
import com.alex.rusmap.core.domain.route.FixRejection
import com.alex.rusmap.core.domain.route.FixVerdict
import com.alex.rusmap.core.domain.route.GuidanceConfig
import com.alex.rusmap.core.domain.route.GuidanceEngine
import com.alex.rusmap.core.domain.route.RerouteDecider
import com.alex.rusmap.core.domain.route.RouteProgressTracker
import com.alex.rusmap.core.domain.route.RouteSimulator
import com.alex.rusmap.core.domain.testing.testLRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GuidanceTest {
    private val origin = GeoPoint(37.5600, 126.9700)

    private fun fix(point: GeoPoint, atMillis: Long, accuracy: Float? = 5f) =
        LocationFix(point, accuracy, null, null, timeMillis = 1_000_000L + atMillis, elapsedRealtimeMillis = atMillis)

    @Test
    fun `fix age prefers the monotonic clock and never goes negative`() {
        val f = LocationFix(origin, 5f, null, null, timeMillis = 10_000, elapsedRealtimeMillis = 2_000)
        assertEquals(3_000, f.ageMillis(elapsedRealtimeNowMillis = 5_000, wallNowMillis = 999_999))
        assertEquals(0, f.ageMillis(elapsedRealtimeNowMillis = 1_000, wallNowMillis = 0))
        val wallOnly = f.copy(elapsedRealtimeMillis = null)
        assertEquals(4_000, wallOnly.ageMillis(elapsedRealtimeNowMillis = 0, wallNowMillis = 14_000))
    }

    @Test
    fun `fix assessor rejects stale, inaccurate and out-of-order fixes`() {
        val a = FixAssessor()
        assertEquals(FixVerdict.Rejected(FixRejection.STALE), a.assess(fix(origin, 0), ageMillis = 11_000))
        assertEquals(FixVerdict.Rejected(FixRejection.INACCURATE), a.assess(fix(origin, 0, accuracy = 150f), 0))
        assertEquals(FixVerdict.Rejected(FixRejection.INACCURATE), a.assess(fix(origin, 0, accuracy = Float.NaN), 0))
        assertEquals(FixQuality.GOOD, assertIs<FixVerdict.Accepted>(a.assess(fix(origin, 1_000), 0)).quality)
        assertEquals(FixVerdict.Rejected(FixRejection.OUT_OF_ORDER), a.assess(fix(origin, 1_000), 0))
        assertEquals(FixVerdict.Rejected(FixRejection.OUT_OF_ORDER), a.assess(fix(origin, 500), 0))
        val near = GeoMath.destination(origin, 90.0, 10.0)
        assertEquals(FixQuality.COARSE, assertIs<FixVerdict.Accepted>(a.assess(fix(near, 2_000, accuracy = 60f), 0)).quality)
        assertEquals(FixQuality.COARSE, assertIs<FixVerdict.Accepted>(a.assess(fix(near, 3_000, accuracy = null), 0)).quality)
    }

    @Test
    fun `fix assessor drops a single jump but accepts a confirmed relocation`() {
        val a = FixAssessor()
        assertIs<FixVerdict.Accepted>(a.assess(fix(origin, 0), 0))
        val glitch = GeoMath.destination(origin, 0.0, 2_000.0)
        assertEquals(FixVerdict.Rejected(FixRejection.IMPLAUSIBLE_JUMP), a.assess(fix(glitch, 1_000), 0))
        assertIs<FixVerdict.Accepted>(a.assess(fix(GeoMath.destination(origin, 90.0, 10.0), 2_000), 0))

        val far = GeoMath.destination(origin, 180.0, 5_000.0)
        assertEquals(FixVerdict.Rejected(FixRejection.IMPLAUSIBLE_JUMP), a.assess(fix(far, 3_000), 0))
        assertIs<FixVerdict.Accepted>(a.assess(fix(GeoMath.destination(far, 90.0, 10.0), 4_000), 0))

        // After a long gap (tunnel) a large move is plausible.
        val later = GeoMath.destination(far, 90.0, 2_000.0)
        assertIs<FixVerdict.Accepted>(a.assess(fix(later, 64_000), 0))
    }

    @Test
    fun `reroute decider needs a lasting departure`() {
        val d = RerouteDecider(consecutiveRequired = 3, minIntervalMillis = 10_000, minOffRouteMillis = 5_000)
        assertFalse(d.onProgress(true, 0))
        assertFalse(d.onProgress(true, 1_000))
        assertFalse(d.onProgress(true, 2_000))
        assertFalse(d.onProgress(false, 3_000))
        assertFalse(d.onProgress(true, 4_000))
        assertFalse(d.onProgress(true, 6_000))
        assertFalse(d.onProgress(true, 8_000))
        assertTrue(d.onProgress(true, 9_000))
    }

    @Test
    fun `reroute decider backs off after failures and caps storms`() {
        val d = RerouteDecider(
            consecutiveRequired = 1, minIntervalMillis = 10_000, maxBackoffMillis = 40_000, maxReroutesPerWindow = 3, windowMillis = 600_000,
        )
        assertTrue(d.onProgress(true, 0))
        d.onRerouteFailed()
        assertEquals(20_000, d.currentIntervalMillis())
        assertFalse(d.onProgress(true, 10_000))
        assertTrue(d.onProgress(true, 20_000))
        d.onRerouteFailed()
        d.onRerouteFailed()
        assertEquals(40_000, d.currentIntervalMillis(), "backoff is capped")
        assertFalse(d.onProgress(true, 59_000))
        assertTrue(d.onProgress(true, 60_000))
        d.onRerouteSucceeded()
        assertEquals(10_000, d.currentIntervalMillis())
        assertFalse(d.onProgress(true, 100_000), "a fourth reroute within the window is refused")
        assertTrue(d.onProgress(true, 600_000))
    }

    @Test
    fun `engine uses hysteresis around the route and ignores untrusted fixes`() {
        val route = testLRoute()
        val engine = GuidanceEngine(route, GuidanceConfig.SIMULATION)
        val base = route.geometry[3]
        fun beside(meters: Double) = GeoMath.destination(base, 180.0, meters)
        assertFalse(engine.update(beside(40.0), 0).deviating)
        assertFalse(engine.update(beside(200.0), 1_000, trusted = false).deviating)
        assertTrue(engine.update(beside(60.0), 2_000).deviating)
        assertTrue(engine.update(beside(40.0), 3_000).deviating, "stays off route until clearly back")
        assertFalse(engine.update(beside(20.0), 4_000).deviating)
    }

    @Test
    fun `engine requests a reroute once per cooldown and a new route resets the departure`() {
        val route = testLRoute()
        val engine = GuidanceEngine(route, GuidanceConfig.LIVE)
        val off = GeoMath.destination(route.geometry[3], 180.0, 150.0)
        val requests = (0..20).filter { second -> engine.update(off, second * 1_000L, accuracyMeters = 5.0).requestReroute }
        assertEquals(listOf(5, 20), requests, "5 s of departure first, then the 15 s cooldown")
        engine.replaceRoute(testLRoute("new"))
        assertEquals("new", engine.route.id)
        assertFalse(engine.update(route.geometry[4], 21_000).deviating)
    }

    @Test
    fun `engine announces manoeuvres ahead and the arrival exactly once`() {
        val route = testLRoute()
        val engine = GuidanceEngine(route, GuidanceConfig.LIVE)
        val sim = RouteSimulator(route.geometry, 10.0)
        val spoken = mutableListOf<String>()
        var arrivals = 0
        var meters = 0.0
        while (meters <= sim.totalLengthMeters) {
            val update = engine.update(sim.fixAt(meters).position, (meters * 100).toLong(), accuracyMeters = 5.0)
            spoken += update.speech
            if (update.arrivedNow) arrivals++
            meters += 10.0
        }
        assertEquals(1, arrivals)
        assertEquals(
            listOf(
                "Через 300 метров поверните налево",
                "Поверните налево",
                "Через 300 метров вы прибудете в пункт назначения",
                GuidanceEngine.ARRIVED_SPEECH,
            ),
            spoken,
        )
        assertTrue(engine.arrived)
    }

    @Test
    fun `heading disambiguates an out-and-back street`() {
        val a = GeoPoint(37.0, 127.0)
        val b = GeoMath.destination(a, 90.0, 500.0)
        val geometry = listOf(a, GeoMath.interpolate(a, b, 0.5), b, GeoMath.interpolate(a, b, 0.5), a)
        val route = Route("oab", TravelMode.WALK, 1000.0, 600.0, geometry, emptyList(), providerId = "t")
        val here = GeoMath.interpolate(a, b, 0.9)
        assertEquals(450.0, RouteProgressTracker(route).update(here).distanceTravelledMeters, 5.0)
        assertEquals(550.0, RouteProgressTracker(route).update(here, headingDegrees = 270.0).distanceTravelledMeters, 5.0)
        assertEquals(90.0, RouteProgressTracker(route).bearingAt(100.0), 1.0)
        assertEquals(270.0, RouteProgressTracker(route).bearingAt(700.0), 1.0)
    }

    @Test
    fun `remaining time follows the provider's step durations`() {
        val end = GeoMath.destination(origin, 90.0, 2_000.0)
        val middle = GeoMath.interpolate(origin, end, 0.5)
        fun step(type: ManeuverType, at: GeoPoint, seconds: Double) =
            RouteStep(Maneuver(type, null, at), null, null, 1_000.0, seconds, "x", "x")
        val route = Route(
            id = "slow-then-fast",
            mode = TravelMode.CAR,
            distanceMeters = 2_000.0,
            durationSeconds = 400.0,
            geometry = listOf(origin, middle, end),
            steps = listOf(step(ManeuverType.DEPART, origin, 300.0), step(ManeuverType.CONTINUE, middle, 100.0), step(ManeuverType.ARRIVE, end, 0.0)),
            providerId = "t",
        )
        val quarter = RouteProgressTracker(route).update(GeoMath.interpolate(origin, middle, 0.5))
        // Half of the slow first step (150 s) plus the fast second one (100 s); a distance fraction would say 300 s.
        assertEquals(250.0, quarter.durationRemainingSeconds, 1.0)
    }

    @Test
    fun `gps jitter around a manoeuvre never repeats an announcement`() {
        val route = testLRoute()
        val engine = GuidanceEngine(route, GuidanceConfig.LIVE)
        val sim = RouteSimulator(route.geometry, 10.0)
        val spoken = mutableListOf<String>()
        // The matched position jumps back and forth by 10-20 m while approaching and passing the turn at 1000 m.
        listOf(650, 700, 720, 710, 730, 950, 965, 955, 970, 1010, 995, 1015, 990, 1030, 1100).forEachIndexed { i, meters ->
            spoken += engine.update(sim.fixAt(meters.toDouble()).position, i * 1_000L, accuracyMeters = 5.0).speech
        }
        assertEquals(1, spoken.count { it == "Через 300 метров поверните налево" }, spoken.toString())
        assertEquals(1, spoken.count { it == "Поверните налево" }, spoken.toString())
    }
}
