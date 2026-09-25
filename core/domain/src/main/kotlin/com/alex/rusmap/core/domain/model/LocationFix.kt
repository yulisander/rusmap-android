package com.alex.rusmap.core.domain.model

/** A position fix from the device (never logged or persisted by the app). */
data class LocationFix(
    val point: GeoPoint,
    val accuracyMeters: Float?,
    val bearingDegrees: Float?,
    val speedMetersPerSecond: Float?,
    val timeMillis: Long,
)
