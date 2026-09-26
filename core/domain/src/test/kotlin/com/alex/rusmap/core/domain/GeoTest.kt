package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.geo.PolylineCodec
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.GeoPoint
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeoTest {
    private val seoul = GeoPoint(37.5663, 126.9779)
    private val busan = GeoPoint(35.1798, 129.0750)

    @Test
    fun `haversine distance Seoul to Busan is about 325 km`() {
        val d = GeoMath.distanceMeters(seoul, busan)
        assertTrue(d in 320_000.0..330_000.0, "distance $d")
        assertEquals(0.0, GeoMath.distanceMeters(seoul, seoul), 1e-9)
    }

    @Test
    fun `bearing and destination are consistent`() {
        assertEquals(0.0, GeoMath.bearingDegrees(GeoPoint(0.0, 0.0), GeoPoint(1.0, 0.0)), 1e-6)
        assertEquals(90.0, GeoMath.bearingDegrees(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0)), 1e-6)
        val moved = GeoMath.destination(seoul, 45.0, 1500.0)
        assertEquals(1500.0, GeoMath.distanceMeters(seoul, moved), 0.5)
        assertEquals(45.0, GeoMath.bearingDegrees(seoul, moved), 0.1)
        assertEquals(-179.0, GeoMath.normalizeLongitude(181.0), 1e-9)
    }

    @Test
    fun `projection onto segment clamps to endpoints`() {
        val a = GeoPoint(37.0, 127.0)
        val b = GeoMath.destination(a, 90.0, 1000.0)
        val mid = GeoMath.destination(GeoMath.interpolate(a, b, 0.5), 0.0, 30.0)
        val p = GeoMath.projectOntoSegment(mid, a, b)
        assertEquals(0.5, p.fraction, 0.01)
        assertEquals(30.0, p.distanceMeters, 0.5)
        val before = GeoMath.destination(a, 270.0, 200.0)
        assertEquals(0.0, GeoMath.projectOntoSegment(before, a, b).fraction, 1e-9)
    }

    @Test
    fun `point along polyline interpolates by distance`() {
        val a = GeoPoint(0.0, 0.0)
        val b = GeoMath.destination(a, 90.0, 1000.0)
        val c = GeoMath.destination(b, 0.0, 1000.0)
        val pts = listOf(a, b, c)
        val cum = GeoMath.cumulativeDistances(pts)
        assertEquals(2000.0, cum.last(), 1.0)
        val (p, seg) = GeoMath.pointAlong(pts, cum, 1500.0)
        assertEquals(1, seg)
        assertEquals(500.0, GeoMath.distanceMeters(b, p), 1.0)
        assertEquals(c, GeoMath.pointAlong(pts, cum, 99_999.0).first)
        assertEquals(a, GeoMath.pointAlong(pts, cum, -5.0).first)
    }

    @Test
    fun `polygon area of one degree square at equator`() {
        val ring = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0), GeoPoint(1.0, 1.0), GeoPoint(1.0, 0.0))
        val km2 = GeoMath.polygonAreaSquareMeters(ring) / 1e6
        assertTrue(km2 in 12_300.0..12_400.0, "area $km2")
    }

    @Test
    fun `polyline codec decodes the reference example and round-trips`() {
        val decoded = PolylineCodec.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5)
        assertEquals(listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453)), decoded)
        val pts = listOf(seoul, busan, GeoPoint(-33.8688, 151.2093))
        val encoded = PolylineCodec.encode(pts, precision = 6)
        PolylineCodec.decode(encoded, precision = 6).zip(pts).forEach { (x, y) ->
            assertEquals(y.latitude, x.latitude, 1e-6)
            assertEquals(y.longitude, x.longitude, 1e-6)
        }
    }

    @Test
    fun `polyline codec rejects garbage`() {
        assertFailsWith<IllegalArgumentException> { PolylineCodec.decode("_p~iF~ps|U_", precision = 5) }
        assertFailsWith<IllegalArgumentException> { PolylineCodec.decode("\u0001\u0002", precision = 5) }
    }

    @Test
    fun `geo point and bbox validate input`() {
        assertFailsWith<IllegalArgumentException> { GeoPoint(91.0, 0.0) }
        assertFailsWith<IllegalArgumentException> { GeoPoint(0.0, Double.NaN) }
        val box = BoundingBox.around(listOf(seoul, busan))!!
        assertTrue(seoul in box && busan in box)
        assertNull(BoundingBox.around(emptyList()))
        val expanded = box.expandedBy(0.1)
        assertTrue(expanded.north > box.north && expanded.west < box.west)
    }

    @Test
    fun `camera position sanitizes values`() {
        val c = CameraPosition(seoul, zoom = 30.0, bearing = -90.0, tilt = 80.0).sanitized()
        assertEquals(22.0, c.zoom, 0.0)
        assertEquals(270.0, c.bearing, 0.0)
        assertEquals(60.0, c.tilt, 0.0)
    }

    @Test
    fun `distance to a path is the distance to its nearest segment`() {
        val start = GeoPoint(37.56, 126.97)
        val corner = GeoMath.destination(start, 90.0, 1000.0)
        val end = GeoMath.destination(corner, 0.0, 1000.0)
        val path = listOf(start, corner, end)
        assertEquals(300.0, GeoMath.distanceToPathMeters(GeoMath.destination(start, 180.0, 300.0), path), 1.0)
        assertEquals(0.0, GeoMath.distanceToPathMeters(GeoMath.destination(start, 90.0, 400.0), path), 1.0)
        assertEquals(200.0, GeoMath.distanceToPathMeters(GeoMath.destination(GeoMath.destination(corner, 0.0, 500.0), 90.0, 200.0), path), 1.0)
        assertEquals(50.0, GeoMath.distanceToPathMeters(GeoMath.destination(start, 0.0, 50.0), listOf(start)), 0.5)
    }
}

