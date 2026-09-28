package com.alex.rusmap.core.domain.signal

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import kotlin.math.abs
import kotlin.math.ceil

/**
 * A received indication pinned to the device's monotonic clock: its age and the time left in its phase are counted on
 * from its arrival, so a wall-clock jump on the phone cannot stretch a countdown.
 */
data class TimedIndication(
    val indication: SignalIndication,
    /** How old the indication was when it arrived (the provider's clock at its answer minus the observation time). */
    val ageAtReceiptMillis: Long,
    /** Device monotonic time (Android `elapsedRealtime`) of its arrival. */
    val receivedAtMillis: Long,
) {
    fun ageAt(nowMillis: Long): Long = ageAtReceiptMillis + (nowMillis - receivedAtMillis)

    /** Time left in the phase at [nowMillis]; null when the source gave no countdown. */
    fun remainingAt(nowMillis: Long): Long? = indication.remainingMillis?.let { it - ageAt(nowMillis) }
}

/** Freshness rules: what is too old, or from a disagreeing clock, is never shown. */
object SignalFreshness {
    /** An indication older than this is hidden at once. */
    const val TTL_MILLIS = 5_000L

    /** An observation time this far ahead of the provider's (or phone's) clock means the clocks disagree: rejected. */
    const val MAX_CLOCK_SKEW_MILLIS = 2_000L

    /**
     * The indications of [snapshot] that are fresh on arrival, pinned to [receivedAtMillis] (monotonic). Ages are measured
     * on the provider's clock when the answer carries it, else on the phone's wall clock ([deviceWallNowMillis]).
     */
    fun pin(snapshot: SignalSnapshot, receivedAtMillis: Long, deviceWallNowMillis: Long): List<TimedIndication> {
        val now = snapshot.providerNowMillis ?: deviceWallNowMillis
        return snapshot.indications.mapNotNull { indication ->
            val age = now - indication.observedAtMillis
            when {
                age < -MAX_CLOCK_SKEW_MILLIS || age > TTL_MILLIS -> null
                indication.remainingMillis != null && indication.remainingMillis < 0 -> null
                else -> TimedIndication(indication, age.coerceAtLeast(0), receivedAtMillis)
            }
        }
    }

    fun isFresh(timed: TimedIndication, nowMillis: Long): Boolean = timed.ageAt(nowMillis) <= TTL_MILLIS
}

/**
 * The user's direction of travel, to pick the signal of their own approach. Taken from fixes that move fast enough to
 * have a reliable course, or from the route under guidance; kept while the user waits (a car stopped at a red light has
 * no course) as long as they stay near where it was measured and not for too long. Null when not known well enough.
 */
class HeadingTracker(
    private val minSpeedMetersPerSecond: Float = 2.0f,
    private val maxAccuracyMeters: Float = 35f,
    private val holdMillis: Long = 180_000L,
    private val holdRadiusMeters: Double = 40.0,
) {
    private data class Held(val bearing: Double, val point: GeoPoint, val atMillis: Long)

    private var held: Held? = null

    /** [routeBearing]: the direction of the route at the user's position during guidance (it wins). */
    fun onFix(fix: LocationFix, nowMillis: Long, routeBearing: Double? = null): Double? {
        val course = fix.bearingDegrees?.takeIf {
            (fix.speedMetersPerSecond ?: 0f) >= minSpeedMetersPerSecond && (fix.accuracyMeters ?: Float.MAX_VALUE) <= maxAccuracyMeters
        }
        val measured = routeBearing ?: course?.toDouble()
        if (measured != null) {
            held = Held(normalize(measured), fix.point, nowMillis)
            return held?.bearing
        }
        return heading(fix.point, nowMillis)
    }

    /** The held heading, if the user is still near where it was measured and it is recent enough. */
    fun heading(at: GeoPoint, nowMillis: Long): Double? = held
        ?.takeIf { nowMillis - it.atMillis <= holdMillis && GeoMath.distanceMeters(it.point, at) <= holdRadiusMeters }
        ?.bearing

    fun reset() {
        held = null
    }

    private fun normalize(degrees: Double) = ((degrees % 360.0) + 360.0) % 360.0
}

/** A compact countdown marker for one intersection. */
data class SignalMarker(
    val intersectionId: String,
    val location: GeoPoint,
    val phase: SignalPhase,
    /** Whole seconds left, rounded up (shows 1 during the last second, then the marker disappears). */
    val secondsLeft: Int,
    val distanceMeters: Double,
    /** Direction of travel of the approach it belongs to (degrees from north): where the marker is drawn. */
    val travelBearingDegrees: Double,
)

/**
 * Which countdowns may be shown. A marker needs a fresh indication with a countdown for the straight-ahead movement of
 * the approach the user is travelling on, at an intersection ahead of them; when the approach cannot be told (no
 * heading, no approach data, indications that disagree) nothing is shown rather than a signal that may not be theirs.
 * When a phase has run out, the marker disappears until the source reports the next phase. Level of detail: nothing
 * below [MIN_ZOOM], a few nearest markers at district zoom, more at street level.
 */
