package com.alex.rusmap.core.domain.model

import java.time.Instant

enum class TransitVehicle { SUBWAY, BUS, TRAIN, TRAM, FERRY, WALK }

data class TransitLine(
    val id: String,
    val shortName: String,
    val longName: String,
    val vehicle: TransitVehicle,
    /** ARGB colour of the line. */
    val color: Long,
)

data class TransitStop(
    val id: String,
    val name: String,
    val location: GeoPoint,
    val lineIds: List<String>,
    val origin: DataOrigin,
)

data class TransitLeg(
    val vehicle: TransitVehicle,
    val line: TransitLine?,
    val fromName: String,
    val toName: String,
    val departure: Instant,
    val arrival: Instant,
    val stopCount: Int = 0,
    val distanceMeters: Double = 0.0,
)

data class TransitItinerary(
    val id: String,
    val legs: List<TransitLeg>,
    val origin: DataOrigin,
) {
    val departure: Instant get() = legs.first().departure
    val arrival: Instant get() = legs.last().arrival
    val durationSeconds: Long get() = arrival.epochSecond - departure.epochSecond
    val transfers: Int get() = (legs.count { it.vehicle != TransitVehicle.WALK } - 1).coerceAtLeast(0)
    val walkingMeters: Double get() = legs.filter { it.vehicle == TransitVehicle.WALK }.sumOf { it.distanceMeters }
}

data class TransitArrival(
    val line: TransitLine,
    val headsign: String,
    val arrivesAt: Instant,
    val origin: DataOrigin,
)

enum class AlertSeverity { INFO, WARNING, SEVERE }

data class ServiceAlert(
    val id: String,
    val title: String,
    val description: String,
    val severity: AlertSeverity,
    val lineIds: List<String>,
    val origin: DataOrigin,
)
