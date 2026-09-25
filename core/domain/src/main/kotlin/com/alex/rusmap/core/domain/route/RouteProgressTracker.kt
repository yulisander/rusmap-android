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
 * look-back window so overlapping out-and-back segments do not make progress jump backwards.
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

    private var lastDistanceAlong = 0.0
    private var lastPosition: GeoPoint? = null

    init {
        require(points.size >= 2) { "route geometry needs at least two points" }
    }

    fun reset() {
        lastDistanceAlong = 0.0
        lastPosition = null
    }

    fun update(position: GeoPoint, accuracyMeters: Double = 0.0): RouteProgress {
        val minAlong = (lastDistanceAlong - lookBackMeters).coerceAtLeast(0.0)
        val candidates = ArrayList<Pair<GeoMath.SegmentProjection, Double>>()
        for (i in 0 until points.size - 1) {
            if (cumulative[i + 1] < minAlong) continue
            val projection = GeoMath.projectOntoSegment(position, points[i], points[i + 1])
            val along = cumulative[i] + projection.fraction * (cumulative[i + 1] - cumulative[i])
            candidates += projection to along
        }
        val closest = candidates.minOf { it.first.distanceMeters }
        // Among (almost) equally close segments — e.g. an out-and-back street — prefer the pass that
        // continues from the previous match by the distance actually moved since the last update.
        val moved = lastPosition?.let { GeoMath.distanceMeters(it, position) } ?: 0.0
        val expectedAlong = lastDistanceAlong + moved
        val (match, bestAlong) = candidates
            .filter { it.first.distanceMeters <= closest + TIE_TOLERANCE_METERS }
            .minBy { kotlin.math.abs(it.second - expectedAlong) }
        val along = bestAlong.coerceIn(0.0, totalLength)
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
            durationRemainingSeconds = route.durationSeconds * (1.0 - fraction),
            currentStepIndex = stepIndex,
            nextStep = next,
            distanceToNextManeuverMeters = toNext,
            offRoute = offRoute,
            arrived = !offRoute && remaining <= arrivalThresholdMeters,
            fraction = fraction.coerceIn(0.0, 1.0),
        )
    }

    private companion object {
        const val TIE_TOLERANCE_METERS = 5.0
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
