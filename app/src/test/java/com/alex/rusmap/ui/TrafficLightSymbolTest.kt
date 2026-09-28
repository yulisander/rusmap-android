package com.alex.rusmap.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.ui.signals.SignalCountdownMarker
import com.alex.rusmap.ui.signals.TrafficLightGlyph
import com.alex.rusmap.ui.signals.TrafficLightGlyph.Kind
import com.alex.rusmap.ui.signals.TrafficLightGlyph.State
import com.alex.rusmap.ui.signals.signalDescription
import com.alex.rusmap.ui.theme.RusMapTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The traffic-light symbol (the user's correction of 0.2.0, whose grey housing with three grey dots read as «three
 * dots»): a dark housing with outlined lenses; an OpenStreetMap position has every lens dark and a «?» badge, a live
 * phase lights only its own lens. Checked by pixels at the lenses, by contrast on the day and the night map, against
 * golden images, and as the live marker on screen with its seconds and TalkBack text.
 *
 * Golden images live in `src/test/resources/golden/`; after a deliberate change of the drawing they are written anew with
 * `./gradlew :app:testDebugUnitTest --tests '*TrafficLightSymbolTest*' -Prusmap.recordGoldens=true` (and looked at).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-xxhdpi")
class TrafficLightSymbolTest {
    @get:Rule val compose = createComposeRule()

    /** Pixels per dp of the rendered symbols (named apart from [Bitmap.getDensity], which an extension would see first). */
    private val pxPerDp = 3f

    private fun render(state: State, kind: Kind = Kind.VEHICLE) = TrafficLightGlyph.bitmap(pxPerDp, state, kind)

    private fun Bitmap.at(xDp: Float, yDp: Float): Int = getPixel((xDp * pxPerDp).roundToInt(), (yDp * pxPerDp).roundToInt())

