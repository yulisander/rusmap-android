package com.alex.rusmap.core.domain.format

/**
 * Light-weight Russian rendering of OSM `opening_hours` values. The raw value is not interpreted
 * (no "open now" claims); tokens are translated so users can read it.
 */
object OpeningHoursFormatter {
    private val dayTokens = mapOf(
        "Mo" to "Пн", "Tu" to "Вт", "We" to "Ср", "Th" to "Чт", "Fr" to "Пт", "Sa" to "Сб", "Su" to "Вс",
        "PH" to "праздники", "SH" to "школьные каникулы",
    )
    private val wordTokens = mapOf(
        "off" to "выходной", "closed" to "закрыто", "open" to "открыто",
        "sunrise" to "восход", "sunset" to "закат",
    )
    private val tokenRegex = Regex("""\b(Mo|Tu|We|Th|Fr|Sa|Su|PH|SH|off|closed|open|sunrise|sunset)\b""")

    fun toRussian(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.equals("24/7", ignoreCase = true)) return "Круглосуточно"
        val translated = tokenRegex.replace(trimmed) { match ->
            val token = match.value
            dayTokens[token] ?: wordTokens[token] ?: token
        }
        return translated
            .replace(Regex("""\s*;\s*"""), "; ")
            .replace(Regex("""\s*,\s*"""), ", ")
            .replace("24/7", "круглосуточно")
    }
}
