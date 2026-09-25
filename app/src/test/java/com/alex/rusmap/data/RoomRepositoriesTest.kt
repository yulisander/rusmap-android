package com.alex.rusmap.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.PlaceSnapshot
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.repository.HistoryRepository
import com.alex.rusmap.core.domain.transfer.ImportMode
import com.alex.rusmap.data.local.RusMapDatabase
import com.alex.rusmap.data.repository.RoomFavoritesRepository
import com.alex.rusmap.data.repository.RoomHistoryRepository
import com.alex.rusmap.data.repository.RoomShortcutsRepository
import com.alex.rusmap.data.repository.RoomUserDataRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class RoomRepositoriesTest {
    private lateinit var db: RusMapDatabase
    private var now = 1_758_790_800_000L
    private val clock = { now++ }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), RusMapDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private fun favorite(title: String, groupId: Long? = null, sourceId: String? = null, lat: Double = 37.5) =
        FavoritePlace(0, groupId, title, "", GeoPoint(lat, 127.0), "Сеул", null, sourceId, 0, 0)

    @Test
    fun favoritesGroupsAndDeletionKeepPlaces() = runTest {
        val repo = RoomFavoritesRepository(db, clock)
        val cafes = repo.createGroup("  Кафе  ", GroupColor.ORANGE, GroupIcon.CAFE)
        val parks = repo.createGroup("Парки", GroupColor.GREEN, GroupIcon.FLAG)
        val id = repo.saveFavorite(favorite("Кофейня", cafes, "osm:N1"))
        repo.saveFavorite(favorite("Сад", parks))
        assertEquals(listOf("Кафе", "Парки"), repo.observeGroups().first().map { it.name })
        assertEquals(listOf(0, 1), repo.observeGroups().first().map { it.sortOrder })
        val found = repo.findBySourceId("osm:N1")!!
        assertEquals(id, found.id)
        repo.saveFavorite(found.copy(note = "латте"))
        assertEquals("латте", repo.findBySourceId("osm:N1")!!.note)

        repo.deleteGroup(cafes)
        val places = repo.observeFavorites().first()
        assertEquals(2, places.size)
        assertNull(places.first { it.title == "Кофейня" }.groupId)
        repo.deleteFavorite(id)
        assertEquals(listOf("Сад"), repo.observeFavorites().first().map { it.title })
    }

    @Test
    fun searchHistoryDeduplicatesAndIsBounded() = runTest {
        val repo = RoomHistoryRepository(db, clock)
        repo.addSearch("кафе", null)
        repo.addSearch("аптека", null)
        repo.addSearch(" кафе ", null)
        assertEquals(listOf("кафе", "аптека"), repo.observeSearchHistory().first().map { it.query })
        repo.addSearch("Сеульский вокзал", PlaceSnapshot("osm:N2", "Сеульский вокзал", GeoPoint(37.55, 126.97), "Чунгу"))
        val withPlace = repo.observeSearchHistory().first().first()
        assertEquals("osm:N2", withPlace.place?.placeId)
        repo.deleteSearch(withPlace.id)
        assertEquals(2, repo.observeSearchHistory().first().size)
        repeat(HistoryRepository.MAX_STORED_ENTRIES + 10) { repo.addSearch("запрос $it", null) }
        assertEquals(HistoryRepository.MAX_STORED_ENTRIES, repo.observeSearchHistory(10_000).first().size)
        repo.clearSearchHistory()
        assertTrue(repo.observeSearchHistory().first().isEmpty())
    }

    @Test
    fun routeHistoryKeepsViaPointsAndGeometry() = runTest {
        val repo = RoomHistoryRepository(db, clock)
        val entry = RouteHistoryEntry(
            0,
            Waypoint(GeoPoint(37.55, 126.97), "Вокзал"),
            Waypoint(GeoPoint(37.57, 126.99), "Мэрия"),
            listOf(Waypoint(GeoPoint(37.56, 126.98), "Через")),
            TravelMode.WALK, 2100.0, 1500.0, "_ibE_seK", 0,
        )
        repo.addRoute(entry)
        val stored = repo.observeRouteHistory().first().single()
        assertEquals(entry.via, stored.via)
        assertEquals(TravelMode.WALK, stored.mode)
        assertEquals("_ibE_seK", stored.geometryPolyline6)
        repo.deleteRoute(stored.id)
        assertTrue(repo.observeRouteHistory().first().isEmpty())
    }

    @Test
    fun shortcutsAreUpserted() = runTest {
        val repo = RoomShortcutsRepository(db)
        repo.setShortcut(Shortcut(ShortcutKind.HOME, "Дом", GeoPoint(37.4, 127.1), null, 1))
        repo.setShortcut(Shortcut(ShortcutKind.HOME, "Новый дом", GeoPoint(37.3, 127.2), "Каннам", 2))
        assertEquals(listOf("Новый дом"), repo.observeShortcuts().first().map { it.title })
        repo.clearShortcut(ShortcutKind.HOME)
        assertTrue(repo.observeShortcuts().first().isEmpty())
    }

    @Test
    fun exportImportMergeSkipsDuplicatesAndReplaceWipes() = runTest {
        val favorites = RoomFavoritesRepository(db, clock)
        val history = RoomHistoryRepository(db, clock)
        val userData = RoomUserDataRepository(db)
        val group = favorites.createGroup("Кафе", GroupColor.ORANGE, GroupIcon.CAFE)
        favorites.saveFavorite(favorite("Кофейня", group, "osm:N1"))
        history.addSearch("кафе", null)
        val exported = userData.exportBundle()
        assertEquals(1, exported.favorites.size)
        assertEquals(1, exported.groups.size)

        val summary = userData.importBundle(exported.copy(favorites = exported.favorites + favorite("Новое место", group, lat = 36.0)), ImportMode.MERGE)
        assertEquals(1, summary.favoritesAdded)
        assertEquals(1, summary.favoritesSkipped)
        assertEquals(0, summary.groupsAdded, "same-named group is reused")
        assertEquals(2, favorites.observeFavorites().first().size)
        assertTrue(favorites.observeFavorites().first().all { it.groupId == group })

        userData.importBundle(exported, ImportMode.REPLACE)
        assertEquals(listOf("Кофейня"), favorites.observeFavorites().first().map { it.title })
        userData.clearAll()
        assertTrue(userData.exportBundle().isEmpty)
    }
}
