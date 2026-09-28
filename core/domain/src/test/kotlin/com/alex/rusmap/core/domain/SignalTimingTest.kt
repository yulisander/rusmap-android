package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.signal.HeadingTracker
import com.alex.rusmap.core.domain.signal.SignalDisplayPolicy
import com.alex.rusmap.core.domain.signal.SignalFreshness
import com.alex.rusmap.core.domain.signal.SignalPollPolicy
import com.alex.rusmap.core.domain.signal.TimedIndication
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test

class SignalTimingTest {
    private val wall = 1_790_000_000_000L
    private val user = GeoPoint(37.5636, 126.9850)

    /** An intersection [meters] from the user on [bearing]. */
    private fun ahead(meters: Double, bearing: Double = 0.0) = GeoMath.destination(user, bearing, meters)

    private fun indication(
        at: GeoPoint,
        travel: Double? = 0.0,
        phase: SignalPhase = SignalPhase.RED,
        remaining: Long? = 12_000,
        observedAt: Long = wall,
        movement: SignalMovement = SignalMovement.STRAIGHT,
        id: String = "X${at.latitude}",
    ) = SignalIndication(id, at, travel, movement, phase, remaining, observedAt)

    private fun timed(vararg indications: SignalIndication, receivedAt: Long = 0L) =
        SignalFreshness.pin(SignalSnapshot(indications.toList(), providerNowMillis = wall), receivedAt, deviceWallNowMillis = wall)

    // --- Freshness -----------------------------------------------------------------------------------------------

    @Test
    fun `old, future and negative indications are dropped on arrival`() {
        val here = ahead(100.0)
        val kept = SignalFreshness.pin(
            SignalSnapshot(
                listOf(
                    indication(here, observedAt = wall - 1_000, id = "fresh"),
                    indication(here, observedAt = wall - SignalFreshness.TTL_MILLIS - 1, id = "stale"),
                    indication(here, observedAt = wall + 5_000, id = "future"),
                    indication(here, remaining = -1, id = "negative"),
                ),
                providerNowMillis = wall,
            ),
            receivedAtMillis = 0,
            deviceWallNowMillis = wall,
        )
        assertEquals(listOf("fresh"), kept.map { it.indication.intersectionId })
        assertEquals(1_000, kept.single().ageAtReceiptMillis)
    }

    @Test
    fun `ages are measured on the provider's clock, not a wrong phone clock`() {
        val snapshot = SignalSnapshot(listOf(indication(ahead(100.0), observedAt = wall - 500)), providerNowMillis = wall)
        val phoneOneHourLate = wall - 3_600_000
        assertEquals(1, SignalFreshness.pin(snapshot, 0, phoneOneHourLate).size)
        // Without the provider's clock the phone's is all there is: an hour off, nothing is trusted.
        assertTrue(SignalFreshness.pin(snapshot.copy(providerNowMillis = null), 0, phoneOneHourLate).isEmpty())
    }

    @Test
    fun `the countdown runs on the monotonic clock and the indication expires after its TTL`() {
        val pinned = timed(indication(ahead(100.0), remaining = 12_000, observedAt = wall - 1_000), receivedAt = 50_000).single()
        assertEquals(11_000, pinned.remainingAt(50_000))
        assertEquals(10_000, pinned.remainingAt(51_000))
        assertTrue(SignalFreshness.isFresh(pinned, 50_000 + SignalFreshness.TTL_MILLIS - 1_000))
        assertTrue(!SignalFreshness.isFresh(pinned, 50_000 + SignalFreshness.TTL_MILLIS - 999))
    }

    // --- Heading -------------------------------------------------------------------------------------------------

    private fun fix(at: GeoPoint, bearing: Float?, speed: Float?, accuracy: Float = 5f) = LocationFix(at, accuracy, bearing, speed, wall)

