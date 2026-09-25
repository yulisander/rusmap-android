package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Maneuver
import com.alex.rusmap.core.domain.model.ManeuverModifier
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.route.RerouteDecider
import com.alex.rusmap.core.domain.route.RouteProgressTracker
import com.alex.rusmap.core.domain.route.RouteSelection
import com.alex.rusmap.core.domain.route.RouteSimulator
import com.alex.rusmap.core.domain.route.RussianInstructionBuilder
import com.alex.rusmap.core.domain.testing.testLRoute
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteLogicTest {
    private val here = GeoPoint(37.5, 127.0)
    private fun m(type: ManeuverType, modifier: ManeuverModifier? = null, exit: Int? = null, bearingAfter: Int = 0) =
        Maneuver(type, modifier, here, bearingAfter = bearingAfter, exit = exit)

    @Test
    fun `russian instructions for common manoeuvres`() {
        fun text(man: Maneuver, road: String? = null, mode: TravelMode = TravelMode.CAR) =
            RussianInstructionBuilder.build(man, road, null, mode).text
        assertEquals("Двигайтесь на северо-восток по «Тверская»", text(m(ManeuverType.DEPART, bearingAfter = 40), "Тверская"))
        assertEquals("Идите на юг", text(m(ManeuverType.DEPART, bearingAfter = 180), mode = TravelMode.WALK))
        assertEquals("Поверните направо на «Сэджон-дэро»", text(m(ManeuverType.TURN, ManeuverModifier.RIGHT), "Сэджон-дэро"))
        assertEquals("Поверните плавно налево", text(m(ManeuverType.TURN, ManeuverModifier.SLIGHT_LEFT)))
        assertEquals("Развернитесь", text(m(ManeuverType.TURN, ManeuverModifier.UTURN)))
        assertEquals("В конце дороги поверните налево", text(m(ManeuverType.END_OF_ROAD, ManeuverModifier.LEFT)))
        assertEquals("На круговом движении выполните второй съезд", text(m(ManeuverType.ROUNDABOUT, exit = 2)))
        assertEquals("На круговом движении выполните 12-й съезд", text(m(ManeuverType.ROTARY, exit = 12)))
        assertEquals("На развилке держитесь правее", text(m(ManeuverType.FORK, ManeuverModifier.SLIGHT_RIGHT)))
        assertEquals("Перестройтесь в левый поток на «МКАД»", text(m(ManeuverType.MERGE, ManeuverModifier.SLIGHT_LEFT), "МКАД"))
        assertEquals("Сверните направо на съезд", text(m(ManeuverType.OFF_RAMP, ManeuverModifier.RIGHT)))
        assertEquals("Сверните на въезд на «Олимпийский проспект»", text(m(ManeuverType.ON_RAMP), "Олимпийский проспект"))
        assertEquals("Вы прибыли в пункт назначения, он справа", text(m(ManeuverType.ARRIVE, ManeuverModifier.RIGHT)))
        assertEquals(
            "Вы прибыли в промежуточную точку",
            RussianInstructionBuilder.build(m(ManeuverType.ARRIVE), null, null, TravelMode.CAR, isLastLeg = false).text,
        )
    }

    @Test
    fun `korean road names are shown but not spoken`() {
        val i = RussianInstructionBuilder.build(m(ManeuverType.TURN, ManeuverModifier.LEFT), "세종대로", "21", TravelMode.CAR)
        assertEquals("Поверните налево на «세종대로 (21)»", i.text)
        assertEquals("Поверните налево", i.spoken)
        assertTrue(RussianInstructionBuilder.isSpeakable("Sejong-daero 21"))
        assertFalse(RussianInstructionBuilder.isSpeakable("세종대로"))
        assertEquals("север", RussianInstructionBuilder.compassDirection(-10))
        assertEquals("запад", RussianInstructionBuilder.compassDirection(275))
    }

    @Test
    fun `progress tracker follows the route and finds the next manoeuvre`() {
        val route = testLRoute()
        val tracker = RouteProgressTracker(route)
        val start = tracker.update(route.geometry.first())
        assertEquals(0, start.currentStepIndex)
        assertEquals("Поверните налево", start.nextStep?.instruction)
        assertEquals(1000.0, start.distanceToNextManeuverMeters, 5.0)

        val halfway = GeoMath.interpolate(route.geometry[0], route.geometry[10], 0.5)
        val p = tracker.update(GeoMath.destination(halfway, 0.0, 10.0))
        assertEquals(500.0, p.distanceTravelledMeters, 5.0)
        assertEquals(500.0, p.distanceToNextManeuverMeters, 5.0)
        assertEquals(10.0, p.distanceFromRouteMeters, 1.0)
        assertFalse(p.offRoute)
        assertEquals(route.durationSeconds * 0.75, p.durationRemainingSeconds, 3.0)

        val afterTurn = tracker.update(route.geometry[15])
        assertEquals(1, afterTurn.currentStepIndex)
        assertEquals("Вы прибыли в пункт назначения", afterTurn.nextStep?.instruction)

        val end = tracker.update(route.geometry.last())
        assertTrue(end.arrived)
        assertEquals(1.0, end.fraction, 1e-6)
        assertNull(end.nextStep)
    }

    @Test
    fun `progress tracker detects off-route positions`() {
        val route = testLRoute()
        val tracker = RouteProgressTracker(route, offRouteThresholdMeters = 50.0)
        val far = GeoMath.destination(route.geometry[5], 180.0, 120.0)
        assertTrue(tracker.update(far).offRoute)
        // A poor GPS fix widens the tolerance (capped at +100 m) instead of triggering a reroute.
        assertFalse(tracker.update(far, accuracyMeters = 100.0).offRoute)
        assertTrue(tracker.update(far, accuracyMeters = 50.0).offRoute)
    }

    @Test
    fun `progress stays continuous on out-and-back routes`() {
        val a = GeoPoint(37.0, 127.0)
        val b = GeoMath.destination(a, 90.0, 500.0)
        val geometry = listOf(a, GeoMath.interpolate(a, b, 0.5), b, GeoMath.interpolate(a, b, 0.5), a)
        val route = Route("oab", TravelMode.WALK, 1000.0, 600.0, geometry, emptyList(), providerId = "t")
        val tracker = RouteProgressTracker(route)
        tracker.update(GeoMath.interpolate(a, b, 0.4))
        tracker.update(GeoMath.interpolate(a, b, 0.9))
        tracker.update(b)
        val back = tracker.update(GeoMath.interpolate(a, b, 0.9))
        assertEquals(550.0, back.distanceTravelledMeters, 10.0)
    }

    @Test
    fun `simulator moves at the configured speed and stops at the end`() = runTest {
        val route = testLRoute()
        val sim = RouteSimulator(route.geometry, speedMetersPerSecond = 100.0, tickMillis = 1000)
        val fixes = sim.run().toList()
        val expectedTicks = kotlin.math.ceil(sim.totalLengthMeters / 100.0).toInt()
        assertEquals(expectedTicks + 1, fixes.size)
        assertEquals(0.0, fixes.first().distanceAlongMeters, 0.0)
        assertEquals(500.0, fixes[5].distanceAlongMeters, 1e-6)
        assertEquals(sim.totalLengthMeters, fixes.last().distanceAlongMeters, 1e-6)
        assertEquals(0.0, angleDiff(90.0, fixes[3].bearing), 1.0)
        assertEquals(0.0, angleDiff(0.0, fixes[15].bearing), 1.0)
        assertEquals(expectedTicks * 1000L, testScheduler.currentTime)
    }

    private fun angleDiff(a: Double, b: Double): Double {
        val d = kotlin.math.abs(a - b) % 360.0
        return if (d > 180) 360 - d else d
    }

    @Test
    fun `reroute decider needs consecutive off-route updates and respects the interval`() {
        val d = RerouteDecider(consecutiveRequired = 3, minIntervalMillis = 10_000)
        assertFalse(d.onProgress(true, 0))
        assertFalse(d.onProgress(true, 1000))
        assertTrue(d.onProgress(true, 2000))
        assertFalse(d.onProgress(true, 3000))
        assertFalse(d.onProgress(true, 4000))
        assertFalse(d.onProgress(true, 5000))
        assertFalse(d.onProgress(false, 6000))
        assertFalse(d.onProgress(true, 13_000))
        assertFalse(d.onProgress(true, 14_000))
        assertTrue(d.onProgress(true, 15_000))
    }

    @Test
    fun `route selection sorts, deduplicates and labels alternatives`() {
        val fast = testLRoute("fast", durationSeconds = 300.0).copy(distanceMeters = 5000.0)
        val short = testLRoute("short", durationSeconds = 400.0).copy(distanceMeters = 4000.0)
        val dup = fast.copy(id = "dup", durationSeconds = 301.0, distanceMeters = 5010.0)
        val normalized = RouteSelection.normalize(listOf(short, dup, fast))
        assertEquals(listOf("fast", "short"), normalized.map { it.id })
        assertEquals(setOf(RouteSelection.Badge.FASTEST), RouteSelection.badges(normalized, normalized[0]))
        assertEquals(setOf(RouteSelection.Badge.SHORTEST), RouteSelection.badges(normalized, normalized[1]))
        assertTrue(RouteSelection.badges(listOf(fast), fast).isEmpty())
    }
}
