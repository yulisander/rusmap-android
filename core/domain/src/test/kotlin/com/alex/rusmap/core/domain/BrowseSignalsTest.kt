package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.geo.Tiles
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.core.domain.signal.SignalDisplayPolicy
import com.alex.rusmap.core.domain.signal.SignalFreshness
import com.alex.rusmap.core.domain.signal.StaticSignalPolicy
import com.alex.rusmap.core.domain.signal.ZoomThreshold
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Browsing the map without guidance: static OpenStreetMap lights and live countdowns for every approach. */
class BrowseSignalsTest {
    private val wall = 1_790_000_000_000L
    private val center = GeoPoint(37.5663, 126.9779)

    private fun indication(site: String, at: GeoPoint, travel: Double, phase: SignalPhase, remaining: Long?, movement: SignalMovement = SignalMovement.STRAIGHT) =
        SignalIndication(site, at, travel, movement, phase, remaining, observedAtMillis = wall)

    private fun pinned(vararg indications: SignalIndication) =
        SignalFreshness.pin(SignalSnapshot(indications.toList(), providerNowMillis = wall), receivedAtMillis = 0, deviceWallNowMillis = wall)

    @Test
    fun `tiles are the standard web mercator grid`() {
        assertEquals(Tiles.Tile(14, 13970, 6344), Tiles.tileOf(center, 14))
        val tile = Tiles.tileOf(center, 14)
        assertTrue(center in tile.bounds)
        assertEquals(126.958, tile.bounds.west, 0.001)
        val street = GeoMath.boxAround(center, 400.0)
        assertTrue(Tiles.covering(street, 14).size in 1..4)
        assertTrue(Tiles.covering(GeoMath.boxAround(center, 6_000.0), 14).size > StaticSignalPolicy.MAX_TILES)
        assertEquals(listOf("14/13970/6344"), Tiles.covering(GeoMath.boxAround(GeoPoint(37.5700, 126.9700), 50.0), 14).map { it.key })
    }

    @Test
    fun `every approach with fresh data gets its own marker, none is picked for the user`() {
        val crossing = GeoMath.destination(center, 45.0, 80.0)
        val signals = pinned(
            indication("A", crossing, 0.0, SignalPhase.GREEN, 20_000),   // from the south, northbound
            indication("A", crossing, 180.0, SignalPhase.GREEN, 20_000), // from the north
            indication("A", crossing, 90.0, SignalPhase.RED, 24_000),    // from the west
            indication("A", crossing, 270.0, SignalPhase.RED, 24_000),   // from the east
            indication("A", crossing, 0.0, SignalPhase.RED, 9_000, SignalMovement.LEFT_TURN),
            indication("A", crossing, 0.0, SignalPhase.GREEN, 5_000, SignalMovement.PEDESTRIAN),
        )
        val markers = SignalDisplayPolicy.approachMarkers(signals, center, area = null, zoom = 17.0, nowMillis = 0)
        assertEquals(
            listOf(0.0 to SignalPhase.GREEN, 90.0 to SignalPhase.RED, 180.0 to SignalPhase.GREEN, 270.0 to SignalPhase.RED),
            markers.map { it.travelBearingDegrees to it.phase },
            "four approaches, four markers, each on its own arm",
        )
        assertTrue(markers.none { it.ahead }, "none is presented as the user's own signal")
        assertEquals(listOf(20, 24, 20, 24), markers.map { it.secondsLeft })
        // Guidance: only the approach of the heading, as before.
        val guided = SignalDisplayPolicy.markers(signals, GeoMath.destination(crossing, 180.0, 100.0), headingDegrees = 0.0, zoom = 17.0, nowMillis = 0)
        assertEquals(listOf(0.0 to SignalPhase.GREEN), guided.map { it.travelBearingDegrees to it.phase })
        assertTrue(guided.single().ahead)
    }

    @Test
    fun `approaches with conflicting, disagreeing or expired data are left out, zoomed out nothing`() {
        val crossing = GeoMath.destination(center, 0.0, 50.0)
        val signals = pinned(
            indication("A", crossing, 0.0, SignalPhase.GREEN, 20_000),
            indication("A", crossing, 0.0, SignalPhase.RED, 20_000), // same approach, two phases
            indication("A", crossing, 90.0, SignalPhase.RED, 10_000),
            indication("A", crossing, 90.0, SignalPhase.RED, 30_000), // same approach, countdowns disagree
            indication("A", crossing, 180.0, SignalPhase.YELLOW, 2_000),
            indication("A", crossing, 270.0, SignalPhase.RED, 40_000),
        )
        assertEquals(listOf(180.0, 270.0), SignalDisplayPolicy.approachMarkers(signals, center, null, 17.0, 0).map { it.travelBearingDegrees })
        assertEquals(listOf(270.0), SignalDisplayPolicy.approachMarkers(signals, center, null, 17.0, 2_000).map { it.travelBearingDegrees }, "yellow ran out: no guess")
        assertTrue(SignalDisplayPolicy.approachMarkers(signals, center, null, 15.9, 0).isEmpty(), "below street zoom")
        assertEquals(2, SignalDisplayPolicy.approachMarkers(signals, center, null, 15.999999999999998, 0).size, "16 as the camera may report it")
        assertFalse(ZoomThreshold.reached(15.98, 16.0))
        assertTrue(SignalDisplayPolicy.approachMarkers(signals, center, null, 17.0, SignalFreshness.TTL_MILLIS + 1).isEmpty(), "older than the TTL")
    }

