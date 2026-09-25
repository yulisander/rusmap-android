package com.alex.rusmap.core.domain.route

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.LocationFix

/** How far a location fix may be trusted by live guidance. */
enum class FixQuality {
    /** Accurate enough to decide that the user left the route. */
    GOOD,

    /** Good enough to show progress, too vague to judge a route departure (or accuracy unknown). */
    COARSE,
}

enum class FixRejection { STALE, INACCURATE, OUT_OF_ORDER, IMPLAUSIBLE_JUMP }

sealed interface FixVerdict {
    data class Accepted(val fix: LocationFix, val quality: FixQuality) : FixVerdict
    data class Rejected(val reason: FixRejection) : FixVerdict
}

/**
 * Screens raw location fixes before they drive live guidance. It drops stale fixes (for example an old
 * "last known" position delivered first), very inaccurate ones, duplicates or out-of-order deliveries, and
 * single implausible jumps (multipath glitches). A jump that the following fix confirms is accepted, so a real
 * relocation (tunnel exit, ferry, restored signal) is not ignored forever.
 */
class FixAssessor(
    private val maxAgeMillis: Long = 10_000L,
    private val goodAccuracyMeters: Float = 35f,
    private val maxAccuracyMeters: Float = 100f,
    private val maxSpeedMetersPerSecond: Double = 70.0,
) {
    private var last: LocationFix? = null
    private var pendingJump: LocationFix? = null

    fun assess(fix: LocationFix, ageMillis: Long): FixVerdict {
        if (ageMillis > maxAgeMillis) return FixVerdict.Rejected(FixRejection.STALE)
        val accuracy = fix.accuracyMeters
        if (accuracy != null && (accuracy.isNaN() || accuracy > maxAccuracyMeters)) {
            return FixVerdict.Rejected(FixRejection.INACCURATE)
        }
        val previous = last
        if (previous != null) {
            val elapsed = elapsedBetween(previous, fix)
            if (elapsed <= 0L) return FixVerdict.Rejected(FixRejection.OUT_OF_ORDER)
            if (!plausible(previous, fix, elapsed)) {
                val candidate = pendingJump
                val confirmed = candidate != null && elapsedBetween(candidate, fix).let { it > 0L && plausible(candidate, fix, it) }
                if (!confirmed) {
                    pendingJump = fix
                    return FixVerdict.Rejected(FixRejection.IMPLAUSIBLE_JUMP)
                }
            }
        }
        pendingJump = null
        last = fix
        val quality = if (accuracy != null && accuracy <= goodAccuracyMeters) FixQuality.GOOD else FixQuality.COARSE
        return FixVerdict.Accepted(fix, quality)
    }

    /** Forget history, e.g. after a pause during which the user may have moved anywhere. */
    fun reset() {
        last = null
        pendingJump = null
    }

    private fun elapsedBetween(a: LocationFix, b: LocationFix): Long {
        val ea = a.elapsedRealtimeMillis
        val eb = b.elapsedRealtimeMillis
        return if (ea != null && eb != null) eb - ea else b.timeMillis - a.timeMillis
    }

    private fun plausible(a: LocationFix, b: LocationFix, elapsedMillis: Long): Boolean {
        val uncertainty = (a.accuracyMeters ?: 0f) + (b.accuracyMeters ?: 0f)
        val distance = GeoMath.distanceMeters(a.point, b.point) - uncertainty
        return distance <= maxSpeedMetersPerSecond * elapsedMillis / 1000.0 + JITTER_METERS
    }

    private companion object {
        const val JITTER_METERS = 20.0
    }
}
