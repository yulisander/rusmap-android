package com.alex.rusmap.core.domain.model

/** A position fix from the device (never logged or persisted by the app). */
data class LocationFix(
    val point: GeoPoint,
    val accuracyMeters: Float?,
    val bearingDegrees: Float?,
    val speedMetersPerSecond: Float?,
    /** Wall-clock time of the fix (UTC milliseconds). */
    val timeMillis: Long,
    /** Monotonic time of the fix (Android `elapsedRealtime` base); preferred for age checks when known. */
    val elapsedRealtimeMillis: Long? = null,
) {
    /**
     * Age of the fix at the given moment. The monotonic timestamp wins because the wall clock (and GPS time)
     * can jump; a fix that claims to come from the future counts as fresh rather than negative-aged.
     */
    fun ageMillis(elapsedRealtimeNowMillis: Long, wallNowMillis: Long): Long {
        val age = elapsedRealtimeMillis?.let { elapsedRealtimeNowMillis - it } ?: (wallNowMillis - timeMillis)
        return age.coerceAtLeast(0L)
    }
}
