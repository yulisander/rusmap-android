package com.alex.rusmap.core.domain.model

/** WGS-84 coordinate. Construction validates ranges so invalid points never travel through the app. */
data class GeoPoint(val latitude: Double, val longitude: Double) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0) { "latitude out of range: $latitude" }
        require(longitude.isFinite() && longitude in -180.0..180.0) { "longitude out of range: $longitude" }
    }

    companion object {
        fun isValid(latitude: Double, longitude: Double): Boolean =
            latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0
    }
}
