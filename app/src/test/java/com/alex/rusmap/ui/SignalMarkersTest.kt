package com.alex.rusmap.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.ui.signals.SignalCountdownMarker
import com.alex.rusmap.ui.signals.SignalsUiState
import com.alex.rusmap.ui.signals.StaticSignalSemantics
import com.alex.rusmap.ui.signals.markerCenter
import com.alex.rusmap.ui.signals.phaseColors
import com.alex.rusmap.ui.signals.placeMarkers
import com.alex.rusmap.ui.signals.signalDescription
import com.alex.rusmap.ui.signals.staticSignalDescription
import com.alex.rusmap.ui.theme.RusMapTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The countdown marker: only the number on screen, the colour in words for TalkBack. Russian plural rules need the
 * Russian locale (the app forces it; Robolectric's default is English).
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "ru")
class SignalMarkersTest {
    @get:Rule val compose = createComposeRule()

    private fun marker(phase: SignalPhase, seconds: Int, id: String = "A", distance: Double = 150.0) =
        SignalMarker(id, GeoPoint(37.5650, 126.9850), phase, seconds, distance, travelBearingDegrees = 0.0)

    @Test
    fun aMarkerShowsOnlyTheSecondsAndSaysTheColourInWords() {
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                val resources = LocalResources.current
                val red = marker(SignalPhase.RED, 12)
                SignalCountdownMarker(red, signalDescription(resources, red))
            }
        }
        compose.onNodeWithContentDescription("Светофор впереди: красный, 12 секунд").assertIsDisplayed()
        // No words on the marker itself: not «красный», «осталось» or a name.
        listOf("красный", "Красный", "осталось", "сек").forEach {
            assertEquals(0, compose.onAllNodesWithText(it, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size, it)
        }
        compose.onNodeWithText("12", useUnmergedTree = true).assertExists()
    }

    @Test
    fun russianPluralsForTheSecondsLeft() {
        val texts = mutableListOf<String>()
        compose.setContent {
            val resources = LocalResources.current
            listOf(1 to SignalPhase.GREEN, 3 to SignalPhase.YELLOW, 5 to SignalPhase.RED, 21 to SignalPhase.GREEN)
                .forEach { (seconds, phase) -> texts += signalDescription(resources, marker(phase, seconds)) }
        }
        compose.waitForIdle()
        assertEquals(
            listOf(
                "Светофор впереди: зелёный, 1 секунда",
                "Светофор впереди: жёлтый, 3 секунды",
                "Светофор впереди: красный, 5 секунд",
                "Светофор впереди: зелёный, 21 секунда",
            ),
            texts.take(4),
        )
    }

    @Test
    fun browsingMarkersSayWhichArmTheirApproachComesFrom() {
        val texts = mutableListOf<String>()
        compose.setContent {
            val resources = LocalResources.current
            listOf(180.0, 270.0, 0.0, 90.0, 225.0).forEach { travel ->
                texts += signalDescription(resources, marker(SignalPhase.RED, 12).copy(travelBearingDegrees = travel, ahead = false))
            }
        }
        compose.waitForIdle()
        assertEquals(
            listOf(
                "Светофор, подъезд с севера: красный, 12 секунд",
                "Светофор, подъезд с востока: красный, 12 секунд",
                "Светофор, подъезд с юга: красный, 12 секунд",
                "Светофор, подъезд с запада: красный, 12 секунд",
                "Светофор, подъезд с северо-востока: красный, 12 секунд",
            ),
            texts.take(5),
        )
    }

    @Test
    fun staticLightsSayTheirSignalIsUnknownAndWhereTheyAreFromTheCentreOfTheMap() {
        val center = GeoPoint(37.5650, 126.9850)
        val texts = mutableListOf<String>()
        compose.setContent {
            val resources = LocalResources.current
            texts += staticSignalDescription(resources, StaticSignal("osm:N1", GeoMath.destination(center, 0.0, 120.0)), center, UnitSystem.METRIC)
            texts += staticSignalDescription(resources, StaticSignal("osm:N2", GeoMath.destination(center, 225.0, 1_500.0)), center, UnitSystem.METRIC)
            texts += staticSignalDescription(resources, StaticSignal("osm:N3", GeoMath.destination(center, 90.0, 5.0)), center, UnitSystem.METRIC)
            texts += staticSignalDescription(resources, StaticSignal("osm:N4", center), null, UnitSystem.METRIC)
        }
        compose.waitForIdle()
        assertEquals(
            listOf(
                "Светофор по данным OpenStreetMap, сигнал неизвестен, 120 м к северу от центра карты",
                "Светофор по данным OpenStreetMap, сигнал неизвестен, 1,5 км к юго-западу от центра карты",
                "Светофор по данным OpenStreetMap, сигнал неизвестен, в центре карты",
                "Светофор по данным OpenStreetMap, сигнал неизвестен",
            ),
            texts.take(4),
        )
    }

    @Test
    fun staticLightsOnTheMapGetATalkBackNodeEachAndNoText() {
        val center = GeoPoint(37.5650, 126.9850)
        val north = StaticSignal("osm:N1", GeoMath.destination(center, 0.0, 120.0))
        val east = StaticSignal("osm:N2", GeoMath.destination(center, 90.0, 60.0))
        val offMap = StaticSignal("osm:N3", GeoMath.destination(center, 180.0, 400.0))
        val sameCorner = StaticSignal("osm:N4", GeoMath.destination(center, 0.0, 128.0)) // drawn as one symbol with N1
        val onScreen = mapOf(north to Offset(100f, 40f), east to Offset(150f, 120f), offMap to Offset(100f, 5_000f), sameCorner to Offset(104f, 44f))
        compose.setContent {
            val resources = LocalResources.current
            Box(Modifier.size(200.dp)) {
                StaticSignalSemantics(
                    signals = listOf(offMap, sameCorner, east, north),
                    idleVersion = 0,
                    center = { center },
                    project = { point -> onScreen.entries.first { it.key.location == point }.value },
                    describe = { signal, from -> staticSignalDescription(resources, signal, from, UnitSystem.METRIC) },
                )
            }
        }
        compose.onNodeWithContentDescription("Светофор по данным OpenStreetMap, сигнал неизвестен, 120 м к северу от центра карты").assertExists()
        compose.onNodeWithContentDescription("Светофор по данным OpenStreetMap, сигнал неизвестен, 60 м к востоку от центра карты").assertExists()
        assertEquals(0, compose.onAllNodesWithContentDescription("400 м", substring = true).fetchSemanticsNodes().size, "off the map: no node")
        assertEquals(1, compose.onAllNodesWithContentDescription("к северу", substring = true).fetchSemanticsNodes().size, "one node per symbol")
        assertEquals(0, compose.onAllNodesWithText("Светофор", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size, "nothing is written on the map")
    }

    @Test
    fun digitsAreReadableOnEveryPhaseColour() {
        SignalPhase.entries.forEach { phase ->
            val (fill, digits) = phaseColors(phase)
            val (hi, lo) = listOf(fill.luminance(), digits.luminance()).sortedDescending()
            assertTrue((hi + 0.05f) / (lo + 0.05f) >= 4.5f, "$phase: contrast ${(hi + 0.05f) / (lo + 0.05f)}")
        }
    }

    @Test
    fun markersSitBeforeTheIntersectionOnTheRightAndDoNotPileUp() {
        // Travelling up the screen (north): the marker is below the intersection (before it) and to the right.
        val center = markerCenter(Offset(500f, 500f), approach = Offset(500f, 600f), backPx = 20f, sidePx = 10f)
        assertEquals(Offset(510f, 520f), center)
        // Travelling right (east): before = left of the intersection, right-hand side = below on screen.
        assertEquals(Offset(480f, 510f), markerCenter(Offset(500f, 500f), approach = Offset(400f, 500f), backPx = 20f, sidePx = 10f))

        val near = marker(SignalPhase.RED, 10, "near", distance = 100.0)
        val close = marker(SignalPhase.GREEN, 20, "close", distance = 120.0)
        val far = marker(SignalPhase.GREEN, 30, "far", distance = 400.0)
        val offScreen = marker(SignalPhase.RED, 40, "off", distance = 50.0)
        val positions = mapOf("near" to Offset(100f, 100f), "close" to Offset(110f, 105f), "far" to Offset(300f, 300f), "off" to Offset(-50f, 100f))
        val placed = placeMarkers(listOf(far, close, near, offScreen), { positions[it.intersectionId] }, 500f, 500f, spacingPx = 40f, marginPx = 15f)
        assertEquals(listOf("near", "far"), placed.map { it.first.intersectionId }, "nearest first; one too close to it and one off the map dropped")
    }

    @Test
    fun theDefaultStateHasNoSourceAndNoMarkers() {
        val state = SignalsUiState()
        assertTrue(state.markers.isEmpty())
        assertEquals(SignalSourceStatus.NotConfigured(SignalsUiState.NOT_CONFIGURED), state.status)
    }
}
