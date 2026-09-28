package com.alex.rusmap.core.domain.signal

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor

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
    /**
     * Whole seconds left, rounded up (shows 1 during the last second, then the marker disappears); null when the source
     * reports the phase without a countdown — then only the lit lens is shown, while the report is fresh.
     */
    val secondsLeft: Int?,
    val distanceMeters: Double,
    /** Direction of travel of the approach it belongs to (degrees from north): where the marker is drawn. */
    val travelBearingDegrees: Double,
    /**
     * True under guidance: the signal of the user's own approach at an intersection ahead. False when browsing the map:
     * one of the approaches of an intersection, drawn on its own arm.
     */
    val ahead: Boolean = true,
)

/**
 * Zoom levels at which the signal layers start, with a margin for the camera's arithmetic: after a zoom button or a link
 * the camera can report 14.999999999999998 for 15, and a limit of exactly 15 would then hide a layer at random.
 */
object ZoomThreshold {
    const val TOLERANCE = 0.01

    fun reached(zoom: Double, threshold: Double): Boolean = zoom >= threshold - TOLERANCE
}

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
        if (user == null || headingDegrees == null || !ZoomThreshold.reached(zoom, MIN_ZOOM)) return emptyList()
        val limit = if (ZoomThreshold.reached(zoom, STREET_ZOOM)) MAX_MARKERS_STREET else MAX_MARKERS_DISTRICT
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
        return approachMarker(id, location, approach, now, distance, ahead = true)
    }

    /**
     * The marker of one approach from its indications: one phase, and the seconds left where the source gives them —
     * countdowns that agree and have not run out — else nothing (never a guess between two phases, never a next phase
     * after this one ran out). Without any countdown the phase alone is shown while it is fresh, with no seconds.
     */
    private fun approachMarker(id: String, location: GeoPoint, approach: List<TimedIndication>, now: Long, distance: Double, ahead: Boolean): SignalMarker? {
        val travel = approach.firstOrNull()?.indication?.travelBearingDegrees ?: return null
        val phase = approach.map { it.indication.phase }.distinct().singleOrNull() ?: return null
        val remaining = approach.mapNotNull { it.remainingAt(now) }
        val seconds = if (remaining.isEmpty()) {
            null
        } else {
            if (remaining.max() - remaining.min() > MAX_DISAGREEMENT_MILLIS) return null
            val left = remaining.min()
            if (left <= 0) return null
            ceil(left / 1000.0).toInt()
        }
        return SignalMarker(id, location, phase, seconds, distance, travel, ahead)
    }

    /** Browsing the map (no guidance): live countdowns from this zoom on. */
    const val BROWSE_MIN_ZOOM = 16.0

    /** Browsing: at most this many intersections with live countdowns, nearest to the centre of the map. */
    const val BROWSE_MAX_INTERSECTIONS = 3

    /**
     * Browsing the map, with no direction of travel to go by: every approach of an intersection that has a fresh,
     * unambiguous straight-ahead countdown gets its own marker, drawn on its own arm ([SignalMarker.ahead] false) —
     * none is picked for the user. Approaches with conflicting or expired data are left out.
     */
    fun approachMarkers(indications: List<TimedIndication>, center: GeoPoint, area: BoundingBox?, zoom: Double, nowMillis: Long): List<SignalMarker> {
        if (!ZoomThreshold.reached(zoom, BROWSE_MIN_ZOOM)) return emptyList()
        return indications
            .filter { SignalFreshness.isFresh(it, nowMillis) && it.indication.movement in THROUGH && it.indication.travelBearingDegrees != null }
            .groupBy { it.indication.intersectionId }
            .mapNotNull { (id, group) ->
                val location = group.first().indication.location
                if (area != null && location !in area) return@mapNotNull null
                val distance = GeoMath.distanceMeters(center, location)
                val markers = group
                    .groupBy { Math.floorMod(Math.round(it.indication.travelBearingDegrees!!).toInt(), 360) }
                    .values.mapNotNull { approach -> approachMarker(id, location, approach, nowMillis, distance, ahead = false) }
                    .sortedBy { it.travelBearingDegrees }
                if (markers.isEmpty()) null else distance to markers
            }
            .sortedBy { (distance, _) -> distance }
            .take(BROWSE_MAX_INTERSECTIONS)
            .flatMap { (_, markers) -> markers }
    }

    /** Browsing: the source's intersections on the map to ask about, nearest to its centre first. */
    fun browseTargets(sites: List<SignalSite>, center: GeoPoint, area: BoundingBox?, max: Int): List<SignalSite> = sites
        .filter { area == null || it.location in area }
        .sortedBy { GeoMath.distanceMeters(center, it.location) }
        .take(max.coerceAtLeast(0))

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
 * Traffic lights from OpenStreetMap: positions only. They are asked for by fixed tiles of [TILE_ZOOM] (cacheable, a few
 * per close city map) and shown — all those loaded, a little beyond the map, so that panning finds them in place — for
 * vehicles from [MIN_ZOOM], signalised pedestrian crossings from [CROSSING_MIN_ZOOM] (those at a junction with mapped
 * vehicle lights are left to them, see [withoutJunctionCrossings]); where a live countdown of an intersection is shown,
 * its static vehicle lights within [DEDUP_METERS] give way (a crossing's lights for pedestrians stay).
 */
object StaticSignalPolicy {
    /** Vehicle lights from this zoom on: a close city map, the streets of a district. */
    const val MIN_ZOOM = 14.0

    /** Signalised pedestrian crossings from this zoom on: there are many, and they matter at street level. */
    const val CROSSING_MIN_ZOOM = 16.0

    /** From this zoom on (below [MIN_ZOOM]) the map says that it must be zoomed in; farther out it says nothing. */
    const val STATUS_MIN_ZOOM = 12.0

    const val TILE_ZOOM = 14

    /**
     * A map needing more tiles than this is too wide: nothing is asked. At zoom z a [TILE_ZOOM] tile is 512·2^(z−14) dp
     * wide, so a W × H dp map at zoom 14 touches at most (⌈W/512⌉ + 1) · (⌈H/512⌉ + 1) tiles: 6 on a phone (411 × 914 dp),
     * 9 on a 7" tablet (600 × 960), 12 on a 10" tablet (800 × 1280, upright or on its side) — whatever the latitude.
     */
    const val MAX_TILES = 12

    /** How long the map must rest before its area is asked about. */
    const val DEBOUNCE_MILLIS = 500L

    const val DEDUP_METERS = 60.0

    /** A signalised crossing this close to vehicle lights belongs to their junction: those lights stand for it. */
    const val JUNCTION_METERS = 30.0

    /** What to draw at [zoom] of the loaded lights (see [withoutJunctionCrossings]), giving way to [live] countdowns. */
    fun visible(signals: List<StaticSignal>, zoom: Double, live: List<SignalMarker>): List<StaticSignal> {
        if (!ZoomThreshold.reached(zoom, MIN_ZOOM)) return emptyList()
        val crossings = ZoomThreshold.reached(zoom, CROSSING_MIN_ZOOM)
        val liveAt = live.map { it.location }.distinct()
        return signals.filter { signal ->
            when (signal.kind) {
                // A live countdown stands for the vehicle lights of its intersection…
                StaticSignalKind.VEHICLE -> liveAt.none { GeoMath.distanceMeters(it, signal.location) <= DEDUP_METERS }
                // …not for a crossing's lights for pedestrians, which stay.
                StaticSignalKind.CROSSING -> crossings
            }
        }
    }

    /**
     * The loaded lights without the crossings of junctions whose vehicle lights are mapped (within [JUNCTION_METERS]):
     * one junction, one kind of symbol. Done once per answer (a grid of cells about [JUNCTION_METERS] wide), not per frame.
     */
    fun withoutJunctionCrossings(signals: List<StaticSignal>): List<StaticSignal> {
        val vehicles = signals.filter { it.kind == StaticSignalKind.VEHICLE }
        if (vehicles.isEmpty() || vehicles.size == signals.size) return signals
        // One cell size for all (a degree of longitude is shortest at the highest latitude): every cell is at least
        // JUNCTION_METERS wide, so the lights near a crossing are in its cell or the eight around it.
        val cellLat = JUNCTION_METERS / METERS_PER_DEGREE
        val cellLon = cellLat / cos(Math.toRadians(signals.maxOf { abs(it.location.latitude) })).coerceAtLeast(0.01)
        fun key(point: GeoPoint) = floor(point.latitude / cellLat).toLong() to floor(point.longitude / cellLon).toLong()
        val grid = vehicles.groupBy { key(it.location) }
        return signals.filter { signal ->
            if (signal.kind == StaticSignalKind.VEHICLE) return@filter true
            val (row, column) = key(signal.location)
            (row - 1..row + 1).none { r ->
                (column - 1..column + 1).any { c ->
                    grid[r to c].orEmpty().any { GeoMath.distanceMeters(it.location, signal.location) <= JUNCTION_METERS }
                }
            }
        }
    }

    private const val METERS_PER_DEGREE = 111_320.0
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