    @Test
    fun `the intersections nearest to the centre of the map are shown and asked about`() {
        val sites = (1..5).map { i -> SignalSite("S$i", null, GeoMath.destination(center, 90.0, 60.0 * i)) }
        val visible = GeoMath.boxAround(center, 200.0)
        assertEquals(listOf("S1", "S2", "S3"), SignalDisplayPolicy.browseTargets(sites, center, visible, max = 5).map { it.id }, "only those on the map")
        assertEquals(listOf("S1"), SignalDisplayPolicy.browseTargets(sites, center, visible, max = 1).map { it.id })
        val signals = pinned(*sites.map { indication(it.id, it.location, 0.0, SignalPhase.RED, 30_000) }.toTypedArray())
        assertEquals(listOf("S1", "S2", "S3"), SignalDisplayPolicy.approachMarkers(signals, center, null, 17.0, 0).map { it.intersectionId })
        assertEquals(listOf("S1", "S2", "S3"), SignalDisplayPolicy.approachMarkers(signals, center, visible, 17.0, 0).map { it.intersectionId })
    }

    @Test
    fun `static lights show at street zoom and give way to live countdowns of their intersection`() {
        val lights = listOf(
            StaticSignal("osm:N1", GeoMath.destination(center, 0.0, 20.0)),
            StaticSignal("osm:N2", GeoMath.destination(center, 90.0, 150.0)),
            StaticSignal("osm:N3", GeoMath.destination(center, 180.0, 900.0)), // beyond the map: in place for a pan
            StaticSignal("osm:N4", GeoMath.destination(center, 270.0, StaticSignalPolicy.DEDUP_METERS - 1)),
            StaticSignal("osm:N5", GeoMath.destination(center, 270.0, StaticSignalPolicy.DEDUP_METERS + 1)),
        )
        assertEquals(lights, StaticSignalPolicy.visible(lights, StaticSignalPolicy.MIN_ZOOM, live = emptyList()), "all that are loaded")
        assertTrue(StaticSignalPolicy.visible(lights, StaticSignalPolicy.MIN_ZOOM - 0.1, emptyList()).isEmpty(), "not zoomed out")
        assertEquals(lights, StaticSignalPolicy.visible(lights, 14.999999999999998, emptyList()), "15 as the camera may report it")
        val live = SignalDisplayPolicy.approachMarkers(pinned(indication("A", center, 0.0, SignalPhase.RED, 30_000)), center, null, 17.0, 0)
        assertEquals(
            listOf("osm:N2", "osm:N3", "osm:N5"),
            StaticSignalPolicy.visible(lights, 17.0, live).map { it.id },
            "N1 and N4 are at the live intersection",
        )
        assertFalse(live.single().ahead)
    }