    private fun luminance(color: Int): Double {
        fun channel(c: Int): Double = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color)) + 0.0722 * channel(Color.blue(color))
    }

    private fun contrast(a: Int, b: Int): Double {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun close(expected: Int, actual: Int, tolerance: Int = 24): Boolean =
        abs(Color.red(expected) - Color.red(actual)) <= tolerance &&
            abs(Color.green(expected) - Color.green(actual)) <= tolerance &&
            abs(Color.blue(expected) - Color.blue(actual)) <= tolerance

    private fun hex(color: Int) = "#%08X".format(color)

    @Test
    fun anOpenStreetMapLightIsAHousingWithThreeDarkOutlinedLensesAndAQuestionMark() {
        val glyph = render(State.Unknown)
        val x = TrafficLightGlyph.ANCHOR_X_DP
        TrafficLightGlyph.lensCenters(Kind.VEHICLE).forEach { y ->
            val lens = glyph.at(x, y)
            assertTrue(close(TrafficLightGlyph.LENS_OFF, lens), "lens at $y is dark: ${hex(lens)}")
            // The ring around it (1.1 dp wide at the lens's radius of 3.3 dp) is light: a lens, not a dot.
            val ring = glyph.at(x + 3.3f, y)
            assertTrue(luminance(ring) > 0.25, "the lens at $y has a light ring: ${hex(ring)}")
        }
        assertTrue(close(TrafficLightGlyph.HOUSING, glyph.at(3.5f, 19f)), "dark housing beside the lenses")
        assertTrue(close(TrafficLightGlyph.EDGE, glyph.at(1.1f, 19f)), "white edge around the housing")
        assertTrue(close(TrafficLightGlyph.HOUSING, glyph.at(x, 35f)), "a post under the housing")
        assertTrue(close(TrafficLightGlyph.BADGE, glyph.at(19.5f, 5.5f)), "a light «?» badge at the corner")
        // The «?» itself: dark pixels inside the badge.
        val badgeDark = (0 until (8 * pxPerDp).toInt()).count { i ->
            val px = glyph.getPixel(((13f * pxPerDp) + i).roundToInt(), (5.5f * pxPerDp).roundToInt())
            luminance(px) < 0.1
        }
        assertTrue(badgeDark > 0, "a dark «?» in the badge")
        // No lens colour anywhere: nothing that could pass for a phase.
        val phaseLike = (0 until glyph.width).sumOf { px ->
            (0 until glyph.height).count { py ->
                val c = glyph.getPixel(px, py)
                Color.alpha(c) > 200 && (close(TrafficLightGlyph.RED, c, 40) || close(TrafficLightGlyph.YELLOW, c, 40) || close(TrafficLightGlyph.GREEN, c, 40))
            }
        }
        assertEquals(0, phaseLike, "no red, yellow or green pixel in an unknown light")
    }

    @Test
    fun aLivePhaseLightsOnlyItsOwnLensAndHasNoQuestionMark() {
        val colors = mapOf(SignalPhase.RED to TrafficLightGlyph.RED, SignalPhase.YELLOW to TrafficLightGlyph.YELLOW, SignalPhase.GREEN to TrafficLightGlyph.GREEN)
        val lenses = TrafficLightGlyph.lensCenters(Kind.VEHICLE)
        SignalPhase.entries.forEach { phase ->
            val glyph = render(State.Lit(phase))
            val litIndex = TrafficLightGlyph.litLensIndex(Kind.VEHICLE, phase)
            lenses.forEachIndexed { index, y ->
                // A little off the centre: the highlight dot sits on the upper left of a lit lens.
                val px = glyph.at(TrafficLightGlyph.ANCHOR_X_DP + 1.2f, y + 1.2f)
                if (index == litIndex) {
                    assertTrue(close(colors.getValue(phase), px), "$phase lights lens $index: ${hex(px)}")
                } else {
                    assertTrue(luminance(px) < 0.05, "$phase leaves lens $index dim: ${hex(px)}")
                }
            }
            assertTrue(!close(TrafficLightGlyph.BADGE, glyph.at(19.5f, 5.5f)), "$phase: no «?» badge")
        }
        assertEquals(listOf(0, 1, 2), SignalPhase.entries.map { TrafficLightGlyph.litLensIndex(Kind.VEHICLE, it) }, "red top, yellow middle, green bottom")
    }

    @Test
    fun aSignalisedCrossingHasTwoLensesOverAZebra() {
        val glyph = render(State.Unknown, Kind.CROSSING)
        assertEquals(2, TrafficLightGlyph.lensCenters(Kind.CROSSING).size)
        TrafficLightGlyph.lensCenters(Kind.CROSSING).forEach { y ->
            assertTrue(close(TrafficLightGlyph.LENS_OFF, glyph.at(TrafficLightGlyph.ANCHOR_X_DP, y)), "dark lens at $y")
        }
        // Zebra: white bars and dark gaps side by side under the housing.
        val y = 34.5f
        assertTrue(close(TrafficLightGlyph.EDGE, glyph.at(5.2f, y)) && close(TrafficLightGlyph.HOUSING, glyph.at(7.1f, y)) && close(TrafficLightGlyph.EDGE, glyph.at(9f, y)))
        assertTrue(close(TrafficLightGlyph.BADGE, glyph.at(19.5f, 9f)), "unknown: «?» badge")
    }

    @Test
    fun theSymbolStandsOutOnTheDayAndTheNightMap() {
        // Land of the RusMap palette (MapPalette.DAY/NIGHT background) and the white and yellow of roads by day.
        val day = listOf(0xFFEEEAE2.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFE69A.toInt())
        val night = listOf(0xFF1D2227.toInt(), 0xFF2B3036.toInt(), 0xFF5A5140.toInt())
        day.forEach { assertTrue(contrast(TrafficLightGlyph.HOUSING, it) >= 10.0, "housing on day ${hex(it)}: ${contrast(TrafficLightGlyph.HOUSING, it)}") }
        night.forEach { assertTrue(contrast(TrafficLightGlyph.EDGE, it) >= 7.0, "white edge on night ${hex(it)}: ${contrast(TrafficLightGlyph.EDGE, it)}") }
        // Lenses read as lenses: the ring against the housing, lit colours against the housing and the dimmed lenses.
        assertTrue(contrast(TrafficLightGlyph.LENS_RING, TrafficLightGlyph.HOUSING) >= 4.5)
        listOf(TrafficLightGlyph.RED, TrafficLightGlyph.YELLOW, TrafficLightGlyph.GREEN).forEach {
            assertTrue(contrast(it, TrafficLightGlyph.HOUSING) >= 3.0, "lit ${hex(it)} on the housing")
            assertTrue(contrast(it, TrafficLightGlyph.LENS_OFF) >= 3.0, "lit ${hex(it)} against a dimmed lens")
        }
        assertTrue(contrast(TrafficLightGlyph.BADGE_MARK, TrafficLightGlyph.BADGE) >= 12.0, "the «?»")
    }

    @Test
    fun symbolsMatchTheirGoldenImages() {
        golden("traffic-light-unknown", render(State.Unknown))
        golden("traffic-light-crossing-unknown", render(State.Unknown, Kind.CROSSING))
        SignalPhase.entries.forEach { golden("traffic-light-${it.name.lowercase()}", render(State.Lit(it))) }
    }

    @Test
    fun liveMarkersOnScreenForEachPhaseWithAndWithoutSeconds() {
        val cases = listOf(
            marker(SignalPhase.RED, 12),
            marker(SignalPhase.YELLOW, 3),
            marker(SignalPhase.GREEN, 25),
            marker(SignalPhase.GREEN, null),
        )
        val descriptions = mutableListOf<String>()
        compose.setContent {
            val resources = LocalResources.current
            RusMapTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    cases.forEach { m ->
                        val description = signalDescription(resources, m)
                        descriptions += description
                        SignalCountdownMarker(m, description)
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(
            listOf(
                "Светофор впереди: красный, 12 секунд",
                "Светофор впереди: жёлтый, 3 секунды",
                "Светофор впереди: зелёный, 25 секунд",
                "Светофор впереди: зелёный, время до смены неизвестно",
            ),
            descriptions.take(4),
        )
        // Only the seconds as text on the marker, and none without a countdown.
        listOf("12", "3", "25").forEach { assertEquals(1, compose.onAllNodesWithText(it, useUnmergedTree = true).fetchSemanticsNodes().size, it) }
        cases.forEachIndexed { index, m ->
            val image = compose.onNodeWithContentDescription(descriptions[index]).captureToImage().asAndroidBitmap()
            val lensY = TrafficLightGlyph.lensCenters(Kind.VEHICLE)[TrafficLightGlyph.litLensIndex(Kind.VEHICLE, m.phase)]
            val scale = image.height / TrafficLightGlyph.HEIGHT_DP
            val lit = image.getPixel(((TrafficLightGlyph.ANCHOR_X_DP + 1.2f) * scale).roundToInt(), ((lensY + 1.2f) * scale).roundToInt())
            assertTrue(close(TrafficLightGlyph.lensColor(m.phase), lit), "${m.phase} lit on screen: ${hex(lit)}")
            golden("live-marker-${m.phase.name.lowercase()}-${m.secondsLeft ?: "no-seconds"}", image)
        }
    }

    private fun marker(phase: SignalPhase, seconds: Int?) =
        SignalMarker("A", GeoPoint(37.5650, 126.9850), phase, seconds, 150.0, travelBearingDegrees = 0.0)

    /** Compares [actual] with the stored golden image [name] (or writes it, in recording mode). */
    private fun golden(name: String, actual: Bitmap) {
        val stored = File(System.getProperty("user.dir"), "src/test/resources/golden/$name.png")
        if (System.getProperty("rusmap.recordGoldens") == "true") {
            stored.parentFile.mkdirs()
            stored.outputStream().use { actual.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return
        }
        val expected = javaClass.getResourceAsStream("/golden/$name.png")?.use { BitmapFactory.decodeStream(it) }
            ?: fail("no golden image $name: record it with -Prusmap.recordGoldens=true and look at it")
        assertEquals(expected.width to expected.height, actual.width to actual.height, "$name: size")
        var differing = 0
        var worst = 0
        for (x in 0 until actual.width) {
            for (y in 0 until actual.height) {
                val a = expected.getPixel(x, y)
                val b = actual.getPixel(x, y)
                val diff = max(
                    max(abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b))),
                    max(abs(Color.blue(a) - Color.blue(b)), abs(Color.alpha(a) - Color.alpha(b))),
                )
                if (diff > 16) differing++
                worst = max(worst, diff)
            }
        }
        assertTrue(differing <= actual.width * actual.height / 200, "$name: $differing pixels differ (worst $worst)")
    }
}
