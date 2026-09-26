package com.alex.rusmap.core.domain.search

import com.alex.rusmap.core.domain.model.GeoPoint

/**
 * Recognises coordinates typed into the search box, so users can jump to a point without any
 * network request. Accepted: «37.5665, 126.978», «37.5665 126.978», «37,5665; 126,978»,
 * «N37.5665 E126.978», «37.5665N 126.978E», «37.5665 с.ш. 126.978 в.д.», and degrees with minutes and seconds as
 * Russian Wikipedia and Google Maps write them: «55°45′21″ с. ш. 37°37′04″ в. д.», «55°45'21.0"N 37°37'04.0"E».
 */
object CoordinateParser {
    private val number = """([+-]?\d{1,3}(?:[.,]\d+)?)"""
    private val hemisphereLat = """(N|S|С|Ю|с\.?\s?ш\.?|ю\.?\s?ш\.?)"""
    private val hemisphereLon = """(E|W|В|З|в\.?\s?д\.?|з\.?\s?д\.?)"""

    private val plain = Regex("""^$number\s*[,;\s]\s*$number$""")
    private val prefixed = Regex("""^$hemisphereLat\s*$number\s*[,;]?\s*$hemisphereLon\s*$number$""", RegexOption.IGNORE_CASE)
    private val suffixed = Regex("""^$number\s*$hemisphereLat\s*[,;]?\s*$number\s*$hemisphereLon$""", RegexOption.IGNORE_CASE)

    // Degrees (°) with optional minutes (′) and seconds (″); hemispheres all before or all after the numbers, or none.
    private val hemisphere = """(N|S|E|W|С|Ю|В|З|[сю]\.?\s?ш\.?|[вз]\.?\s?д\.?)"""
    private val angle = """(\d{1,3}(?:[.,]\d+)?)\s*°(?:\s*(\d{1,2}(?:[.,]\d+)?)\s*')?(?:\s*(\d{1,2}(?:[.,]\d+)?)\s*")?"""
    private val anglesPrefixed = Regex("""^$hemisphere\s*$angle\s*[,;]?\s*$hemisphere\s*$angle$""", RegexOption.IGNORE_CASE)
    private val anglesSuffixed = Regex("""^$angle\s*$hemisphere\s*[,;]?\s*$angle\s*$hemisphere$""", RegexOption.IGNORE_CASE)
    private val anglesPlain = Regex("""^$angle\s*[,;\s]\s*$angle$""")

    fun parse(input: String): GeoPoint? {
        val text = input.trim().replace(' ', ' ').replace('\u202F', ' ')
        if (text.isEmpty()) return null
        parseDegreesMinutesSeconds(text)?.let { return it }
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

    private fun parseDegreesMinutesSeconds(text: String): GeoPoint? {
        if ('°' !in text && 'º' !in text && '˚' !in text) return null
        val normalized = text.replace('º', '°').replace('˚', '°')
            .replace('′', '\'').replace('’', '\'').replace('‘', '\'').replace('´', '\'')
            .replace("''", "\"").replace('″', '"').replace('”', '"').replace('“', '"')
        val (first, second) = anglesPrefixed.matchEntire(normalized)?.groupValues?.let { g ->
            Angle(g[2], g[3], g[4], g[1]) to Angle(g[6], g[7], g[8], g[5])
        } ?: anglesSuffixed.matchEntire(normalized)?.groupValues?.let { g ->
            Angle(g[1], g[2], g[3], g[4]) to Angle(g[5], g[6], g[7], g[8])
        } ?: anglesPlain.matchEntire(normalized)?.groupValues?.let { g ->
            Angle(g[1], g[2], g[3], "") to Angle(g[4], g[5], g[6], "")
        } ?: return null
        // Latitude first, unless the hemispheres say otherwise («37°37′04″ в. д. 55°45′21″ с. ш.»).
        val (lat, lon) = if (first.isLongitude && !second.isLongitude) second to first else first to second
        if (lat.isLongitude || (lon.hemisphere.isNotEmpty() && !lon.isLongitude)) return null
        val latValue = lat.degrees() ?: return null
        val lonValue = lon.degrees() ?: return null
        val latitude = if (isSouth(lat.hemisphere)) -latValue else latValue
        val longitude = if (isWest(lon.hemisphere)) -lonValue else lonValue
        return if (GeoPoint.isValid(latitude, longitude)) GeoPoint(latitude, longitude) else null
    }

    private class Angle(val deg: String, val min: String, val sec: String, val hemisphere: String) {
        val isLongitude: Boolean
            get() = hemisphere.trim().lowercase().let { h -> h.startsWith("e") || h.startsWith("w") || h.startsWith("в") || h.startsWith("з") }

        fun degrees(): Double? {
            val d = deg.replace(',', '.').toDoubleOrNull() ?: return null
            val m = if (min.isEmpty()) 0.0 else min.replace(',', '.').toDoubleOrNull() ?: return null
            val s = if (sec.isEmpty()) 0.0 else sec.replace(',', '.').toDoubleOrNull() ?: return null
            if (m >= 60 || s >= 60) return null
            return d + m / 60 + s / 3600
        }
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
