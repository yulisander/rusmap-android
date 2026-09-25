package com.alex.rusmap.core.domain.route

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteStep

/** Snapshot of progress along a route for a given position. */
data class RouteProgress(
    /** Position snapped onto the route. */
    val snapped: GeoPoint,
    val distanceFromRouteMeters: Double,
    val distanceTravelledMeters: Double,
    val distanceRemainingMeters: Double,
    val durationRemainingSeconds: Double,
    /** Index of the step currently being driven (its manoeuvre is behind the user). */
    val currentStepIndex: Int,
    /** The next manoeuvre to announce, or null after the last one. */
    val nextStep: RouteStep?,
    val distanceToNextManeuverMeters: Double,
    val offRoute: Boolean,
    val arrived: Boolean,
    /** 0..1 */
    val fraction: Double,
)

/**
 * Matches positions (GPS or simulated) against a route polyline. Matching is monotonic within a
 * look-back window so overlapping out-and-back segments do not make progress jump backwards; among
 * equally close passes the one matching the travel heading (when known) and the distance moved wins.
 */
class RouteProgressTracker(
    private val route: Route,
    private val offRouteThresholdMeters: Double = 50.0,
    private val arrivalThresholdMeters: Double = 25.0,
    private val lookBackMeters: Double = 150.0,
) {
    private val points: List<GeoPoint> = route.geometry
    private val cumulative: DoubleArray = GeoMath.cumulativeDistances(points)
    private val totalLength: Double = cumulative.lastOrNull() ?: 0.0

    /** Distance along the polyline at which each step's manoeuvre happens. */
    val stepOffsets: DoubleArray = computeStepOffsets()

    private val stepDurations: DoubleArray = route.steps.map { it.durationSeconds.coerceAtLeast(0.0) }.toDoubleArray()
    private val totalStepDuration: Double = stepDurations.sum()

    private var lastDistanceAlong = 0.0
    private var lastPosition: GeoPoint? = null

    private class Candidate(val projection: GeoMath.SegmentProjection, val along: Double, val segment: Int)

    init {
        require(points.size >= 2) { "route geometry needs at least two points" }
    }

    fun reset() {
        lastDistanceAlong = 0.0
        lastPosition = null
    }

    /**
     * @param accuracyMeters widens the off-route tolerance for poor fixes (capped at 100 m).
     * @param headingDegrees direction of travel if known (GPS bearing while moving); disambiguates passes of an
     *   out-and-back street that are equally close.
     */
    fun update(position: GeoPoint, accuracyMeters: Double = 0.0, headingDegrees: Double? = null): RouteProgress {
        val minAlong = (lastDistanceAlong - lookBackMeters).coerceAtLeast(0.0)
        val candidates = ArrayList<Candidate>()
        for (i in 0 until points.size - 1) {
            if (cumulative[i + 1] < minAlong) continue
            val projection = GeoMath.projectOntoSegment(position, points[i], points[i + 1])
            val along = cumulative[i] + projection.fraction * (cumulative[i + 1] - cumulative[i])
            candidates += Candidate(projection, along, i)
        }
        val closest = candidates.minOf { it.projection.distanceMeters }
        // Among (almost) equally close segments — e.g. an out-and-back street — prefer the pass whose direction
        // matches the travel heading, then the one continuing from the previous match by the distance moved.
        val ties = candidates.filter { it.projection.distanceMeters <= closest + TIE_TOLERANCE_METERS }
        val oriented = headingDegrees?.let { heading ->
            ties.filter { angleBetween(GeoMath.bearingDegrees(points[it.segment], points[it.segment + 1]), heading) <= 90.0 }
        }?.takeIf { it.isNotEmpty() } ?: ties
        val moved = lastPosition?.let { GeoMath.distanceMeters(it, position) } ?: 0.0
        val expectedAlong = lastDistanceAlong + moved
        val best = oriented.minBy { kotlin.math.abs(it.along - expectedAlong) }
        val match = best.projection
        val along = best.along.coerceIn(0.0, totalLength)
        lastDistanceAlong = maxOf(lastDistanceAlong, along)
        lastPosition = position

        val remaining = (totalLength - along).coerceAtLeast(0.0)
        val fraction = if (totalLength == 0.0) 1.0 else along / totalLength
        val stepIndex = currentStepIndex(along)
        val next = route.steps.getOrNull(stepIndex + 1)
        val toNext = if (next != null) (stepOffsets[stepIndex + 1] - along).coerceAtLeast(0.0) else remaining
        val offRoute = match.distanceMeters > offRouteThresholdMeters + accuracyMeters.coerceIn(0.0, 100.0)
        return RouteProgress(
            snapped = match.point,
            distanceFromRouteMeters = match.distanceMeters,
            distanceTravelledMeters = along,
            distanceRemainingMeters = remaining,
            durationRemainingSeconds = remainingDuration(along, stepIndex, fraction),
            currentStepIndex = stepIndex,
            nextStep = next,
            distanceToNextManeuverMeters = toNext,
            offRoute = offRoute,
            arrived = !offRoute && remaining <= arrivalThresholdMeters,
            fraction = fraction.coerceIn(0.0, 1.0),
        )
    }

    /** Direction of the route (degrees) at [distanceAlong] metres from its start. */
    fun bearingAt(distanceAlong: Double): Double {
        val d = distanceAlong.coerceIn(0.0, totalLength)
        var i = 0
        while (i < points.size - 2 && (cumulative[i + 1] < d || cumulative[i + 1] - cumulative[i] < 0.5)) i++
        return GeoMath.bearingDegrees(points[i], points[i + 1])
    }

    private companion object {
        const val TIE_TOLERANCE_METERS = 5.0

        fun angleBetween(a: Double, b: Double): Double {
            val d = kotlin.math.abs(a - b) % 360.0
            return if (d > 180.0) 360.0 - d else d
        }
    }

    /**
     * Remaining time from the provider's per-step durations (slow and fast stretches weigh differently), scaled to the
     * route total; falls back to the distance fraction when steps carry no durations.
     */
    private fun remainingDuration(along: Double, stepIndex: Int, fraction: Double): Double {
        if (stepDurations.isEmpty() || totalStepDuration <= 0.0) return route.durationSeconds * (1.0 - fraction)
        val start = stepOffsets[stepIndex]
        val end = if (stepIndex + 1 < stepOffsets.size) stepOffsets[stepIndex + 1] else totalLength
        val stepLength = end - start
        val leftInStep = if (stepLength > 0.0) ((end - along) / stepLength).coerceIn(0.0, 1.0) else 0.0
        var remaining = stepDurations[stepIndex] * leftInStep
        for (i in stepIndex + 1 until stepDurations.size) remaining += stepDurations[i]
        return route.durationSeconds * (remaining / totalStepDuration)
    }

    private fun currentStepIndex(along: Double): Int {
        if (route.steps.isEmpty()) return 0
        var index = 0
        for (i in stepOffsets.indices) {
            if (stepOffsets[i] <= along + 1e-6) index = i else break
        }
        return index
    }

    private fun computeStepOffsets(): DoubleArray {
        val steps = route.steps
        val offsets = DoubleArray(steps.size)
        if (steps.isEmpty() || points.size < 2) return offsets
        var searchFrom = 0
        for ((index, step) in steps.withIndex()) {
            if (index == 0) {
                offsets[0] = 0.0
                continue
            }
            var bestDistance = Double.MAX_VALUE
            var bestAlong = offsets[index - 1]
            var bestSegment = searchFrom
            for (i in searchFrom until points.size - 1) {
                val projection = GeoMath.projectOntoSegment(step.maneuver.location, points[i], points[i + 1])
                if (projection.distanceMeters < bestDistance) {
                    bestDistance = projection.distanceMeters
                    bestAlong = cumulative[i] + projection.fraction * (cumulative[i + 1] - cumulative[i])
                    bestSegment = i
                }
                if (bestDistance < 1.0 && cumulative[i] - bestAlong > 200.0) break
            }
            offsets[index] = maxOf(bestAlong, offsets[index - 1])
            searchFrom = bestSegment
        }
        return offsets
    }
}