    @Test
    fun `vehicle lights from zoom 14, crossings from 16, and a crossing at a junction is left to its lights`() {
        val junction = GeoMath.destination(center, 0.0, 200.0)
        val lights = listOf(
            StaticSignal("osm:N1", junction, StaticSignalKind.VEHICLE),
            StaticSignal("osm:N2", GeoMath.destination(junction, 90.0, StaticSignalPolicy.JUNCTION_METERS - 5), StaticSignalKind.CROSSING),
            StaticSignal("osm:N3", GeoMath.destination(junction, 90.0, StaticSignalPolicy.JUNCTION_METERS + 5), StaticSignalKind.CROSSING),
            StaticSignal("osm:N4", GeoMath.destination(center, 180.0, 300.0), StaticSignalKind.CROSSING), // a crossing between junctions
        )
        val loaded = StaticSignalPolicy.withoutJunctionCrossings(lights)
        assertEquals(listOf("osm:N1", "osm:N3", "osm:N4"), loaded.map { it.id }, "the crossing of the junction gives way to its lights")
        assertTrue(StaticSignalPolicy.visible(loaded, 13.98, emptyList()).isEmpty(), "below 14")
        assertEquals(listOf("osm:N1"), StaticSignalPolicy.visible(loaded, 13.995, emptyList()).map { it.id }, "14 as the camera may report it")
        assertEquals(listOf("osm:N1"), StaticSignalPolicy.visible(loaded, 14.0, emptyList()).map { it.id }, "vehicle lights from 14")
        assertEquals(listOf("osm:N1"), StaticSignalPolicy.visible(loaded, 15.9, emptyList()).map { it.id })
        assertEquals(listOf("osm:N1", "osm:N3", "osm:N4"), StaticSignalPolicy.visible(loaded, 16.0, emptyList()).map { it.id }, "crossings from 16")
        // A live countdown at the junction stands for its vehicle lights, not for the crossing's lights for pedestrians.
        val live = SignalDisplayPolicy.approachMarkers(pinned(indication("J", junction, 0.0, SignalPhase.RED, 30_000)), junction, null, 17.0, 0)
        assertEquals(listOf("osm:N3", "osm:N4"), StaticSignalPolicy.visible(loaded, 17.0, live).map { it.id })
        assertEquals(lights.take(1), StaticSignalPolicy.withoutJunctionCrossings(lights.take(1)))

        // A dense city: one pass over a grid of cells, not every pair — and the same answer as the slow way.
        val many = (0 until 4_000).map { i ->
            StaticSignal("osm:N$i", GeoMath.destination(center, (i * 37.0) % 360.0, 7.0 * (i % 400)), if (i % 3 == 0) StaticSignalKind.VEHICLE else StaticSignalKind.CROSSING)
        }
        val started = System.nanoTime()
        val kept = StaticSignalPolicy.withoutJunctionCrossings(many)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_000, "grid, not pairs")
        val vehicles = many.filter { it.kind == StaticSignalKind.VEHICLE }
        val slow = many.filter { s -> s.kind == StaticSignalKind.VEHICLE || vehicles.none { GeoMath.distanceMeters(it.location, s.location) <= StaticSignalPolicy.JUNCTION_METERS } }
        assertEquals(slow.map { it.id }, kept.map { it.id })
    }

    @Test
    fun `the tiles of a map at zoom 14 stay within the limit on phones and tablets, wherever it is`() {
        val places = listOf(GeoPoint(37.5553, 126.9731), GeoPoint(35.1580, 129.0600), GeoPoint(55.7608, 37.6272), GeoPoint(1.2900, 103.8500), GeoPoint(64.5, 40.5))
        val screens = mapOf(
            "phone" to (411.0 to 914.0),
            "phone on its side" to (914.0 to 411.0),
            "7-inch tablet" to (600.0 to 960.0),
            "10-inch tablet" to (800.0 to 1280.0),
            "10-inch tablet on its side" to (1280.0 to 800.0),
        )
        val worst = screens.mapValues { (_, size) ->
            places.flatMap { p ->
                // The centre slides across a whole tile: every way the map can sit on the grid.
                (0 until 60).map { i ->
                    val c = GeoPoint(p.latitude + i * 0.0004, p.longitude + i * 0.00041)
                    Tiles.covering(Tiles.viewport(c, StaticSignalPolicy.MIN_ZOOM, size.first, size.second), StaticSignalPolicy.TILE_ZOOM).size
                }
            }.max()
        }
        assertTrue(worst.getValue("phone") <= 6 && worst.getValue("phone on its side") <= 6, "$worst")
        assertTrue(worst.getValue("7-inch tablet") <= 9, "$worst")
        assertTrue(worst.values.all { it <= StaticSignalPolicy.MAX_TILES }, "$worst")
        // Zoom 13 on a phone would need more than a phone ever needs at 14.
        assertTrue(Tiles.covering(Tiles.viewport(center, 13.0, 411.0, 914.0), StaticSignalPolicy.TILE_ZOOM).size > 6)
        // The viewport is the map's own measure: 411 dp at zoom 14 in Seoul is about 1.56 km.
        val box = Tiles.viewport(center, 14.0, 411.0, 914.0)
        assertEquals(1_558.0, GeoMath.distanceMeters(GeoPoint(center.latitude, box.west), GeoPoint(center.latitude, box.east)), 15.0)
    }

    @Test
    fun `a phase reported without a countdown is shown alone while fresh, never with seconds made up`() {
        val crossing = GeoMath.destination(center, 0.0, 60.0)
        val phaseOnly = pinned(indication("A", crossing, 0.0, SignalPhase.GREEN, remaining = null))
        val marker = SignalDisplayPolicy.approachMarkers(phaseOnly, center, null, 17.0, 0).single()
        assertEquals(SignalPhase.GREEN to null, marker.phase to marker.secondsLeft)
        assertTrue(SignalDisplayPolicy.approachMarkers(phaseOnly, center, null, 17.0, SignalFreshness.TTL_MILLIS + 1).isEmpty(), "gone with the TTL")
        // Lanes of one approach, one with a countdown: its seconds are shown.
        val mixed = pinned(indication("A", crossing, 0.0, SignalPhase.RED, remaining = null), indication("A", crossing, 0.0, SignalPhase.RED, remaining = 9_000))
        assertEquals(9, SignalDisplayPolicy.approachMarkers(mixed, center, null, 17.0, 0).single().secondsLeft)
        // Phases that disagree: nothing, with or without countdowns.
        val conflicting = pinned(indication("A", crossing, 0.0, SignalPhase.RED, remaining = null), indication("A", crossing, 0.0, SignalPhase.GREEN, remaining = null))
        assertTrue(SignalDisplayPolicy.approachMarkers(conflicting, center, null, 17.0, 0).isEmpty())
    }
}
