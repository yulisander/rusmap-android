package com.alex.rusmap.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface FavoritesDao {
    @Query("SELECT * FROM favorite_groups ORDER BY sortOrder, id")
    fun observeGroups(): Flow<List<FavoriteGroupEntity>>

    @Query("SELECT * FROM favorite_places ORDER BY updatedAt DESC, id DESC")
    fun observePlaces(): Flow<List<FavoritePlaceEntity>>

    @Query("SELECT * FROM favorite_groups ORDER BY sortOrder, id")
    suspend fun groups(): List<FavoriteGroupEntity>

    @Query("SELECT * FROM favorite_places ORDER BY id")
    suspend fun places(): List<FavoritePlaceEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM favorite_groups")
    suspend fun nextGroupSortOrder(): Int

    @Insert
    suspend fun insertGroup(group: FavoriteGroupEntity): Long

    @Update
    suspend fun updateGroup(group: FavoriteGroupEntity)

    @Query("DELETE FROM favorite_groups WHERE id = :id")
    suspend fun deleteGroup(id: Long)

    @Query("UPDATE favorite_places SET groupId = :toGroup WHERE groupId = :fromGroup")
    suspend fun movePlaces(fromGroup: Long, toGroup: Long?)

    @Insert
    suspend fun insertPlace(place: FavoritePlaceEntity): Long

    @Update
    suspend fun updatePlace(place: FavoritePlaceEntity)

    @Query("DELETE FROM favorite_places WHERE id = :id")
    suspend fun deletePlace(id: Long)

    @Query("SELECT * FROM favorite_places WHERE sourceId = :sourceId ORDER BY id LIMIT 1")
    suspend fun findBySourceId(sourceId: String): FavoritePlaceEntity?

    @Query("DELETE FROM favorite_places")
    suspend fun deleteAllPlaces()

    @Query("DELETE FROM favorite_groups")
    suspend fun deleteAllGroups()
}

@Dao
interface ShortcutsDao {
    @Query("SELECT * FROM shortcuts ORDER BY kind")
    fun observeAll(): Flow<List<ShortcutEntity>>

    @Query("SELECT * FROM shortcuts ORDER BY kind")
    suspend fun all(): List<ShortcutEntity>

    @Upsert
    suspend fun upsert(shortcut: ShortcutEntity)

    @Query("DELETE FROM shortcuts WHERE kind = :kind")
    suspend fun delete(kind: String)

    @Query("DELETE FROM shortcuts")
    suspend fun deleteAll()
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM search_history ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeSearches(limit: Int): Flow<List<SearchHistoryEntity>>

    @Query("SELECT * FROM search_history ORDER BY createdAt, id")
    suspend fun searches(): List<SearchHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSearch(entry: SearchHistoryEntity): Long

    /** Removes older duplicates so re-running a search moves it to the top instead of repeating it. */
    @Query(
        "DELETE FROM search_history WHERE query = :query AND " +
            "((:placeId IS NULL AND placeId IS NULL) OR placeId = :placeId)",
    )
    suspend fun deleteSearchDuplicates(query: String, placeId: String?)

    @Query("DELETE FROM search_history WHERE id = :id")
    suspend fun deleteSearch(id: Long)

    @Query("DELETE FROM search_history")
    suspend fun clearSearches()

    @Query("DELETE FROM search_history WHERE id NOT IN (SELECT id FROM search_history ORDER BY createdAt DESC, id DESC LIMIT :keep)")
    suspend fun trimSearches(keep: Int)

    @Query("SELECT * FROM route_history ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeRoutes(limit: Int): Flow<List<RouteHistoryEntity>>

    @Query("SELECT * FROM route_history ORDER BY createdAt, id")
    suspend fun routes(): List<RouteHistoryEntity>

    @Insert
    suspend fun insertRoute(entry: RouteHistoryEntity): Long

    @Query("DELETE FROM route_history WHERE id = :id")
    suspend fun deleteRoute(id: Long)

    @Query("DELETE FROM route_history")
    suspend fun clearRoutes()

    @Query("DELETE FROM route_history WHERE id NOT IN (SELECT id FROM route_history ORDER BY createdAt DESC, id DESC LIMIT :keep)")
    suspend fun trimRoutes(keep: Int)
}
