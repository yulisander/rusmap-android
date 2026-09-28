package com.alex.rusmap.core.domain.geo

import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.GeoPoint
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Spherical-earth helpers (accurate to well under 0.5% for navigation-scale distances). */
object GeoMath {
    const val EARTH_RADIUS_M = 6_371_008.8

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).let { it * it } + cos(lat1) * cos(lat2) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Initial great-circle bearing from [a] to [b] in degrees [0, 360). */
    fun bearingDegrees(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Point reached from [start] travelling [distanceMeters] on [bearingDegrees]. */
    fun destination(start: GeoPoint, bearingDegrees: Double, distanceMeters: Double): GeoPoint {
        val delta = distanceMeters / EARTH_RADIUS_M
        val theta = Math.toRadians(bearingDegrees)
        val lat1 = Math.toRadians(start.latitude)
        val lon1 = Math.toRadians(start.longitude)
        val lat2 = asin(sin(lat1) * cos(delta) + cos(lat1) * sin(delta) * cos(theta))
        val lon2 = lon1 + atan2(sin(theta) * sin(delta) * cos(lat1), cos(delta) - sin(lat1) * sin(lat2))
        return GeoPoint(Math.toDegrees(lat2).coerceIn(-90.0, 90.0), normalizeLongitude(Math.toDegrees(lon2)))
    }

    /**
     * The smallest latitude/longitude box that holds the circle of [radiusMeters] around [center] (clamped at the poles
     * and the antimeridian). A query by such a box also covers its corners, up to √2 × [radiusMeters] away.
     */
    fun boxAround(center: GeoPoint, radiusMeters: Double): BoundingBox {
        val dLat = Math.toDegrees(radiusMeters / EARTH_RADIUS_M)
        val dLon = Math.toDegrees(radiusMeters / (EARTH_RADIUS_M * cos(Math.toRadians(center.latitude)).coerceAtLeast(0.01)))
        return BoundingBox(
            south = (center.latitude - dLat).coerceAtLeast(-90.0),
            west = (center.longitude - dLon).coerceAtLeast(-180.0),
            north = (center.latitude + dLat).coerceAtMost(90.0),
            east = (center.longitude + dLon).coerceAtMost(180.0),
        )
    }

    /** [segments] points on the circle of [radiusMeters] around [center], clockwise from north (the ring is not closed). */
    fun circle(center: GeoPoint, radiusMeters: Double, segments: Int = 72): List<GeoPoint> =
        (0 until segments).map { destination(center, 360.0 * it / segments, radiusMeters) }

    fun normalizeLongitude(lon: Double): Double {
        var l = (lon + 180.0) % 360.0
        if (l < 0) l += 360.0
        return l - 180.0
    }

    /** Linear interpolation (adequate for the short segments of a route polyline). */
    fun interpolate(a: GeoPoint, b: GeoPoint, fraction: Double): GeoPoint {
        val f = fraction.coerceIn(0.0, 1.0)
        return GeoPoint(
            a.latitude + (b.latitude - a.latitude) * f,
            a.longitude + (b.longitude - a.longitude) * f,
        )
    }

    fun pathLengthMeters(points: List<GeoPoint>): Double =
        points.zipWithNext().sumOf { (a, b) -> distanceMeters(a, b) }

    /** Shortest distance from [p] to the path through [points] (to the single point for a one-point path). */
    fun distanceToPathMeters(p: GeoPoint, points: List<GeoPoint>): Double {
        require(points.isNotEmpty()) { "empty path" }
        if (points.size == 1) return distanceMeters(p, points.single())
        return points.zipWithNext().minOf { (a, b) -> projectOntoSegment(p, a, b).distanceMeters }
    }

    /** Cumulative distance at each vertex (first element is 0). */
    fun cumulativeDistances(points: List<GeoPoint>): DoubleArray {
        val result = DoubleArray(points.size)
        for (i in 1 until points.size) result[i] = result[i - 1] + distanceMeters(points[i - 1], points[i])
        return result
    }

    /** Result of projecting a point onto a segment. */
    data class SegmentProjection(val point: GeoPoint, val fraction: Double, val distanceMeters: Double)

    /**
     * Closest point on segment [a]–[b] to [p], using a local equirectangular projection centred on [p]
     * (exact enough for segments up to a few kilometres).
     */
    fun projectOntoSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint): SegmentProjection {
        val cosLat = cos(Math.toRadians(p.latitude))
        fun x(pt: GeoPoint) = Math.toRadians(pt.longitude - p.longitude) * cosLat * EARTH_RADIUS_M
        fun y(pt: GeoPoint) = Math.toRadians(pt.latitude - p.latitude) * EARTH_RADIUS_M
        val ax = x(a)
        val ay = y(a)
        val bx = x(b)
        val by = y(b)
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq == 0.0) 0.0 else ((-ax) * dx + (-ay) * dy) / lenSq
        val f = t.coerceIn(0.0, 1.0)
        val projected = interpolate(a, b, f)
        return SegmentProjection(projected, f, distanceMeters(p, projected))
    }

    /** Point at [distanceAlong] metres from the start of the polyline, clamped to its ends. */
    fun pointAlong(points: List<GeoPoint>, cumulative: DoubleArray, distanceAlong: Double): Pair<GeoPoint, Int> {
        require(points.isNotEmpty()) { "empty polyline" }
        if (points.size == 1 || distanceAlong <= 0.0) return points.first() to 0
        val total = cumulative.last()
        if (distanceAlong >= total) return points.last() to (points.size - 2).coerceAtLeast(0)
        var lo = 0
        var hi = cumulative.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (cumulative[mid] <= distanceAlong) lo = mid else hi = mid
        }
        val segLen = cumulative[lo + 1] - cumulative[lo]
        val f = if (segLen == 0.0) 0.0 else (distanceAlong - cumulative[lo]) / segLen
        return interpolate(points[lo], points[lo + 1], f) to lo
    }

    /** Area of a simple polygon on the sphere in square metres (spherical excess approximation). */
    fun polygonAreaSquareMeters(ring: List<GeoPoint>): Double {
        if (ring.size < 3) return 0.0
        var total = 0.0
        for (i in ring.indices) {
            val p1 = ring[i]
            val p2 = ring[(i + 1) % ring.size]
            total += Math.toRadians(p2.longitude - p1.longitude) *
                (2 + sin(Math.toRadians(p1.latitude)) + sin(Math.toRadians(p2.latitude)))
        }
        return kotlin.math.abs(total * EARTH_RADIUS_M * EARTH_RADIUS_M / 2.0)
    }
}
