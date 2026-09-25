package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.gpx.GpxCodec
import com.alex.rusmap.core.data.gpx.GpxDocument
import com.alex.rusmap.core.data.gpx.GpxMapping
import com.alex.rusmap.core.data.gpx.GpxParseResult
import com.alex.rusmap.core.data.gpx.GpxTrack
import com.alex.rusmap.core.data.gpx.GpxWaypoint
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.geo.PolylineCodec
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.transfer.UserDataBundle
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GpxTest {
    private val station = GeoPoint(37.5554175, 126.9725862)
    private val hall = GeoPoint(37.5663, 126.9779)

    private fun gpx(body: String, ns: String = "http://www.topografix.com/GPX/1/1") =
        """<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="test" xmlns="$ns">$body</gpx>"""

    private fun invalid(text: String): List<String> = assertIs<GpxParseResult.Invalid>(GpxCodec.parse(text)).problems

    @Test
    fun `export and import round-trip waypoints and tracks with escaping`() {
        val document = GpxDocument(
            waypoints = listOf(GpxWaypoint(station, "서울역 <Seoul> & \"Station\"", "Вход с «западной» стороны", 1_758_790_800_000)),
            tracks = listOf(GpxTrack("Прогулка", "Пешком", listOf(station, GeoMath.interpolate(station, hall, 0.5), hall))),
        )
        val text = GpxCodec.write(document, "RusMap 0.2.0", 1_758_790_800_000)
        assertTrue(text.contains("&lt;Seoul&gt; &amp; &quot;Station&quot;"))
        val parsed = assertIs<GpxParseResult.Valid>(GpxCodec.parse(text))
        val w = parsed.document.waypoints.single()
        assertEquals("서울역 <Seoul> & \"Station\"", w.name)
        assertEquals("Вход с «западной» стороны", w.description)
        assertEquals(1_758_790_800_000, w.timeMillis)
        assertEquals(station.latitude, w.point.latitude, 1e-7)
        val t = parsed.document.tracks.single()
        assertEquals("Прогулка", t.name)
        assertEquals(3, t.points.size)
    }

    @Test
    fun `gpx 1_0 routes, segments and unknown extensions are read`() {
        val text = gpx(
            """
            <metadata><name>x</name></metadata>
            <wpt lat="37.5" lon="127.0"><ele>30</ele><name> Точка </name><extensions><x:y xmlns:x="urn:x">z</x:y></extensions></wpt>
            <rte><name>Маршрут</name><rtept lat="37.5" lon="127.0"/><rtept lat="37.51" lon="127.01"/></rte>
            <trk><name>Трек</name><trkseg><trkpt lat="37.5" lon="127.0"/></trkseg><trkseg><trkpt lat="37.52" lon="127.02"/></trkseg></trk>
            <trk><name>Одна точка</name><trkseg><trkpt lat="37.5" lon="127.0"/></trkseg></trk>
            """,
            ns = "http://www.topografix.com/GPX/1/0",
        )
        val parsed = assertIs<GpxParseResult.Valid>(GpxCodec.parse(text))
        assertEquals("Точка", parsed.document.waypoints.single().name)
        assertEquals(listOf("Маршрут", "Трек"), parsed.document.tracks.map { it.name })
        assertEquals(2, parsed.document.tracks[1].points.size, "segments are joined")
        assertEquals(1, parsed.skippedTracks, "a one-point track is not a route")
    }

    @Test
    fun `documents with DOCTYPE or entities are refused (XXE, billion laughs)`() {
        val xxe = """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <gpx xmlns="http://www.topografix.com/GPX/1/1"><wpt lat="1" lon="1"><name>&xxe;</name></wpt></gpx>"""
        assertTrue(invalid(xxe).single().contains("DOCTYPE"))
        val laughs = """<?xml version="1.0"?><!doctype lolz [<!entity lol "lol"><!entity lol2 "&lol;&lol;&lol;">]><gpx>&lol2;</gpx>"""
        assertTrue(invalid(laughs).single().contains("DOCTYPE"))
        val tmp = File.createTempFile("secret", ".txt").apply { writeText("SECRET"); deleteOnExit() }
        val external = """<?xml version="1.0"?><!DOCTYPE gpx SYSTEM "${tmp.toURI()}"><gpx xmlns="http://www.topografix.com/GPX/1/1"/>"""
        assertTrue(invalid(external).single().contains("DOCTYPE"))
    }

    @Test
    fun `invalid coordinates, wrong roots and broken xml are rejected as a whole`() {
        val problems = invalid(gpx("""<wpt lat="137.0" lon="127"/><wpt lat="NaN" lon="1"/><trk><trkseg><trkpt lat="1" lon="200"/></trkseg></trk>"""))
        assertEquals(listOf("точка 1", "точка 2", "трек 1, точка 1"), problems.map { it.substringBefore(':') })
        assertTrue(problems.first().contains("неверные координаты"))
        assertTrue(invalid("""<kml xmlns="http://www.opengis.net/kml/2.2"/>""").single().contains("не файл GPX"))
        assertTrue(invalid("""<gpx xmlns="urn:other"/>""").single().contains("не файл GPX"))
        assertTrue(invalid("""<gpx xmlns="http://www.topografix.com/GPX/1/1"><wpt lat="1" lon="1">""").single().contains("XML"))
        assertTrue(invalid("не xml").single().contains("XML"))
    }

    @Test
    fun `limits on size, counts and text are enforced`() {
        val many = (0..GpxCodec.MAX_WAYPOINTS).joinToString("") { """<wpt lat="37.5" lon="127.0"/>""" }
        assertTrue(invalid(gpx(many)).single().contains("слишком много точек"))
        val huge = gpx("<wpt lat=\"1\" lon=\"1\"><desc>" + "я".repeat((GpxCodec.MAX_BYTES / 2).toInt() + 10) + "</desc></wpt>")
        assertTrue(invalid(huge).single().contains("МБ"))
        val longName = assertIs<GpxParseResult.Valid>(GpxCodec.parse(gpx("<wpt lat=\"1\" lon=\"1\"><name>${"ы".repeat(2_000)}</name></wpt>")))
        assertEquals(GpxCodec.MAX_TEXT, longName.document.waypoints.single().name!!.length)
        val control = assertIs<GpxParseResult.Valid>(GpxCodec.parse(gpx("<wpt lat=\"1\" lon=\"1\"><name>a&#x9;b</name></wpt>")))
        assertEquals("ab", control.document.waypoints.single().name)
    }

    @Test
    fun `gpx maps to favourites and saved routes and back`() {
        val favorite = FavoritePlace(5, null, "Дом", "Код домофона 12", hall, "Сеул, Седжон-даэро 110", null, null, 1_000, 2_000)
        val route = RouteHistoryEntry(
            id = 3, origin = Waypoint(station, "Вокзал"), destination = Waypoint(hall, "Мэрия"), via = emptyList(), mode = TravelMode.WALK,
            distanceMeters = 1_300.0, durationSeconds = 960.0, geometryPolyline6 = PolylineCodec.encode(listOf(station, hall)), createdAt = 3_000,
        )
        val exported = GpxMapping.export(UserDataBundle(emptyList(), listOf(favorite), emptyList(), emptyList(), listOf(route))) { "Пешком" }
        assertEquals("Код домофона 12\nСеул, Седжон-даэро 110", exported.waypoints.single().description)
        assertEquals("Вокзал → Мэрия", exported.tracks.single().name)

        val parsed = assertIs<GpxParseResult.Valid>(GpxCodec.parse(GpxCodec.write(exported, "RusMap", 0)))
        val bundle = GpxMapping.toBundle(parsed.document, "GPX-импорт", "Точка GPX", "Начало трека", "Конец трека", nowMillis = 10_000)
        assertEquals("GPX-импорт", bundle.groups.single().name)
        val place = bundle.favorites.single()
        assertEquals("Дом", place.title)
        assertEquals(bundle.groups.single().id, place.groupId)
        val saved = bundle.routeHistory.single()
        assertEquals("Вокзал", saved.origin.label, "names written by RusMap split back into start and end")
        assertEquals("Мэрия", saved.destination.label)
        assertEquals(0.0, saved.durationSeconds, "GPX does not say how long the trip takes")
        assertEquals(GeoMath.distanceMeters(station, hall), saved.distanceMeters, 1.0)
        assertEquals(2, PolylineCodec.decode(saved.geometryPolyline6!!).size)
        assertTrue(bundle.shortcuts.isEmpty() && bundle.searchHistory.isEmpty())

        val unnamed = GpxMapping.toBundle(GpxDocument(listOf(GpxWaypoint(station, null, null, null)), emptyList()), "G", "Точка GPX", "A", "B", 1)
        assertEquals("Точка GPX 1", unnamed.favorites.single().title)
        assertNull(GpxMapping.toBundle(GpxDocument(emptyList(), emptyList()), "G", "T", "A", "B", 1).groups.firstOrNull())
    }

    @Test
    fun `very long tracks are thinned for storage`() {
        val dense = List(50_001) { i -> GeoPoint(37.0 + i * 0.00002, 127.0) } // ~2.2 m apart, ~111 km
        val thinned = GpxMapping.thin(dense)
        assertTrue(thinned.size <= 10_000, "${thinned.size}")
        assertEquals(dense.first(), thinned.first())
        assertEquals(dense.last(), thinned.last())
    }
}
