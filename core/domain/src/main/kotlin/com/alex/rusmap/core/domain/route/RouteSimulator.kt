package com.alex.rusmap.core.domain.route

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** A simulated fix produced while previewing navigation. Never presented as real GPS. */
data class SimulatedFix(val position: GeoPoint, val bearing: Double, val distanceAlongMeters: Double)

/**
 * Moves a virtual vehicle along a polyline at [speedMetersPerSecond] × [speedMultiplier].
 * Deterministic: position depends only on elapsed simulated time.
 */
class RouteSimulator(
    private val geometry: List<GeoPoint>,
    private val speedMetersPerSecond: Double,
    private val tickMillis: Long = 1_000L,
) {
    private val cumulative = GeoMath.cumulativeDistances(geometry)
    val totalLengthMeters: Double = cumulative.lastOrNull() ?: 0.0

    init {
        require(geometry.size >= 2) { "geometry needs at least two points" }
        require(speedMetersPerSecond > 0) { "speed must be positive" }
        require(tickMillis > 0) { "tick must be positive" }
    }

    fun fixAt(distanceAlong: Double): SimulatedFix {
        val clamped = distanceAlong.coerceIn(0.0, totalLengthMeters)
        val (point, segment) = GeoMath.pointAlong(geometry, cumulative, clamped)
        val bearing = GeoMath.bearingDegrees(geometry[segment], geometry[segment + 1])
        return SimulatedFix(point, bearing, clamped)
    }

    /**
     * Emits a fix every tick starting at [startDistance] until the end of the route.
     * [speedMultiplier] is read each tick so the UI can change speed while running.
     */
    fun run(startDistance: Double = 0.0, speedMultiplier: () -> Double = { 1.0 }): Flow<SimulatedFix> = flow {
        var along = startDistance.coerceIn(0.0, totalLengthMeters)
        emit(fixAt(along))
        while (along < totalLengthMeters) {
            delay(tickMillis)
            along += speedMetersPerSecond * speedMultiplier().coerceIn(0.1, 16.0) * tickMillis / 1000.0
            emit(fixAt(along))
        }
    }
}
