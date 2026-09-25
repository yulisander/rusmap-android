package com.alex.rusmap.ui

import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.ui.map.ScaleBarMath
import com.alex.rusmap.ui.map.MIN_FIT_FRACTION
import com.alex.rusmap.ui.map.fitIntoView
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
