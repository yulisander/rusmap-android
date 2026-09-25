package com.alex.rusmap.core.domain.format

import com.alex.rusmap.core.domain.model.UnitSystem
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToLong

/** Human-friendly Russian distances: «50 м», «850 м», «1,2 км», «15 км», «0,3 ми», «250 фт». */
object DistanceFormatter {
    private val RU = Locale.forLanguageTag("ru-RU")
    const val METERS_PER_MILE = 1609.344
    const val METERS_PER_FOOT = 0.3048

    fun format(meters: Double, units: UnitSystem = UnitSystem.METRIC): String {
        val m = if (meters.isFinite()) meters.coerceAtLeast(0.0) else 0.0
        return when (units) {
            UnitSystem.METRIC -> metric(m)
            UnitSystem.IMPERIAL -> imperial(m)
        }
    }

    private fun metric(m: Double): String = when {
        m < 100 -> "${roundTo(m, 5)} м"
        m < 1000 -> "${roundTo(m, 10)} м".let { if (it == "1000 м") "1 км" else it }
        m < 10_000 -> "${oneDecimal(m / 1000.0)} км"
        else -> "${(m / 1000.0).roundToLong()} км"
    }

    private fun imperial(m: Double): String {
        val miles = m / METERS_PER_MILE
        return if (miles < 0.1) {
            "${roundTo(m / METERS_PER_FOOT, 10)} фт"
        } else if (miles < 10) {
            "${oneDecimal(miles)} ми"
        } else {
            "${miles.roundToLong()} ми"
        }
    }

    private fun roundTo(value: Double, step: Int): Long = ((value / step).roundToLong() * step)

    private fun oneDecimal(value: Double): String {
        val df = DecimalFormat("0.#", DecimalFormatSymbols.getInstance(RU))
        df.roundingMode = RoundingMode.HALF_UP
        return df.format(value)
    }
}
