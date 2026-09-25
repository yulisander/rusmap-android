package com.alex.rusmap.core.domain.search

import java.text.Normalizer
import java.util.Locale

/** Normalises user input for matching: trims, collapses spaces, lower-cases, «ё» → «е». */
object TextNormalizer {
    private val spaces = Regex("""\s+""")
    private val controlChars = Regex("""[\p{Cntrl}&&[^\n\t]]""")

    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace(controlChars, "")
            .trim()
            .replace(spaces, " ")
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')

    /** Cleans a query before it is stored or sent: trimmed, single-spaced, no control characters, bounded length. */
    fun sanitizeQuery(text: String, maxLength: Int = MAX_QUERY_LENGTH): String =
        Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace(controlChars, "")
            .trim()
            .replace(spaces, " ")
            .take(maxLength)

    const val MAX_QUERY_LENGTH = 200
}