    @Test
    fun `heading comes from moving fixes and is kept while the car waits at the light`() {
        val tracker = HeadingTracker()
        assertNull(tracker.onFix(fix(user, bearing = 10f, speed = 0.5f), 0), "a slow fix has no reliable course")
        assertEquals(10.0, tracker.onFix(fix(user, bearing = 10f, speed = 8f), 1_000))
        val stopLine = GeoMath.destination(user, 10.0, 25.0)
        assertEquals(10.0, tracker.onFix(fix(stopLine, bearing = 200f, speed = 0f), 60_000), "stopped: the course of the drive is kept")
        assertNull(tracker.onFix(fix(stopLine, bearing = null, speed = 0f), 1_000 + 180_001), "not for ever")
        tracker.onFix(fix(user, bearing = 10f, speed = 8f), 200_000)
        assertNull(tracker.heading(GeoMath.destination(user, 90.0, 100.0), 201_000), "nor after walking away from it")
        assertNull(HeadingTracker().onFix(fix(user, bearing = 10f, speed = 8f, accuracy = 80f), 0), "an inaccurate fix has no reliable course")
        assertEquals(270.0, HeadingTracker().onFix(fix(user, bearing = null, speed = 0f), 0, routeBearing = -90.0), "the route under guidance wins")
    }

    // --- Which countdowns are shown --------------------------------------------------------------------------------

    @Test
    fun `the signal of the user's own approach is shown with whole seconds left`() {
        val cross = ahead(150.0)
        val signals = timed(
            indication(cross, travel = 0.0, phase = SignalPhase.RED, remaining = 12_300, id = "A"),
            indication(cross, travel = 90.0, phase = SignalPhase.GREEN, remaining = 30_000, id = "A"),
            indication(cross, travel = 0.0, phase = SignalPhase.GREEN, remaining = 5_000, movement = SignalMovement.LEFT_TURN, id = "A"),
            indication(cross, travel = 0.0, phase = SignalPhase.GREEN, remaining = 9_000, movement = SignalMovement.PEDESTRIAN, id = "A"),
        )
        val marker = SignalDisplayPolicy.markers(signals, user, headingDegrees = 5.0, zoom = 17.0, nowMillis = 0).single()
        assertEquals(SignalPhase.RED, marker.phase, "northbound straight-ahead, not the crossing street, the turn arrow or pedestrians")
        assertEquals(13, marker.secondsLeft, "12,3 s left reads 13")
        assertEquals(12, SignalDisplayPolicy.markers(signals, user, 5.0, 17.0, nowMillis = 300).single().secondsLeft)
        assertEquals(11, SignalDisplayPolicy.markers(signals, user, 5.0, 17.0, nowMillis = 1_300).single().secondsLeft, "one less each second")
        val eastbound = SignalDisplayPolicy.markers(signals, user, headingDegrees = 90.0, zoom = 17.0, nowMillis = 0)
        assertTrue(eastbound.isEmpty(), "heading east the intersection is not ahead")
    }

    @Test
    fun `without a heading or an approach that can be told apart, nothing is shown`() {
        val cross = ahead(150.0)
        assertTrue(SignalDisplayPolicy.markers(timed(indication(cross)), user, headingDegrees = null, zoom = 17.0, nowMillis = 0).isEmpty())
        assertTrue(SignalDisplayPolicy.markers(timed(indication(cross, travel = null)), user, 0.0, 17.0, 0).isEmpty(), "approach unknown")
        val conflicting = timed(indication(cross, phase = SignalPhase.RED, id = "A"), indication(cross, phase = SignalPhase.GREEN, id = "A"))
        assertTrue(SignalDisplayPolicy.markers(conflicting, user, 0.0, 17.0, 0).isEmpty(), "two phases for one approach: no guess")
        val disagreeing = timed(indication(cross, remaining = 10_000, id = "A"), indication(cross, remaining = 20_000, id = "A"))
        assertTrue(SignalDisplayPolicy.markers(disagreeing, user, 0.0, 17.0, 0).isEmpty(), "two countdowns that disagree")
        val agreeing = timed(indication(cross, remaining = 10_000, id = "A"), indication(cross, remaining = 10_400, id = "A"))
        assertEquals(10, SignalDisplayPolicy.markers(agreeing, user, 0.0, 17.0, 0).single().secondsLeft, "lanes of one approach agree: the smaller")
        val phaseOnly = SignalDisplayPolicy.markers(timed(indication(cross, remaining = null)), user, 0.0, 17.0, 0).single()
        assertEquals(SignalPhase.RED to null, phaseOnly.phase to phaseOnly.secondsLeft, "no countdown: the lit phase alone, no seconds")
        assertTrue(SignalDisplayPolicy.markers(timed(indication(ahead(150.0, 180.0))), user, 0.0, 17.0, 0).isEmpty(), "behind the user")
        assertTrue(SignalDisplayPolicy.markers(timed(indication(ahead(900.0))), user, 0.0, 17.0, 0).isEmpty(), "too far")
    }