object SignalDisplayPolicy {
    const val MIN_ZOOM = 14.0
    const val STREET_ZOOM = 16.0
    const val MAX_MARKERS_DISTRICT = 3
    const val MAX_MARKERS_STREET = 6

    /** The farthest intersection shown. */
    const val MAX_DISTANCE_METERS = 800.0

    /** An intersection must lie within this angle of the heading to count as ahead. */
    const val AHEAD_ANGLE_DEGREES = 70.0

    /** An approach matches the user's heading within this angle. */
    const val APPROACH_TOLERANCE_DEGREES = 35.0

    /** Closer than this the user is at the intersection itself: its angle says nothing. */
    const val AT_INTERSECTION_METERS = 15.0

    /** Matching indications whose countdowns differ by more than this disagree. */
    const val MAX_DISAGREEMENT_MILLIS = 1_500L

    fun markers(
        indications: List<TimedIndication>,
        user: GeoPoint?,
        headingDegrees: Double?,
        zoom: Double,
        nowMillis: Long,
    ): List<SignalMarker> {
        if (user == null || headingDegrees == null || zoom < MIN_ZOOM) return emptyList()
        val limit = if (zoom >= STREET_ZOOM) MAX_MARKERS_STREET else MAX_MARKERS_DISTRICT
        return indications
            .filter { SignalFreshness.isFresh(it, nowMillis) }
            .groupBy { it.indication.intersectionId }
            .mapNotNull { (id, group) -> marker(id, group, user, headingDegrees, nowMillis) }
            .sortedBy { it.distanceMeters }
            .take(limit)
    }

    private fun marker(id: String, group: List<TimedIndication>, user: GeoPoint, heading: Double, now: Long): SignalMarker? {
        val location = group.first().indication.location
        val distance = GeoMath.distanceMeters(user, location)
        if (distance > MAX_DISTANCE_METERS) return null
        if (distance > AT_INTERSECTION_METERS && angleBetween(GeoMath.bearingDegrees(user, location), heading) > AHEAD_ANGLE_DEGREES) {
            return null
        }
        val approach = group.filter {
            val bearing = it.indication.travelBearingDegrees
            bearing != null && it.indication.movement in THROUGH && angleBetween(bearing, heading) <= APPROACH_TOLERANCE_DEGREES
        }
        val phase = approach.map { it.indication.phase }.distinct().singleOrNull() ?: return null
        val remaining = approach.map { it.remainingAt(now) ?: return null }
        if (remaining.max() - remaining.min() > MAX_DISAGREEMENT_MILLIS) return null
        val left = remaining.min()
        if (left <= 0) return null
        return SignalMarker(id, location, phase, ceil(left / 1000.0).toInt(), distance, approach.first().indication.travelBearingDegrees ?: heading)
    }

    private val THROUGH = setOf(SignalMovement.STRAIGHT, SignalMovement.ALL)

    /** Intersections worth asking about: ahead of the user within this distance. */
    const val POLL_DISTANCE_METERS = 500.0

    /**
     * The intersections to ask the source about: those ahead of the user (as for markers) within
     * [POLL_DISTANCE_METERS], nearest first, at most [max] — a per-intersection API spends one request on each.
     */
    fun targets(sites: List<SignalSite>, user: GeoPoint, headingDegrees: Double, max: Int): List<SignalSite> = sites
        .map { it to GeoMath.distanceMeters(user, it.location) }
        .filter { (site, distance) ->
            distance <= POLL_DISTANCE_METERS &&
                (distance <= AT_INTERSECTION_METERS || angleBetween(GeoMath.bearingDegrees(user, site.location), headingDegrees) <= AHEAD_ANGLE_DEGREES)
        }
        .sortedBy { (_, distance) -> distance }
        .take(max.coerceAtLeast(0))
        .map { (site, _) -> site }

    /** Smallest angle between two bearings (0..180). */
    fun angleBetween(a: Double, b: Double): Double {
        val d = abs(((a - b) % 360.0 + 360.0) % 360.0)
        return if (d > 180.0) 360.0 - d else d
    }
}

/**
 * When to ask the source again: at the source's own interval while things go well, then with doubling back-off after
 * failures (capped), and at once (still no faster than the interval) when the user has moved away from the area last
 * asked about.
 */
class SignalPollPolicy(
    val intervalMillis: Long,
    private val maxBackoffMillis: Long = 60_000L,
    /** Moving this far from the last area's centre asks for the new area. */
    val refetchDistanceMeters: Double = 250.0,
) {
    init {
        require(intervalMillis > 0) { "interval must be positive" }
    }

    fun delayAfter(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= 0) return intervalMillis
        val shift = (consecutiveFailures - 1).coerceAtMost(16)
        return minOf(intervalMillis * (2L shl shift), maxBackoffMillis).coerceAtLeast(intervalMillis)
    }

    fun movedAway(lastCenter: GeoPoint?, now: GeoPoint): Boolean =
        lastCenter == null || GeoMath.distanceMeters(lastCenter, now) > refetchDistanceMeters
}
