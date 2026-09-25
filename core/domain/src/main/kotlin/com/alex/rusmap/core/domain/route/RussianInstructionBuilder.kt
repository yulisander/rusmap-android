package com.alex.rusmap.core.domain.route

import com.alex.rusmap.core.domain.model.Maneuver
import com.alex.rusmap.core.domain.model.ManeuverModifier
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.TravelMode

/**
 * Builds Russian manoeuvre instructions from provider-neutral manoeuvre data.
 * Display text keeps road names as provided (Korean names are preserved); spoken text drops names
 * written in scripts a Russian TTS voice cannot pronounce.
 */
object RussianInstructionBuilder {

    data class Instruction(val text: String, val spoken: String)

    fun build(
        maneuver: Maneuver,
        roadName: String?,
        roadRef: String?,
        mode: TravelMode,
        isLastLeg: Boolean = true,
    ): Instruction {
        val road = roadLabel(roadName, roadRef)
        val speakableRoad = road?.takeIf { isSpeakable(it) }
        return Instruction(
            text = sentence(maneuver, road, mode, isLastLeg),
            spoken = sentence(maneuver, speakableRoad, mode, isLastLeg),
        )
    }

    fun roadLabel(name: String?, ref: String?): String? {
        val n = name?.trim().orEmpty()
        val r = ref?.trim().orEmpty()
        return when {
            n.isNotEmpty() && r.isNotEmpty() && !n.contains(r) -> "$n ($r)"
            n.isNotEmpty() -> n
            r.isNotEmpty() -> r
            else -> null
        }
    }

    /** True when the text only uses Cyrillic, Latin, digits and punctuation. */
    fun isSpeakable(text: String): Boolean = text.all { ch ->
        !ch.isLetter() || Character.UnicodeScript.of(ch.code).let {
            it == Character.UnicodeScript.CYRILLIC || it == Character.UnicodeScript.LATIN
        }
    }

    private fun sentence(m: Maneuver, road: String?, mode: TravelMode, isLastLeg: Boolean): String {
        val onRoad = road?.let { " на «$it»" }.orEmpty()
        val alongRoad = road?.let { " по «$it»" }.orEmpty()
        return when (m.type) {
            ManeuverType.DEPART -> {
                val dir = compassDirection(m.bearingAfter)
                val verb = if (mode == TravelMode.WALK) "Идите" else "Двигайтесь"
                "$verb на $dir$alongRoad"
            }
            ManeuverType.ARRIVE -> {
                val target = if (isLastLeg) "Вы прибыли в пункт назначения" else "Вы прибыли в промежуточную точку"
                when (m.modifier) {
                    ManeuverModifier.LEFT, ManeuverModifier.SLIGHT_LEFT, ManeuverModifier.SHARP_LEFT -> "$target, он слева"
                    ManeuverModifier.RIGHT, ManeuverModifier.SLIGHT_RIGHT, ManeuverModifier.SHARP_RIGHT -> "$target, он справа"
                    else -> target
                }
            }
            ManeuverType.TURN -> when (m.modifier) {
                ManeuverModifier.UTURN -> "Развернитесь$onRoad"
                ManeuverModifier.STRAIGHT, null -> "Продолжайте прямо$alongRoad"
                else -> turnPhrase(m.modifier).replaceFirstChar { it.uppercaseChar() } + onRoad
            }
            ManeuverType.END_OF_ROAD -> when (m.modifier) {
                ManeuverModifier.UTURN -> "В конце дороги развернитесь$onRoad"
                ManeuverModifier.STRAIGHT, null -> "В конце дороги продолжайте прямо$alongRoad"
                else -> "В конце дороги ${turnPhrase(m.modifier)}$onRoad"
            }
            ManeuverType.NEW_NAME -> "Продолжайте движение$alongRoad"
            ManeuverType.CONTINUE -> when (m.modifier) {
                ManeuverModifier.SLIGHT_LEFT, ManeuverModifier.LEFT -> "Держитесь левее$alongRoad"
                ManeuverModifier.SLIGHT_RIGHT, ManeuverModifier.RIGHT -> "Держитесь правее$alongRoad"
                ManeuverModifier.UTURN -> "Развернитесь$onRoad"
                else -> "Продолжайте прямо$alongRoad"
            }
            ManeuverType.MERGE -> when (sideOf(m.modifier)) {
                Side.LEFT -> "Перестройтесь в левый поток$onRoad"
                Side.RIGHT -> "Перестройтесь в правый поток$onRoad"
                null -> "Перестройтесь в поток$onRoad"
            }
            ManeuverType.ON_RAMP -> "Сверните${directionWord(m.modifier)} на въезд$onRoad"
            ManeuverType.OFF_RAMP -> "Сверните${directionWord(m.modifier)} на съезд$onRoad"
            ManeuverType.FORK -> when (m.modifier) {
                ManeuverModifier.LEFT, ManeuverModifier.SLIGHT_LEFT, ManeuverModifier.SHARP_LEFT ->
                    "На развилке держитесь левее$onRoad"
                ManeuverModifier.RIGHT, ManeuverModifier.SLIGHT_RIGHT, ManeuverModifier.SHARP_RIGHT ->
                    "На развилке держитесь правее$onRoad"
                else -> "На развилке продолжайте прямо$onRoad"
            }
            ManeuverType.ROUNDABOUT, ManeuverType.ROTARY -> {
                val exit = m.exit
                if (exit != null && exit > 0) {
                    "На круговом движении выполните ${ordinalExit(exit)} съезд$onRoad"
                } else {
                    "Въезжайте на круговое движение$onRoad"
                }
            }
            ManeuverType.ROUNDABOUT_TURN -> when (m.modifier) {
                ManeuverModifier.STRAIGHT, null -> "На круговом движении продолжайте прямо$alongRoad"
                else -> "На круговом движении ${turnPhrase(m.modifier)}$onRoad"
            }
            ManeuverType.EXIT_ROUNDABOUT, ManeuverType.EXIT_ROTARY -> "Съезжайте с кругового движения$onRoad"
            ManeuverType.USE_LANE, ManeuverType.NOTIFICATION, ManeuverType.UNKNOWN -> "Продолжайте движение$alongRoad"
        }
    }

