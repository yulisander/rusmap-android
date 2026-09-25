package com.alex.rusmap.core.domain.format

import com.alex.rusmap.core.domain.model.CoordinateFormat
import com.alex.rusmap.core.domain.model.GeoPoint
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** Coordinates for display and copying. Decimal output is machine-friendly (dot, lat first). */
object CoordinateFormatter {
    fun format(point: GeoPoint, format: CoordinateFormat): String = when (format) {
        CoordinateFormat.DECIMAL -> decimal(point)
        CoordinateFormat.DMS -> dms(point)
    }

    fun decimal(point: GeoPoint, digits: Int = 5): String =
        "%.${digits}f, %.${digits}f".format(Locale.ROOT, point.latitude, point.longitude)

    /** «37°33′58,7″ с. ш., 126°58′40,4″ в. д.» */
    fun dms(point: GeoPoint): String {
        val lat = component(point.latitude, "с. ш.", "ю. ш.")
        val lon = component(point.longitude, "в. д.", "з. д.")
        return "$lat, $lon"
    }

    private fun component(value: Double, positive: String, negative: String): String {
        val a = abs(value)
        var degrees = floor(a).toInt()
        val minutesFull = (a - degrees) * 60
        var minutes = floor(minutesFull).toInt()
        var seconds = (minutesFull - minutes) * 60
        // Avoid «60,0″» after rounding to one decimal.
        if (Math.round(seconds * 10) >= 600) {
            seconds = 0.0
            minutes += 1
        }
        if (minutes >= 60) {
            minutes -= 60
            degrees += 1
        }
        val secondsText = String.format(Locale.forLanguageTag("ru-RU"), "%04.1f", seconds)
        return "$degrees°${minutes.toString().padStart(2, '0')}′$secondsText″ ${if (value >= 0) positive else negative}"
    }
}
