package com.alex.rusmap.core.domain.search

import com.alex.rusmap.core.domain.model.GeoPoint

/**
 * Recognises coordinates typed into the search box, so users can jump to a point without any
 * network request. Accepted: «37.5665, 126.978», «37.5665 126.978», «37,5665; 126,978»,
 * «N37.5665 E126.978», «37.5665N 126.978E», «37.5665 с.ш. 126.978 в.д.».
 */
object CoordinateParser {
    private val number = """([+-]?\d{1,3}(?:[.,]\d+)?)"""
    private val hemisphereLat = """(N|S|С|Ю|с\.?\s?ш\.?|ю\.?\s?ш\.?)"""
    private val hemisphereLon = """(E|W|В|З|в\.?\s?д\.?|з\.?\s?д\.?)"""

    private val plain = Regex("""^$number\s*[,;\s]\s*$number$""")
    private val prefixed = Regex("""^$hemisphereLat\s*$number\s*[,;]?\s*$hemisphereLon\s*$number$""", RegexOption.IGNORE_CASE)
    private val suffixed = Regex("""^$number\s*$hemisphereLat\s*[,;]?\s*$number\s*$hemisphereLon$""", RegexOption.IGNORE_CASE)

    fun parse(input: String): GeoPoint? {
        val text = input.trim().replace(' ', ' ')
        if (text.isEmpty()) return null
        plain.matchEntire(text)?.let { m ->
            val a = m.groupValues[1]
            val b = m.groupValues[2]
            // «37,5 126,9» and even «37,5,126,9» (Russian decimal commas) resolve to (37.5, 126.9).
            return toPoint(a, b, latNegative = false, lonNegative = false)
        }
        prefixed.matchEntire(text)?.let { m ->
            return toPoint(m.groupValues[2], m.groupValues[4], isSouth(m.groupValues[1]), isWest(m.groupValues[3]))
        }
        suffixed.matchEntire(text)?.let { m ->
            return toPoint(m.groupValues[1], m.groupValues[3], isSouth(m.groupValues[2]), isWest(m.groupValues[4]))
        }
        return null
    }

    private fun isSouth(h: String) = h.trim().lowercase().let { it.startsWith("s") || it.startsWith("ю") }
    private fun isWest(h: String) = h.trim().lowercase().let { it.startsWith("w") || it.startsWith("з") }

    private fun toPoint(latText: String, lonText: String, latNegative: Boolean, lonNegative: Boolean): GeoPoint? {
        var lat = latText.replace(',', '.').toDoubleOrNull() ?: return null
        var lon = lonText.replace(',', '.').toDoubleOrNull() ?: return null
        if (latNegative) lat = -kotlin.math.abs(lat)
        if (lonNegative) lon = -kotlin.math.abs(lon)
        return if (GeoPoint.isValid(lat, lon)) GeoPoint(lat, lon) else null
    }
}
