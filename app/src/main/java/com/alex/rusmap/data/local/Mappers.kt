package com.alex.rusmap.data.local

import com.alex.rusmap.core.data.transfer.UserDataJson
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.PlaceSnapshot
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.Waypoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Entity ↔ domain conversions. Rows with corrupt values are skipped rather than crashing the UI. */
internal object Mappers {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class ViaPoint(val label: String, val lat: Double, val lon: Double)

    fun FavoriteGroupEntity.toDomain() = FavoriteGroup(
        id = id,
        name = name,
        color = GroupColor.fromKey(colorKey) ?: GroupColor.TEAL,
        icon = GroupIcon.fromKey(iconKey) ?: GroupIcon.STAR,
        sortOrder = sortOrder,
        createdAt = createdAt,
    )

    fun FavoritePlaceEntity.toDomain(): FavoritePlace? {
        if (!GeoPoint.isValid(latitude, longitude)) return null
        return FavoritePlace(id, groupId, title, note, GeoPoint(latitude, longitude), address, typeLabel, sourceId, createdAt, updatedAt)
    }

    fun FavoritePlace.toEntity() = FavoritePlaceEntity(
        id = id,
        groupId = groupId,
        title = title,
        note = note,
        latitude = location.latitude,
        longitude = location.longitude,
        address = address,
        typeLabel = typeLabel,
        sourceId = sourceId,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    fun ShortcutEntity.toDomain(): Shortcut? {
        val kind = ShortcutKind.fromKey(kind) ?: return null
        if (!GeoPoint.isValid(latitude, longitude)) return null
        return Shortcut(kind, title, GeoPoint(latitude, longitude), address, updatedAt)
    }

    fun Shortcut.toEntity() = ShortcutEntity(kind.key, title, location.latitude, location.longitude, address, updatedAt)

    fun SearchHistoryEntity.toDomain(): SearchHistoryEntry {
        val lat = placeLatitude
        val lon = placeLongitude
        val snapshot = if (placeTitle != null && lat != null && lon != null && GeoPoint.isValid(lat, lon)) {
            PlaceSnapshot(placeId, placeTitle, GeoPoint(lat, lon), placeAddress)
        } else {
            null
        }
        return SearchHistoryEntry(id, query, snapshot, createdAt)
    }

    fun RouteHistoryEntity.toDomain(): RouteHistoryEntry? {
        val mode = UserDataJson.modeFromKey(mode) ?: return null
        if (!GeoPoint.isValid(originLatitude, originLongitude) || !GeoPoint.isValid(destinationLatitude, destinationLongitude)) {
            return null
        }
        val via = runCatching { json.decodeFromString<List<ViaPoint>>(viaJson) }.getOrDefault(emptyList())
            .filter { GeoPoint.isValid(it.lat, it.lon) }
            .map { Waypoint(GeoPoint(it.lat, it.lon), it.label) }
        return RouteHistoryEntry(
            id = id,
            origin = Waypoint(GeoPoint(originLatitude, originLongitude), originLabel),
            destination = Waypoint(GeoPoint(destinationLatitude, destinationLongitude), destinationLabel),
            via = via,
            mode = mode,
            distanceMeters = distanceMeters,
            durationSeconds = durationSeconds,
            geometryPolyline6 = geometry,
            createdAt = createdAt,
        )
    }

    fun RouteHistoryEntry.toEntity() = RouteHistoryEntity(
        id = 0,
        originLabel = origin.label,
        originLatitude = origin.point.latitude,
        originLongitude = origin.point.longitude,
        destinationLabel = destination.label,
        destinationLatitude = destination.point.latitude,
        destinationLongitude = destination.point.longitude,
        viaJson = json.encodeToString(via.map { ViaPoint(it.label, it.point.latitude, it.point.longitude) }),
        mode = UserDataJson.modeKey(mode),
        distanceMeters = distanceMeters,
        durationSeconds = durationSeconds,
        geometry = geometryPolyline6,
        createdAt = createdAt,
    )

}
