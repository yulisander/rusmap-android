package com.alex.rusmap.core.domain.route

import com.alex.rusmap.core.domain.format.RussianPlural
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.TravelMode
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Decides when to speak the next manoeuvre: once "far" ahead («Через 300 метров поверните налево») and once
 * "near" (the instruction itself). Thresholds depend on the travel mode. The final arrival is announced ahead in the
 * future tense («…вы прибудете в пункт назначения»); the "near" phrase is left to the arrival message itself.
 */
class GuidanceAnnouncer(private val mode: TravelMode) {
    private var announcedStep = -1
    private var announcedFar = false
    private var announcedNear = false

    /**
     * Returns the phrase to speak for this progress update, or null.
     * @param nextIsFinal the next step is the route's last one (the destination).
     */
    fun onProgress(progress: RouteProgress, nextIsFinal: Boolean = false): String? {
        val next = progress.nextStep ?: return null
        val stepIndex = progress.currentStepIndex + 1
        // GPS jitter near a manoeuvre can move the match back across a step boundary for a moment; going back must not
        // re-arm (and repeat) announcements that were already made.
        if (stepIndex < announcedStep) return null
        if (stepIndex != announcedStep) {
            announcedStep = stepIndex
            announcedFar = false
            announcedNear = false
        }
        val far = if (mode == TravelMode.CAR) FAR_CAR_METERS else FAR_SLOW_METERS
        val near = if (mode == TravelMode.CAR) NEAR_CAR_METERS else NEAR_SLOW_METERS
        val distance = progress.distanceToNextManeuverMeters
        val arrival = next.maneuver.type == ManeuverType.ARRIVE
        return when {
            distance <= near && !announcedNear -> {
                announcedNear = true
                announcedFar = true
                next.spokenInstruction.takeUnless { arrival && nextIsFinal }
            }
            distance <= far && distance > near && !announcedFar -> {
                announcedFar = true
                val phrase = if (arrival) {
                    next.spokenInstruction.replaceFirst(PAST_ARRIVAL, FUTURE_ARRIVAL)
                } else {
                    next.spokenInstruction.replaceFirstChar { it.lowercaseChar() }
                }
                "Через ${spokenDistance(distance)} $phrase"
            }
            else -> null
        }
    }

    fun reset() {
        announcedStep = -1
        announcedFar = false
        announcedNear = false
    }

    companion object {
        const val FAR_CAR_METERS = 300.0
        const val NEAR_CAR_METERS = 40.0
        const val FAR_SLOW_METERS = 100.0
        const val NEAR_SLOW_METERS = 15.0
        private const val PAST_ARRIVAL = "Вы прибыли"
        private const val FUTURE_ARRIVAL = "вы прибудете"

        /** «300 метров», «1 километр», «1,5 километра». */
        fun spokenDistance(meters: Double): String {
            if (meters < 1000) {
                val rounded = maxOf(10L, ((meters / 50).roundToLong() * 50))
                return RussianPlural.format(rounded, "метр", "метра", "метров")
            }
            val tenths = (meters / 100).roundToLong()
            return if (tenths % 10 == 0L) {
                RussianPlural.format(tenths / 10, "километр", "километра", "километров")
            } else {
                String.format(Locale.forLanguageTag("ru-RU"), "%.1f километра", tenths / 10.0)
            }
        }
    }
}
