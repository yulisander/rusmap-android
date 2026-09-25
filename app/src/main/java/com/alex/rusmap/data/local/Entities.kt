package com.alex.rusmap.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "favorite_groups")
data class FavoriteGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val colorKey: String,
    val iconKey: String,
    val sortOrder: Int,
    val createdAt: Long,
)

@Entity(
    tableName = "favorite_places",
    foreignKeys = [
        ForeignKey(
            entity = FavoriteGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("groupId"), Index("sourceId")],
)
data class FavoritePlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: Long?,
    val title: String,
    val note: String,
    val latitude: Double,
    val longitude: Double,
    val address: String?,
    val typeLabel: String?,
    val sourceId: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "shortcuts")
data class ShortcutEntity(
    @PrimaryKey val kind: String,
    val title: String,
    val latitude: Double,
    val longitude: Double,
    val address: String?,
    val updatedAt: Long,
)

@Entity(tableName = "search_history", indices = [Index("createdAt")])
data class SearchHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val query: String,
    val placeId: String?,
    val placeTitle: String?,
    val placeLatitude: Double?,
    val placeLongitude: Double?,
    val placeAddress: String?,
    val createdAt: Long,
)

@Entity(tableName = "route_history", indices = [Index("createdAt")])
data class RouteHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val originLabel: String,
    val originLatitude: Double,
    val originLongitude: Double,
    val destinationLabel: String,
    val destinationLatitude: Double,
    val destinationLongitude: Double,
    /** JSON array of intermediate points `[{"label":…,"lat":…,"lon":…}]` (added in schema v2). */
    @ColumnInfo(defaultValue = "[]") val viaJson: String = "[]",
    val mode: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val geometry: String?,
    val createdAt: Long,
)
