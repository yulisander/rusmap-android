package com.alex.rusmap.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.ui.signals.SignalCountdownMarker
import com.alex.rusmap.ui.signals.SignalsUiState
import com.alex.rusmap.ui.signals.markerCenter
import com.alex.rusmap.ui.signals.phaseColors
import com.alex.rusmap.ui.signals.placeMarkers
import com.alex.rusmap.ui.signals.signalDescription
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
