package com.alex.rusmap.core.domain.testing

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
import com.alex.rusmap.core.domain.repository.FavoritesRepository
import com.alex.rusmap.core.domain.repository.HistoryRepository
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.repository.ShortcutsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class FakeSettingsRepository(initial: AppSettings = AppSettings(onboardingCompleted = true)) : SettingsRepository {
    val state = MutableStateFlow(initial)
    var camera: CameraPosition? = null
    override val settings: Flow<AppSettings> = state
    override suspend fun update(transform: (AppSettings) -> AppSettings) = state.update(transform)
    override suspend fun lastCamera(): CameraPosition? = camera
    override suspend fun saveCamera(position: CameraPosition) {
        camera = position
    }
}

class FakeHistoryRepository(private val now: () -> Long = { 1_700_000_000_000L }) : HistoryRepository {
    val searches = MutableStateFlow<List<SearchHistoryEntry>>(emptyList())
    val routes = MutableStateFlow<List<RouteHistoryEntry>>(emptyList())
    private var nextId = 1L

    override fun observeSearchHistory(limit: Int): Flow<List<SearchHistoryEntry>> =
        searches.map { list -> list.sortedByDescending { it.createdAt }.take(limit) }

    override fun observeRouteHistory(limit: Int): Flow<List<RouteHistoryEntry>> =
        routes.map { list -> list.sortedByDescending { it.createdAt }.take(limit) }

    override suspend fun addSearch(query: String, place: PlaceSnapshot?) {
        searches.update { it + SearchHistoryEntry(nextId++, query, place, now() + nextId) }
    }

    override suspend fun deleteSearch(id: Long) = searches.update { list -> list.filterNot { it.id == id } }
    override suspend fun clearSearchHistory() = searches.update { emptyList() }
    override suspend fun addRoute(entry: RouteHistoryEntry) {
        routes.update { it + entry.copy(id = nextId++) }
    }

    override suspend fun deleteRoute(id: Long) = routes.update { list -> list.filterNot { it.id == id } }
    override suspend fun clearRouteHistory() = routes.update { emptyList() }
}

class FakeFavoritesRepository(private val now: () -> Long = { 1_700_000_000_000L }) : FavoritesRepository {
    val groups = MutableStateFlow<List<FavoriteGroup>>(emptyList())
    val favorites = MutableStateFlow<List<FavoritePlace>>(emptyList())
    private var nextId = 1L

    override fun observeGroups(): Flow<List<FavoriteGroup>> = groups.map { g -> g.sortedBy { it.sortOrder } }
    override fun observeFavorites(): Flow<List<FavoritePlace>> = favorites

    override suspend fun createGroup(name: String, color: GroupColor, icon: GroupIcon): Long {
        val id = nextId++
        groups.update { it + FavoriteGroup(id, name, color, icon, it.size, now()) }
        return id
    }

    override suspend fun updateGroup(group: FavoriteGroup) =
        groups.update { list -> list.map { if (it.id == group.id) group else it } }

    override suspend fun deleteGroup(groupId: Long, moveFavoritesTo: Long?) {
        groups.update { list -> list.filterNot { it.id == groupId } }
        favorites.update { list -> list.map { if (it.groupId == groupId) it.copy(groupId = moveFavoritesTo) else it } }
    }

    override suspend fun saveFavorite(favorite: FavoritePlace): Long {
        if (favorite.id == 0L) {
            val id = nextId++
            favorites.update { it + favorite.copy(id = id) }
            return id
        }
        favorites.update { list -> list.map { if (it.id == favorite.id) favorite else it } }
        return favorite.id
    }

    override suspend fun deleteFavorite(id: Long) = favorites.update { list -> list.filterNot { it.id == id } }
    override suspend fun findBySourceId(sourceId: String): FavoritePlace? =
        favorites.value.firstOrNull { it.sourceId == sourceId }
}

class FakeShortcutsRepository : ShortcutsRepository {
    val shortcuts = MutableStateFlow<List<Shortcut>>(emptyList())
    override fun observeShortcuts(): Flow<List<Shortcut>> = shortcuts
    override suspend fun setShortcut(shortcut: Shortcut) =
        shortcuts.update { list -> list.filterNot { it.kind == shortcut.kind } + shortcut }

    override suspend fun clearShortcut(kind: ShortcutKind) = shortcuts.update { list -> list.filterNot { it.kind == kind } }
}