    @Test
    fun `a phase that ran out is not continued by a guess, and stale data disappears`() {
        val signals = timed(indication(ahead(150.0), phase = SignalPhase.GREEN, remaining = 3_000, observedAt = wall - 1_000))
        assertEquals(2, SignalDisplayPolicy.markers(signals, user, 0.0, 17.0, nowMillis = 0).single().secondsLeft)
        assertEquals(1, SignalDisplayPolicy.markers(signals, user, 0.0, 17.0, nowMillis = 1_999).single().secondsLeft)
        assertTrue(SignalDisplayPolicy.markers(signals, user, 0.0, 17.0, nowMillis = 2_000).isEmpty(), "the next phase is only shown when reported")
        val long = timed(indication(ahead(150.0), remaining = 60_000, observedAt = wall - 1_000))
        assertEquals(1, SignalDisplayPolicy.markers(long, user, 0.0, 17.0, nowMillis = SignalFreshness.TTL_MILLIS - 1_000).size)
        assertTrue(SignalDisplayPolicy.markers(long, user, 0.0, 17.0, nowMillis = SignalFreshness.TTL_MILLIS - 999).isEmpty(), "older than the TTL")
    }

    @Test
    fun `level of detail - none zoomed out, the nearest few at district zoom, more on streets`() {
        val many = (1..8).flatMap { i -> timed(indication(ahead(80.0 * i, bearing = (i % 3) * 10.0), id = "I$i")) }
        assertTrue(SignalDisplayPolicy.markers(many, user, 0.0, zoom = 13.9, nowMillis = 0).isEmpty())
        assertEquals(listOf("I1", "I2", "I3"), SignalDisplayPolicy.markers(many, user, 0.0, zoom = 15.0, nowMillis = 0).map { it.intersectionId })
        assertEquals(6, SignalDisplayPolicy.markers(many, user, 0.0, zoom = 17.0, nowMillis = 0).size)
    }

    @Test
    fun `only intersections ahead within 500 m are asked about, nearest first`() {
        val sites = listOf(
            SignalSite("ahead-far", null, ahead(450.0)),
            SignalSite("ahead-near", null, ahead(120.0, 20.0)),
            SignalSite("behind", null, ahead(100.0, 180.0)),
            SignalSite("too-far", null, ahead(600.0)),
            SignalSite("aside", null, ahead(200.0, 90.0)),
            SignalSite("here", null, ahead(10.0, 200.0)),
        )
        assertEquals(listOf("here", "ahead-near"), SignalDisplayPolicy.targets(sites, user, 0.0, max = 2).map { it.id })
        assertEquals(listOf("here", "ahead-near", "ahead-far"), SignalDisplayPolicy.targets(sites, user, 0.0, max = 6).map { it.id })
        assertTrue(SignalDisplayPolicy.targets(sites, user, 0.0, max = 0).isEmpty())
    }

    @Test
    fun `angles wrap around north`() {
        assertEquals(20.0, SignalDisplayPolicy.angleBetween(350.0, 10.0), 1e-9)
        assertEquals(180.0, SignalDisplayPolicy.angleBetween(0.0, 180.0), 1e-9)
        assertEquals(0.0, SignalDisplayPolicy.angleBetween(-90.0, 270.0), 1e-9)
    }

    @Test
    fun `polling backs off after failures and asks again after a move`() {
        val policy = SignalPollPolicy(intervalMillis = 2_000, maxBackoffMillis = 60_000)
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L), (0..6).map(policy::delayAfter))
        assertTrue(policy.movedAway(null, user))
        assertTrue(!policy.movedAway(user, GeoMath.destination(user, 0.0, 200.0)))
        assertTrue(policy.movedAway(user, GeoMath.destination(user, 0.0, 300.0)))
    }

    @Test
    fun `a pinned indication keeps its receipt time`() {
        val pinned = TimedIndication(indication(ahead(10.0)), ageAtReceiptMillis = 700, receivedAtMillis = 1_000)
        assertEquals(700, pinned.ageAt(1_000))
        assertEquals(2_700, pinned.ageAt(3_000))
    }
}
