package com.alex.rusmap.core.domain.model

/** Traffic congestion levels for a traffic overlay. */
enum class CongestionLevel { FREE, MODERATE, HEAVY, BLOCKED }

data class TrafficSegment(
    val geometry: List<GeoPoint>,
    val level: CongestionLevel,
    val origin: DataOrigin,
)

/** Street-level imagery (Roadview-like) metadata. */
data class Panorama(
    val id: String,
    val location: GeoPoint,
    val headingDegrees: Double,
    val capturedAtIso: String?,
    /** Synthetic panoramas are generated locally in demo mode and are not photographs. */
    val synthetic: Boolean,
    val origin: DataOrigin,
)

/** Indoor map of a building. Room geometry uses a local metric frame (metres from the south-west corner). */
data class IndoorBuilding(
    val id: String,
    val name: String,
    /** Null for fictional demo buildings, which must not be anchored to a real map location. */
    val location: GeoPoint?,
    val widthMeters: Double,
    val depthMeters: Double,
    val floors: List<IndoorFloor>,
    val origin: DataOrigin,
)

data class IndoorFloor(val level: Int, val name: String, val rooms: List<IndoorRoom>)

enum class IndoorRoomKind { SHOP, FOOD, SERVICE, TOILET, ELEVATOR, STAIRS, ENTRANCE, CORRIDOR, OTHER }

data class IndoorRoom(
    val id: String,
    val name: String,
    val kind: IndoorRoomKind,
    /** Rectangle in metres within the building frame. */
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
)
