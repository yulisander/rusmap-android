package com.alex.rusmap.data.repository

import androidx.room.withTransaction
import com.alex.rusmap.core.domain.geo.GeoMath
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
import com.alex.rusmap.core.domain.repository.ShortcutsRepository
import com.alex.rusmap.core.domain.repository.UserDataRepository
import com.alex.rusmap.core.domain.search.TextNormalizer
import com.alex.rusmap.core.domain.transfer.ImportMode
import com.alex.rusmap.core.domain.transfer.ImportSummary
import com.alex.rusmap.core.domain.transfer.UserDataBundle
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.data.local.FavoriteGroupEntity
import com.alex.rusmap.data.local.Mappers.toDomain
import com.alex.rusmap.data.local.Mappers.toEntity
import com.alex.rusmap.data.local.RusMapDatabase
import com.alex.rusmap.data.local.SearchHistoryEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomFavoritesRepository(private val db: RusMapDatabase, private val clock: WallClock) : FavoritesRepository {
    private val dao = db.favoritesDao()

    override fun observeGroups(): Flow<List<FavoriteGroup>> = dao.observeGroups().map { list -> list.map { it.toDomain() } }

    override fun observeFavorites(): Flow<List<FavoritePlace>> = dao.observePlaces().map { list -> list.mapNotNull { it.toDomain() } }

    override suspend fun createGroup(name: String, color: GroupColor, icon: GroupIcon): Long = db.withTransaction {
        dao.insertGroup(
            FavoriteGroupEntity(
                name = name.trim().take(MAX_GROUP_NAME),
                colorKey = color.key,
                iconKey = icon.key,
                sortOrder = dao.nextGroupSortOrder(),
                createdAt = clock.nowMillis(),
            ),
        )
    }

    override suspend fun updateGroup(group: FavoriteGroup) = dao.updateGroup(
        FavoriteGroupEntity(group.id, group.name.trim().take(MAX_GROUP_NAME), group.color.key, group.icon.key, group.sortOrder, group.createdAt),
    )

    override suspend fun deleteGroup(groupId: Long, moveFavoritesTo: Long?) = db.withTransaction {
        dao.movePlaces(groupId, moveFavoritesTo)
        dao.deleteGroup(groupId)
    }

    override suspend fun saveFavorite(favorite: FavoritePlace): Long {
        val now = clock.nowMillis()
        val cleaned = favorite.copy(
            title = favorite.title.trim().take(MAX_TITLE).ifEmpty { "Без названия" },
            note = favorite.note.take(MAX_NOTE),
            updatedAt = now,
            createdAt = if (favorite.id == 0L) now else favorite.createdAt,
        )
        return if (cleaned.id == 0L) {
            dao.insertPlace(cleaned.toEntity())
        } else {
            dao.updatePlace(cleaned.toEntity())
            cleaned.id
        }
    }

    override suspend fun deleteFavorite(id: Long) = dao.deletePlace(id)

    override suspend fun findBySourceId(sourceId: String): FavoritePlace? = dao.findBySourceId(sourceId)?.toDomain()

    companion object {
        const val MAX_GROUP_NAME = 60
        const val MAX_TITLE = 200
        const val MAX_NOTE = 2000
    }
}

class RoomShortcutsRepository(db: RusMapDatabase) : ShortcutsRepository {
    private val dao = db.shortcutsDao()
    override fun observeShortcuts(): Flow<List<Shortcut>> = dao.observeAll().map { list -> list.mapNotNull { it.toDomain() } }
    override suspend fun setShortcut(shortcut: Shortcut) = dao.upsert(shortcut.toEntity())
    override suspend fun clearShortcut(kind: ShortcutKind) = dao.delete(kind.key)
}

class RoomHistoryRepository(private val db: RusMapDatabase, private val clock: WallClock) : HistoryRepository {
    private val dao = db.historyDao()

    override fun observeSearchHistory(limit: Int): Flow<List<SearchHistoryEntry>> =
        dao.observeSearches(limit).map { list -> list.map { it.toDomain() } }

    override fun observeRouteHistory(limit: Int): Flow<List<RouteHistoryEntry>> =
        dao.observeRoutes(limit).map { list -> list.mapNotNull { it.toDomain() } }

    override suspend fun addSearch(query: String, place: PlaceSnapshot?) {
        val clean = TextNormalizer.sanitizeQuery(query)
        if (clean.isEmpty()) return
        db.withTransaction {
            dao.deleteSearchDuplicates(clean, place?.placeId)
            dao.insertSearch(
                SearchHistoryEntity(
                    query = clean,
                    placeId = place?.placeId,
                    placeTitle = place?.title?.take(200),
                    placeLatitude = place?.location?.latitude,
                    placeLongitude = place?.location?.longitude,
                    placeAddress = place?.address?.take(500),
                    createdAt = clock.nowMillis(),
                ),
            )
            dao.trimSearches(HistoryRepository.MAX_STORED_ENTRIES)
        }
    }

