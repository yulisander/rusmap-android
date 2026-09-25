package com.alex.rusmap.core.domain.geo

import com.alex.rusmap.core.domain.model.GeoPoint
import kotlin.math.roundToLong

/** Google encoded polyline algorithm (OSRM uses precision 5 or 6). */
object PolylineCodec {

    fun decode(encoded: String, precision: Int = 6): List<GeoPoint> {
        require(precision in 1..7) { "unsupported precision $precision" }
        val factor = Math.pow(10.0, precision.toDouble())
        val result = ArrayList<GeoPoint>(encoded.length / 4)
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            val (dLat, afterLat) = decodeValue(encoded, index)
            val (dLon, afterLon) = decodeValue(encoded, afterLat)
            index = afterLon
            lat += dLat
            lon += dLon
            val latitude = lat / factor
            val longitude = lon / factor
            require(GeoPoint.isValid(latitude, longitude)) { "polyline decodes to invalid coordinate" }
            result += GeoPoint(latitude, longitude)
        }
        return result
    }

    fun encode(points: List<GeoPoint>, precision: Int = 6): String {
        require(precision in 1..7) { "unsupported precision $precision" }
        val factor = Math.pow(10.0, precision.toDouble())
        val out = StringBuilder()
        var prevLat = 0L
        var prevLon = 0L
        for (p in points) {
            val lat = (p.latitude * factor).roundToLong()
            val lon = (p.longitude * factor).roundToLong()
            encodeValue(lat - prevLat, out)
            encodeValue(lon - prevLon, out)
            prevLat = lat
            prevLon = lon
        }
        return out.toString()
    }

    private fun decodeValue(encoded: String, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var index = start
        while (true) {
            require(index < encoded.length) { "truncated polyline" }
            val b = encoded[index++].code - 63
            require(b in 0..63) { "invalid polyline character" }
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            require(shift < 64) { "polyline value overflow" }
            if (b < 0x20) break
        }
        val value = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        return value to index
    }

    private fun encodeValue(value: Long, out: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else value shl 1
        while (v >= 0x20) {
            out.append(((0x20 or (v and 0x1f).toInt()) + 63).toChar())
            v = v shr 5
        }
        out.append((v + 63).toInt().toChar())
    }
}
