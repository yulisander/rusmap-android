package com.alex.rusmap.core.domain.model

enum class TravelMode {
    CAR, WALK, BIKE, TRANSIT;

    /** Default simulation speed in metres per second (navigation preview only). */
    val simulationSpeedMps: Double
        get() = when (this) {
            CAR -> 13.9 // ≈50 km/h urban
            WALK -> 1.4
            BIKE -> 4.5
            TRANSIT -> 8.0
        }
}

/** Route avoidances a provider may support (OSRM `exclude` classes). */
enum class Avoidance { TOLLS, MOTORWAYS, FERRIES }

data class RouteOptions(
    val avoid: Set<Avoidance> = emptySet(),
    val alternatives: Boolean = true,
)

/** A route end/intermediate point with a human label (e.g. «Моё местоположение», a place title). */
data class Waypoint(
    val point: GeoPoint,
    val label: String,
    val placeId: String? = null,
)

data class RouteRequest(
    val origin: Waypoint,
    val destination: Waypoint,
    val via: List<Waypoint> = emptyList(),
    val mode: TravelMode,
    val options: RouteOptions = RouteOptions(),
) {
    val allWaypoints: List<Waypoint> get() = listOf(origin) + via + destination
}

/** What a route provider can do for a travel mode; unsupported UI controls are disabled with [reasons]. */
data class RouteCapabilities(
    val mode: TravelMode,
    val supported: Boolean,
    val supportsAlternatives: Boolean,
    val maxViaPoints: Int,
    val supportedAvoidances: Set<Avoidance>,
    val considersLiveTraffic: Boolean = false,
    /** Russian explanation shown when [supported] is false or a control is disabled. */
    val limitationNote: String? = null,
)

enum class ManeuverType {
    DEPART, ARRIVE, TURN, NEW_NAME, CONTINUE, MERGE, ON_RAMP, OFF_RAMP, FORK, END_OF_ROAD,
    ROUNDABOUT, ROTARY, ROUNDABOUT_TURN, EXIT_ROUNDABOUT, EXIT_ROTARY, USE_LANE, NOTIFICATION, UNKNOWN,
}

enum class ManeuverModifier { UTURN, SHARP_RIGHT, RIGHT, SLIGHT_RIGHT, STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT }

data class Maneuver(
    val type: ManeuverType,
    val modifier: ManeuverModifier?,
    val location: GeoPoint,
    val bearingBefore: Int = 0,
    val bearingAfter: Int = 0,
    /** Roundabout exit number (1-based) when relevant. */
    val exit: Int? = null,
)

data class RouteStep(
    val maneuver: Maneuver,
    val roadName: String?,
    val roadRef: String?,
    val distanceMeters: Double,
    val durationSeconds: Double,
    /** Russian instruction text for display. */
    val instruction: String,
    /** Russian text for speech synthesis (non-Cyrillic/Latin road names removed). */
    val spokenInstruction: String,
    val geometry: List<GeoPoint> = emptyList(),
    /** Index of the leg this step belongs to (0-based; legs are separated by via points). */
    val legIndex: Int = 0,
)

data class Route(
    val id: String,
    val mode: TravelMode,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val geometry: List<GeoPoint>,
    val steps: List<RouteStep>,
    /** Main roads summary from the provider, e.g. «Sejong-daero, Toegye-ro». */
    val summary: String? = null,
    val providerId: String,
    val origin: DataOrigin = DataOrigin.LIVE,
)