    /** Lower-case turn phrase, e.g. «поверните плавно направо». */
    private fun turnPhrase(modifier: ManeuverModifier?): String = when (modifier) {
        ManeuverModifier.SHARP_RIGHT -> "поверните резко направо"
        ManeuverModifier.RIGHT -> "поверните направо"
        ManeuverModifier.SLIGHT_RIGHT -> "поверните плавно направо"
        ManeuverModifier.SHARP_LEFT -> "поверните резко налево"
        ManeuverModifier.LEFT -> "поверните налево"
        ManeuverModifier.SLIGHT_LEFT -> "поверните плавно налево"
        ManeuverModifier.UTURN -> "развернитесь"
        ManeuverModifier.STRAIGHT, null -> "продолжайте прямо"
    }

    private enum class Side { LEFT, RIGHT }

    private fun sideOf(modifier: ManeuverModifier?): Side? = when (modifier) {
        ManeuverModifier.LEFT, ManeuverModifier.SLIGHT_LEFT, ManeuverModifier.SHARP_LEFT -> Side.LEFT
        ManeuverModifier.RIGHT, ManeuverModifier.SLIGHT_RIGHT, ManeuverModifier.SHARP_RIGHT -> Side.RIGHT
        else -> null
    }

    /** « направо» / « налево» / "" for ramp manoeuvres. */
    private fun directionWord(modifier: ManeuverModifier?): String = when (sideOf(modifier)) {
        Side.LEFT -> " налево"
        Side.RIGHT -> " направо"
        null -> ""
    }

    private val ordinals = listOf(
        "первый", "второй", "третий", "четвёртый", "пятый", "шестой", "седьмой", "восьмой", "девятый", "десятый",
    )

    fun ordinalExit(exit: Int): String = ordinals.getOrNull(exit - 1) ?: "$exit-й"

    /** «север», «северо-восток», … for a bearing in degrees. */
    fun compassDirection(bearing: Int): String {
        val names = listOf("север", "северо-восток", "восток", "юго-восток", "юг", "юго-запад", "запад", "северо-запад")
        val normalized = ((bearing % 360) + 360) % 360
        return names[((normalized + 22.5) / 45.0).toInt() % 8]
    }
}
