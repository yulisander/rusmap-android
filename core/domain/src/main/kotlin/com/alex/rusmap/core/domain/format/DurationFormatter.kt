package com.alex.rusmap.core.domain.format

import kotlin.math.roundToLong

/** Russian durations: «< 1 мин», «12 мин», «1 ч 5 мин», «2 ч», «1 д 3 ч». */
object DurationFormatter {
    fun format(seconds: Double): String {
        val total = if (seconds.isFinite()) seconds.coerceAtLeast(0.0) else 0.0
        if (total < 60) return "< 1 мин"
        val minutesTotal = (total / 60.0).roundToLong()
        val days = minutesTotal / (24 * 60)
        val hours = (minutesTotal % (24 * 60)) / 60
        val minutes = minutesTotal % 60
        return when {
            days > 0 -> if (hours > 0) "$days д $hours ч" else "$days д"
            hours > 0 -> if (minutes > 0) "$hours ч $minutes мин" else "$hours ч"
            else -> "$minutes мин"
        }
    }

    /** Long form for accessibility/TTS: «1 час 5 минут». */
    fun formatLong(seconds: Double): String {
        val total = if (seconds.isFinite()) seconds.coerceAtLeast(0.0) else 0.0
        if (total < 60) return "меньше минуты"
        val minutesTotal = (total / 60.0).roundToLong()
        val hours = minutesTotal / 60
        val minutes = minutesTotal % 60
        val h = if (hours > 0) RussianPlural.format(hours, "час", "часа", "часов") else null
        val m = if (minutes > 0) RussianPlural.format(minutes, "минута", "минуты", "минут") else null
        return listOfNotNull(h, m).joinToString(" ")
    }
}
