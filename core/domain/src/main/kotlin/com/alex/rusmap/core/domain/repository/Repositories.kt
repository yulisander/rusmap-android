package com.alex.rusmap.core.domain.repository

import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.PlaceSnapshot
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.transfer.ImportMode
import com.alex.rusmap.core.domain.transfer.ImportSummary
import com.alex.rusmap.core.domain.transfer.UserDataBundle
import kotlinx.coroutines.flow.Flow

/** Favourites organised in named groups (stored locally, offline-first). */
interface FavoritesRepository {
    fun observeGroups(): Flow<List<FavoriteGroup>>
    fun observeFavorites(): Flow<List<FavoritePlace>>
    suspend fun createGroup(name: String, color: GroupColor, icon: GroupIcon): Long
    suspend fun updateGroup(group: FavoriteGroup)

    /** Deletes a group; its places are moved to [moveFavoritesTo] or become ungrouped when null. */
    suspend fun deleteGroup(groupId: Long, moveFavoritesTo: Long? = null)

    /** Inserts when [FavoritePlace.id] is 0, otherwise updates. Returns the id. */
    suspend fun saveFavorite(favorite: FavoritePlace): Long
    suspend fun deleteFavorite(id: Long)
    suspend fun findBySourceId(sourceId: String): FavoritePlace?
}

interface ShortcutsRepository {
    fun observeShortcuts(): Flow<List<Shortcut>>
    suspend fun setShortcut(shortcut: Shortcut)
    suspend fun clearShortcut(kind: ShortcutKind)
}

/** Search and route history; every entry is individually removable and all history is clearable. */
interface HistoryRepository {
    fun observeSearchHistory(limit: Int = DEFAULT_LIMIT): Flow<List<SearchHistoryEntry>>
    fun observeRouteHistory(limit: Int = DEFAULT_LIMIT): Flow<List<RouteHistoryEntry>>
    suspend fun addSearch(query: String, place: PlaceSnapshot?)
    suspend fun deleteSearch(id: Long)
    suspend fun clearSearchHistory()
    suspend fun addRoute(entry: RouteHistoryEntry)
    suspend fun deleteRoute(id: Long)
    suspend fun clearRouteHistory()

    companion object {
        const val DEFAULT_LIMIT = 100

        /** Retention cap so history cannot grow without bound. */
        const val MAX_STORED_ENTRIES = 500
    }
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun update(transform: (AppSettings) -> AppSettings)
    suspend fun lastCamera(): CameraPosition?
    suspend fun saveCamera(position: CameraPosition)
}

/** Whole-dataset access for versioned JSON export/import. */
interface UserDataRepository {
    suspend fun exportBundle(): UserDataBundle
    suspend fun importBundle(bundle: UserDataBundle, mode: ImportMode): ImportSummary
    suspend fun clearAll()
}
