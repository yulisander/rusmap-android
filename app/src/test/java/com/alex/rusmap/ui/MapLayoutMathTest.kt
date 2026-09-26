package com.alex.rusmap.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.ui.map.MIN_FIT_FRACTION
import com.alex.rusmap.ui.map.MapControlSet
import com.alex.rusmap.ui.map.ObscuredPx
import com.alex.rusmap.ui.map.ScaleBarMath
import com.alex.rusmap.ui.map.fitIntoView
import com.alex.rusmap.ui.map.mapControlsFitting
import com.alex.rusmap.ui.map.obscured
import com.alex.rusmap.ui.map.settledValue
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapLayoutMathTest {
    @Test
    fun `fit padding is scaled down on small maps and kept on large ones`() {
        val padding = intArrayOf(100, 600, 150, 700)
        assertContentEquals(padding, fitIntoView(padding, 1080f, 4000f))
        val scaled = fitIntoView(padding, 1080f, 1400f)
        assertTrue(scaled[1] + scaled[3] <= (1400 * (1 - MIN_FIT_FRACTION)).toInt())
        assertTrue(scaled[1] < 600 && scaled[3] < 700)
        assertEquals(100, scaled[0])
        assertContentEquals(padding, fitIntoView(padding, 0f, 0f))
    }

    @Test
    fun `map controls drop 3D, then zoom, then layers to fit a short map`() {
        // 3D, zoom in, zoom out (48 dp each with 8 dp spacing) and the 56 dp location button need 224 dp.
        assertEquals(MapControlSet(layers = false, tilt = true, zoom = true), mapControlsFitting(Dp.Infinity, layers = false, compass = false))
        assertEquals(MapControlSet(layers = false, tilt = true, zoom = true), mapControlsFitting(224.dp, layers = false, compass = false))
        assertEquals(MapControlSet(layers = false, tilt = false, zoom = true), mapControlsFitting(223.dp, layers = false, compass = false))
        // Emulator QA, 360 dp phone: ~92 dp between the route planner and the results — only «Моё местоположение» fits.
        assertEquals(MapControlSet(layers = false, tilt = false, zoom = false), mapControlsFitting(92.dp, layers = false, compass = false))
        assertEquals(MapControlSet(layers = true, tilt = false, zoom = false), mapControlsFitting(112.dp, layers = true, compass = false))
        assertEquals(MapControlSet(layers = false, tilt = false, zoom = false), mapControlsFitting(112.dp, layers = true, compass = true), "the compass stays")
        assertEquals(MapControlSet(layers = false, tilt = false, zoom = false), mapControlsFitting((-10).dp, layers = true, compass = false))
    }

    @Test
    fun `covered map heights come from the overlays around it`() {
        // Phone map area 1080×2190 px: search bar and chips end at 282 px; results panel from 1254 px with the
        // attribution strip above it from 1092 px (emulator QA: a constant 340 dp bottom padding hid the lowest results).
        val area = androidx.compose.ui.geometry.Rect(0f, 0f, 1080f, 2190f)
        assertEquals(ObscuredPx(282f, 1098f), obscured(area, 282f, listOf(1254f, 1092f)))
        assertEquals(ObscuredPx(282f, 1098f), obscured(area, 282f, listOf(null, 1092f)), "no panel: the attribution strip still covers")
        assertEquals(ObscuredPx(0f, 0f), obscured(area, null, listOf(null, null)))
        assertEquals(ObscuredPx(2190f, 2190f), obscured(area, 5000f, listOf(-10f)), "clamped to the area")
        assertEquals(ObscuredPx(0f, 0f), obscured(androidx.compose.ui.geometry.Rect.Zero, 282f, listOf(1254f)))
    }

    @Test
    fun `a fit waits until the panel padding has settled`() = kotlinx.coroutines.test.runTest {
        // Emulator QA: on route arrival the results panel was reported a few frames after the fit command, so the
        // automatic fit still used the old padding and the route start ended under the panel.
        // The old height is reported for four frames before the panel's real size arrives.
        val reported = ArrayDeque(listOf(200, 200, 200, 200, 900, 1063, 1063, 1063, 1063, 1063, 1063))
        var frames = 0
        var value = reported.first()
        val settled = settledValue(
            current = { value },
            awaitFrame = {
                frames++
                reported.removeFirstOrNull()?.let { value = it }
            },
            same = { a: Int, b: Int -> a == b },
        )
        assertEquals(1063, settled)
        assertTrue(frames <= 11)

        var endless = 0
        val bounded = settledValue(current = { endless }, awaitFrame = { endless++ }, same = { a: Int, b: Int -> a == b }, maxFrames = 30)
        // A padding that is already stable is still read for the minimum number of frames.
        var calls = 0
        settledValue(current = { 5 }, awaitFrame = { calls++ }, same = { a: Int, b: Int -> a == b })
        assertEquals(8, calls)
        assertEquals(30, bounded, "a padding that never settles is used after maxFrames")
    }

    @Test
    fun `a route fits between the phone planner and results panel`() {
        // Emulator QA: 1080×2190 px map at 2.625 px/dp, walk planner 231 dp and results panel 389 dp (+16 dp margins).
        // The old 30 % minimum shrank this padding, so the route ended under the results panel.
        val padding = intArrayOf(126, 648, 189, 1063)
        assertContentEquals(padding, fitIntoView(padding, 1080f, 2190f))
    }

    @Test
    fun `scale bar picks round distances that fit`() {
        val metric = ScaleBarMath.compute(metersPerDp = 3.0, maxDp = 96f, units = UnitSystem.METRIC)!!
        assertEquals(200.0, metric.meters, 1e-9)
        assertTrue(metric.widthDp <= 96f)
        val km = ScaleBarMath.compute(metersPerDp = 60.0, maxDp = 96f, units = UnitSystem.METRIC)!!
        assertEquals(5000.0, km.meters, 1e-9)
        val imperial = ScaleBarMath.compute(metersPerDp = 3.0, maxDp = 96f, units = UnitSystem.IMPERIAL)!!
        assertEquals(500 * 0.3048, imperial.meters, 1e-6)
        assertNull(ScaleBarMath.compute(metersPerDp = 0.0, maxDp = 96f, units = UnitSystem.METRIC))
    }
}
