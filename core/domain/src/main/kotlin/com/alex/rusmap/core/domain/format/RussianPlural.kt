package com.alex.rusmap.core.domain.format

/** Russian plural category selection (1 минута, 2 минуты, 5 минут, 21 минута, 11 минут). */
object RussianPlural {
    fun select(n: Long, one: String, few: String, many: String): String {
        val abs = kotlin.math.abs(n)
        val mod10 = abs % 10
        val mod100 = abs % 100
        return when {
            mod10 == 1L && mod100 != 11L -> one
            mod10 in 2L..4L && mod100 !in 12L..14L -> few
            else -> many
        }
    }

    fun format(n: Long, one: String, few: String, many: String): String = "$n ${select(n, one, few, many)}"
}
