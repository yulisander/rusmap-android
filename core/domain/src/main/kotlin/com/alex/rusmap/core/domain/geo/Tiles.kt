package com.alex.rusmap.core.domain.geo

import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.GeoPoint
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/** Web Mercator (slippy map) tiles: a fixed grid, so that areas asked for can be cached and reused. */
object Tiles {
    private const val MAX_LATITUDE = 85.05112878

    data class Tile(val zoom: Int, val x: Int, val y: Int) {
        val key: String get() = "$zoom/$x/$y"

        val bounds: BoundingBox
            get() {
                val n = 1 shl zoom
                fun lon(x: Int) = x.toDouble() / n * 360.0 - 180.0
                fun lat(y: Int) = Math.toDegrees(atan(sinh(PI * (1 - 2.0 * y / n))))
                return BoundingBox(south = lat(y + 1), west = lon(x), north = lat(y), east = lon(x + 1))
            }
    }

    fun tileOf(point: GeoPoint, zoom: Int): Tile {
        val n = 1 shl zoom
        val lat = Math.toRadians(point.latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE))
        val x = floor((point.longitude + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
        val y = floor((1 - ln(tan(lat) + 1 / kotlin.math.cos(lat)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
        return Tile(zoom, x, y)
    }

    /** The tiles of [zoom] that [area] touches, row by row from the north-west. */
    fun covering(area: BoundingBox, zoom: Int): List<Tile> {
        val nw = tileOf(GeoPoint(area.north, area.west), zoom)
        val se = tileOf(GeoPoint(area.south, area.east), zoom)
        return (nw.y..se.y).flatMap { y -> (nw.x..se.x).map { x -> Tile(zoom, x, y) } }
    }

    /**
     * The area a map of [widthDp] × [heightDp] shows around [center] at [zoom] (MapLibre: a tile is 512 dp at its own
     * zoom). For checking tile limits against screen sizes.
     */
    fun viewport(center: GeoPoint, zoom: Double, widthDp: Double, heightDp: Double): BoundingBox {
        val worldDp = 512.0 * Math.pow(2.0, zoom)
        val lat = Math.toRadians(center.latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE))
        val x = (center.longitude + 180.0) / 360.0 * worldDp
        val y = (1 - ln(tan(lat) + 1 / kotlin.math.cos(lat)) / PI) / 2 * worldDp
        fun lon(px: Double) = px / worldDp * 360.0 - 180.0
        fun latOf(py: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2.0 * py / worldDp))))
        return BoundingBox(
            south = latOf(y + heightDp / 2),
            west = lon(x - widthDp / 2),
            north = latOf(y - heightDp / 2),
            east = lon(x + widthDp / 2),
        )
    }
}
