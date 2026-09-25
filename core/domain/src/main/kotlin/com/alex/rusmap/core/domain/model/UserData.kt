package com.alex.rusmap.core.domain.model

/** Palette for favourite groups (stable keys are stored and exported). */
enum class GroupColor(val key: String, val argb: Long) {
    RED("red", 0xFFD32F2F),
    ORANGE("orange", 0xFFEF6C00),
    AMBER("amber", 0xFFFFA000),
    GREEN("green", 0xFF388E3C),
    TEAL("teal", 0xFF00897B),
    BLUE("blue", 0xFF1E88E5),
    INDIGO("indigo", 0xFF3949AB),
    PURPLE("purple", 0xFF8E24AA),
    PINK("pink", 0xFFD81B60),
    GREY("grey", 0xFF616161);

    companion object {
        fun fromKey(key: String?): GroupColor? = entries.firstOrNull { it.key == key }
    }
}

/** Icon set for favourite groups (stable keys are stored and exported). */
enum class GroupIcon(val key: String) {
    STAR("star"), HEART("heart"), FLAG("flag"), FOOD("food"), CAFE("cafe"), SHOP("shop"),
    TRAVEL("travel"), WORK("work"), HOME("home"), PIN("pin");

    companion object {
        fun fromKey(key: String?): GroupIcon? = entries.firstOrNull { it.key == key }
    }
}

data class FavoriteGroup(
    val id: Long,
    val name: String,
    val color: GroupColor,
    val icon: GroupIcon,
    val sortOrder: Int,
    val createdAt: Long,
)

data class FavoritePlace(
    val id: Long,
    val groupId: Long?,
    val title: String,
    val note: String,
    val location: GeoPoint,
    val address: String?,
    val typeLabel: String?,
    /** Provider place id (e.g. `osm:N123`) to recognise already-saved places. */
    val sourceId: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

enum class ShortcutKind(val key: String) {
    HOME("home"), WORK("work");

    companion object {
        fun fromKey(key: String?): ShortcutKind? = entries.firstOrNull { it.key == key }
    }
}

data class Shortcut(
    val kind: ShortcutKind,
    val title: String,
    val location: GeoPoint,
    val address: String?,
    val updatedAt: Long,
)

/** Minimal copy of a place stored in history so history works offline. */
data class PlaceSnapshot(
    val placeId: String?,
    val title: String,
    val location: GeoPoint,
    val address: String?,
)

data class SearchHistoryEntry(
    val id: Long,
    val query: String,
    /** The result the user opened, if any. */
    val place: PlaceSnapshot?,
    val createdAt: Long,
)

data class RouteHistoryEntry(
    val id: Long,
    val origin: Waypoint,
    val destination: Waypoint,
    val via: List<Waypoint>,
    val mode: TravelMode,
    val distanceMeters: Double,
    val durationSeconds: Double,
    /** Encoded polyline (precision 6) of the chosen route; lets the summary be shown offline. */
    val geometryPolyline6: String?,
    val createdAt: Long,
)
