package com.alex.rusmap.core.domain.model

/** Axis-aligned WGS-84 box (does not cross the antimeridian; callers clamp). */
data class BoundingBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    init {
        require(GeoPoint.isValid(south, west) && GeoPoint.isValid(north, east)) { "invalid bbox" }
        require(south <= north) { "south > north" }
        require(west <= east) { "west > east" }
    }

    val center: GeoPoint get() = GeoPoint((south + north) / 2.0, (west + east) / 2.0)

    operator fun contains(point: GeoPoint): Boolean =
        point.latitude in south..north && point.longitude in west..east

    /** Whether [other] lies wholly inside this box. */
    operator fun contains(other: BoundingBox): Boolean =
        other.south >= south && other.north <= north && other.west >= west && other.east <= east

    fun expandedBy(fraction: Double): BoundingBox {
        val dLat = (north - south) * fraction
        val dLon = (east - west) * fraction
        return BoundingBox(
            south = (south - dLat).coerceAtLeast(-90.0),
            west = (west - dLon).coerceAtLeast(-180.0),
            north = (north + dLat).coerceAtMost(90.0),
            east = (east + dLon).coerceAtMost(180.0),
        )
    }

    companion object {
        fun around(points: Collection<GeoPoint>): BoundingBox? {
            if (points.isEmpty()) return null
            return BoundingBox(
                south = points.minOf { it.latitude },
                west = points.minOf { it.longitude },
                north = points.maxOf { it.latitude },
                east = points.maxOf { it.longitude },
            )
        }
    }
}

/** Camera state persisted between launches. */
data class CameraPosition(
    val target: GeoPoint,
    val zoom: Double,
    val bearing: Double = 0.0,
    val tilt: Double = 0.0,
) {
    companion object {
        /** Default start: Seoul City Hall (documented in PLAN.md). */
        val DEFAULT = CameraPosition(GeoPoint(37.5663, 126.9779), zoom = 12.0)
        const val MIN_ZOOM = 0.0
        const val MAX_ZOOM = 22.0
        const val MAX_TILT = 60.0
    }

    fun sanitized(): CameraPosition = copy(
        zoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM),
        bearing = ((bearing % 360.0) + 360.0) % 360.0,
        tilt = tilt.coerceIn(0.0, MAX_TILT),
    )
}