    override suspend fun deleteSearch(id: Long) = dao.deleteSearch(id)
    override suspend fun clearSearchHistory() = dao.clearSearches()

    override suspend fun addRoute(entry: RouteHistoryEntry) {
        db.withTransaction {
            dao.insertRoute(entry.copy(createdAt = clock.nowMillis()).toEntity())
            dao.trimRoutes(HistoryRepository.MAX_STORED_ENTRIES)
        }
    }

    override suspend fun deleteRoute(id: Long) = dao.deleteRoute(id)
    override suspend fun clearRouteHistory() = dao.clearRoutes()
}

/** Export/import of all local user data in one transaction. */
class RoomUserDataRepository(private val db: RusMapDatabase) : UserDataRepository {
    private val favorites = db.favoritesDao()
    private val shortcuts = db.shortcutsDao()
    private val history = db.historyDao()

    override suspend fun exportBundle(): UserDataBundle = db.withTransaction {
        UserDataBundle(
            groups = favorites.groups().map { it.toDomain() },
            favorites = favorites.places().mapNotNull { it.toDomain() },
            shortcuts = shortcuts.all().mapNotNull { it.toDomain() },
            searchHistory = history.searches().map { it.toDomain() },
            routeHistory = history.routes().mapNotNull { it.toDomain() },
        )
    }

    override suspend fun importBundle(bundle: UserDataBundle, mode: ImportMode): ImportSummary = db.withTransaction {
        if (mode == ImportMode.REPLACE) clearAllInTransaction()
        val existingGroups = favorites.groups()
        val groupIdMap = mutableMapOf<Long, Long>()
        var groupsAdded = 0
        for (group in bundle.groups.sortedBy { it.sortOrder }) {
            val same = existingGroups.firstOrNull { it.name.equals(group.name, ignoreCase = true) }
            groupIdMap[group.id] = if (same != null) {
                same.id
            } else {
                groupsAdded++
                favorites.insertGroup(
                    FavoriteGroupEntity(0, group.name, group.color.key, group.icon.key, favorites.nextGroupSortOrder(), group.createdAt),
                )
            }
        }
        val existingPlaces = favorites.places().mapNotNull { it.toDomain() }
        var added = 0
        var skipped = 0
        for (place in bundle.favorites) {
            val duplicate = existingPlaces.any { old ->
                (place.sourceId != null && old.sourceId == place.sourceId) ||
                    (old.title == place.title && GeoMath.distanceMeters(old.location, place.location) < DUPLICATE_METERS)
            }
            if (duplicate) {
                skipped++
                continue
            }
            favorites.insertPlace(place.copy(id = 0, groupId = place.groupId?.let { groupIdMap[it] }).toEntity())
            added++
        }
        bundle.shortcuts.forEach { shortcuts.upsert(it.toEntity()) }
        var searchesAdded = 0
        val knownSearches = history.searches().map { it.query to it.createdAt }.toSet()
        for (entry in bundle.searchHistory) {
            if ((entry.query to entry.createdAt) in knownSearches) continue
            history.insertSearch(
                SearchHistoryEntity(
                    query = entry.query,
                    placeId = entry.place?.placeId,
                    placeTitle = entry.place?.title,
                    placeLatitude = entry.place?.location?.latitude,
                    placeLongitude = entry.place?.location?.longitude,
                    placeAddress = entry.place?.address,
                    createdAt = entry.createdAt,
                ),
            )
            searchesAdded++
        }
        var routesAdded = 0
        val knownRoutes = history.routes().map { it.createdAt to it.destinationLabel }.toSet()
        for (entry in bundle.routeHistory) {
            if ((entry.createdAt to entry.destination.label) in knownRoutes) continue
            history.insertRoute(entry.toEntity())
            routesAdded++
        }
        history.trimSearches(HistoryRepository.MAX_STORED_ENTRIES)
        history.trimRoutes(HistoryRepository.MAX_STORED_ENTRIES)
        ImportSummary(groupsAdded, added, skipped, bundle.shortcuts.size, searchesAdded, routesAdded)
    }

    override suspend fun clearAll() = db.withTransaction { clearAllInTransaction() }

    private suspend fun clearAllInTransaction() {
        favorites.deleteAllPlaces()
        favorites.deleteAllGroups()
        shortcuts.deleteAll()
        history.clearSearches()
        history.clearRoutes()
    }

    private companion object {
        const val DUPLICATE_METERS = 15.0
    }
}
