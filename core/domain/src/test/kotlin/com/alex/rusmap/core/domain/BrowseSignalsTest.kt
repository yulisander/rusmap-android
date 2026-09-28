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

    private fun indication(site: String, at: GeoPoint, travel: Double, phase: SignalPhase, remaining: Long, movement: SignalMovement = SignalMovement.STRAIGHT) =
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
}
