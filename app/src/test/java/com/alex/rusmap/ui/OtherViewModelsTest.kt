package com.alex.rusmap.ui

import com.alex.rusmap.core.data.gpx.GpxImportPreview
import com.alex.rusmap.core.data.transfer.UserDataJson
import com.alex.rusmap.core.domain.geo.PolylineCodec
import com.alex.rusmap.core.domain.link.DeepLink
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.ProviderEndpoints
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.ThemeMode
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.testing.FakeFavoritesRepository
import com.alex.rusmap.core.domain.testing.FakeHistoryRepository
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.core.domain.testing.FakeShortcutsRepository
import com.alex.rusmap.core.domain.transfer.ImportMode
import com.alex.rusmap.core.domain.transfer.UserDataBundle
import com.alex.rusmap.testing.FakeCacheControl
import com.alex.rusmap.testing.FakeDocumentStore
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.FakeUserDataRepository
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.testing.testProviders
import com.alex.rusmap.ui.favorites.FavoritesViewModel
import com.alex.rusmap.ui.favorites.GroupFilter
import com.alex.rusmap.ui.settings.DataTransferViewModel
import com.alex.rusmap.ui.settings.EndpointField
import com.alex.rusmap.ui.settings.GpxLabels
import com.alex.rusmap.ui.settings.SettingsMessage
import com.alex.rusmap.ui.settings.SettingsViewModel
import com.alex.rusmap.ui.settings.TransferState
import com.alex.rusmap.ui.transit.TransitViewModel
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class FavoritesViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `groups filter places and deletion can be undone`() = runTest(main.dispatcher) {
        val repo = FakeFavoritesRepository()
        val shortcuts = FakeShortcutsRepository()
        val vm = FavoritesViewModel(repo, shortcuts)
        backgroundScope.launch { vm.state.collect {} }
        vm.createGroup("Кафе", GroupColor.ORANGE, GroupIcon.CAFE)
        advanceUntilIdle()
        val group = repo.groups.value.single()
        assertEquals(GroupFilter.Group(group.id), vm.state.value.filter)
        repo.saveFavorite(FavoritePlace(0, group.id, "Кофейня", "", GeoPoint(37.5, 127.0), null, null, null, 0, 0))
        repo.saveFavorite(FavoritePlace(0, null, "Парк", "", GeoPoint(37.6, 127.0), null, null, null, 0, 0))
        advanceUntilIdle()
        assertEquals(listOf("Кофейня"), vm.state.value.favorites.map { it.title })
        vm.selectFilter(GroupFilter.Ungrouped)
        advanceUntilIdle()
        assertEquals(listOf("Парк"), vm.state.value.favorites.map { it.title })
        vm.selectFilter(GroupFilter.All)
        advanceUntilIdle()
        assertEquals(2, vm.state.value.totalCount)

        val park = vm.state.value.favorites.first { it.title == "Парк" }
        vm.deleteFavorite(park)
        advanceUntilIdle()
        assertEquals(park, vm.state.value.lastDeleted)
        assertEquals(1, vm.state.value.totalCount)
        vm.undoDelete()
        advanceUntilIdle()
        assertEquals(2, vm.state.value.totalCount)
        assertNull(vm.state.value.lastDeleted)

        vm.deleteGroup(group)
        advanceUntilIdle()
        assertTrue(repo.favorites.value.all { it.groupId == null }, "places survive group deletion")
        shortcuts.setShortcut(Shortcut(ShortcutKind.WORK, "Работа", GeoPoint(37.4, 127.1), null, 0))
        advanceUntilIdle()
        assertEquals(setOf(ShortcutKind.WORK), vm.state.value.shortcuts.keys)
        vm.clearShortcut(ShortcutKind.WORK)
        advanceUntilIdle()
        assertTrue(vm.state.value.shortcuts.isEmpty())
    }

    @Test
    fun `blank names are rejected`() = runTest(main.dispatcher) {
        val repo = FakeFavoritesRepository()
        val vm = FavoritesViewModel(repo, FakeShortcutsRepository())
        vm.createGroup("   ", GroupColor.RED, GroupIcon.STAR)
        vm.updateGroup(FavoriteGroup(1, "", GroupColor.RED, GroupIcon.STAR, 0, 0))
        vm.updateFavorite(FavoritePlace(1, null, " ", "", GeoPoint(0.0, 0.0), null, null, null, 0, 0))
        advanceUntilIdle()
        assertTrue(repo.groups.value.isEmpty() && repo.favorites.value.isEmpty())
    }
}

class SettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `endpoints are validated before saving and can be reset`() = runTest(main.dispatcher) {
        val settings = FakeSettingsRepository()
        val vm = SettingsViewModel(settings, FakeHistoryRepository(), FakeUserDataRepository(), FakeCacheControl())
        advanceUntilIdle()
        vm.editEndpoint(EndpointField.NOMINATIM, "http://insecure.example.org")
        vm.saveEndpoints()
        assertEquals(SettingsMessage.EndpointsInvalid, vm.state.value.message)
        assertTrue(EndpointField.NOMINATIM in vm.state.value.endpointErrors)
        assertEquals(ProviderEndpoints.DEFAULT, settings.state.value.endpoints)

        vm.editEndpoint(EndpointField.NOMINATIM, " https://geo.example.org/nominatim ")
        vm.saveEndpoints()
        advanceUntilIdle()
        assertEquals("https://geo.example.org/nominatim/", settings.state.value.endpoints.nominatimUrl)
        assertEquals(SettingsMessage.EndpointsSaved, vm.state.value.message)
        vm.resetEndpoints()
        advanceUntilIdle()
        assertEquals(ProviderEndpoints.DEFAULT, settings.state.value.endpoints)
    }

    @Test
    fun `privacy controls clear history, data and caches`() = runTest(main.dispatcher) {
        val history = FakeHistoryRepository()
        history.addSearch("кафе", null)
        val userData = FakeUserDataRepository()
        val cache = FakeCacheControl()
        val settings = FakeSettingsRepository()
        val vm = SettingsViewModel(settings, history, userData, cache)
        vm.clearSearchHistory()
        vm.clearAllUserData()
        vm.clearApiCache()
        vm.clearMapCache()
        vm.setMapCacheLimit(250)
        vm.setMapCacheLimit(7)
        vm.setTheme(ThemeMode.DARK)
        vm.setDemoMode(true)
        advanceUntilIdle()
        assertTrue(history.searches.value.isEmpty())
        assertEquals(1, userData.cleared)
        assertEquals(0L, cache.apiBytes)
        assertEquals(1, cache.mapCleared)
        assertEquals(250, cache.limit)
        val s = settings.settings.first()
        assertEquals(250, s.mapCacheSizeMb)
        assertEquals(ThemeMode.DARK, s.themeMode)
        assertTrue(s.demoMode)
    }
}

class DataTransferViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val now = 1_758_790_800_000L
    private val bundle = UserDataBundle(
        groups = listOf(FavoriteGroup(1, "Кафе", GroupColor.ORANGE, GroupIcon.CAFE, 0, now)),
        favorites = listOf(FavoritePlace(2, 1, "Кофейня", "", GeoPoint(37.5, 127.0), null, null, null, now, now)),
        shortcuts = emptyList(),
        searchHistory = emptyList(),
        routeHistory = emptyList(),
    )

    private val gpxLabels = GpxLabels("Импорт GPX", "Точка GPX", "Начало трека", "Конец трека") { it.name }

    @Test
    fun `gpx export writes favourites and saved routes, import previews and only merges`() = runTest(main.dispatcher) {
        val station = GeoPoint(37.5547, 126.9707)
        val hall = GeoPoint(37.5663, 126.9779)
        val route = RouteHistoryEntry(
            7, Waypoint(station, "Вокзал"), Waypoint(hall, "Мэрия"), emptyList(), TravelMode.WALK, 1_300.0, 960.0,
            PolylineCodec.encode(listOf(station, hall)), now,
        )
        val repo = FakeUserDataRepository(bundle.copy(routeHistory = listOf(route)))
        val docs = FakeDocumentStore()
        val vm = DataTransferViewModel(repo, docs, { now }, "0.2.0", gpxLabels)
        vm.exportGpx("content://gpx")
        advanceUntilIdle()
        assertEquals(TransferState.GpxExported(waypoints = 1, tracks = 1), vm.state.value)
        assertTrue(docs.files.getValue("content://gpx").contains("""<gpx version="1.1" creator="RusMap 0.2.0""""))

        vm.readGpxForImport("content://gpx")
        advanceUntilIdle()
        val preview = assertIs<TransferState.GpxPreview>(vm.state.value)
        assertEquals(GpxImportPreview(waypoints = 1, tracks = 1, trackPoints = 2, skippedTracks = 0), preview.preview)
        assertTrue(repo.imports.isEmpty(), "nothing is imported before confirmation")
        vm.confirmGpxImport()
        advanceUntilIdle()
        assertIs<TransferState.Imported>(vm.state.value)
        val (imported, mode) = repo.imports.single()
        assertEquals(ImportMode.MERGE, mode, "GPX never replaces existing data")
        assertEquals("Импорт GPX", imported.groups.single().name)
        assertEquals("Кофейня", imported.favorites.single().title)
        assertEquals("Вокзал", imported.routeHistory.single().origin.label)
    }

    @Test
    fun `unsafe or empty gpx files are rejected before anything is imported`() = runTest(main.dispatcher) {
        val repo = FakeUserDataRepository(bundle)
        val docs = FakeDocumentStore()
        docs.files["content://xxe"] = """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]>""" +
            """<gpx xmlns="http://www.topografix.com/GPX/1/1"><wpt lat="1" lon="1"><name>&x;</name></wpt></gpx>"""
        docs.files["content://empty"] = """<gpx xmlns="http://www.topografix.com/GPX/1/1"/>"""
        val vm = DataTransferViewModel(repo, docs, { now }, "0.2.0", gpxLabels)
        vm.readGpxForImport("content://xxe")
        advanceUntilIdle()
        assertEquals(
            TransferState.Invalid(listOf("Файл содержит DOCTYPE или объявления сущностей — такие файлы не принимаются.")),
            vm.state.value,
        )
        vm.readGpxForImport("content://empty")
        advanceUntilIdle()
        assertEquals(TransferState.Invalid(listOf("В файле нет ни точек, ни треков.")), vm.state.value)
        vm.confirmGpxImport()
        advanceUntilIdle()
        assertTrue(repo.imports.isEmpty())
    }

    @Test
    fun `export writes versioned json and import previews before applying`() = runTest(main.dispatcher) {
        val repo = FakeUserDataRepository(bundle)
        val docs = FakeDocumentStore()
        val vm = DataTransferViewModel(repo, docs, { now }, "0.1.0", gpxLabels)
        vm.export("content://export")
        advanceUntilIdle()
        assertEquals(TransferState.Exported(favorites = 1, groups = 1, historyEntries = 0), vm.state.value)
        val json = docs.files.getValue("content://export")
        assertTrue(json.contains("\"format\": \"${UserDataJson.FORMAT}\""))

        vm.readForImport("content://export")
        advanceUntilIdle()
        val preview = assertIs<TransferState.Preview>(vm.state.value)
        assertEquals(bundle, preview.bundle)
        assertTrue(repo.imports.isEmpty(), "nothing is imported before confirmation")
        vm.confirmImport(ImportMode.MERGE)
        advanceUntilIdle()
        assertIs<TransferState.Imported>(vm.state.value)
        assertEquals(ImportMode.MERGE, repo.imports.single().second)
    }

    @Test
    fun `invalid files and io failures are reported`() = runTest(main.dispatcher) {
        val docs = FakeDocumentStore()
        docs.files["content://bad"] = """{"format":"other","version":1}"""
        val vm = DataTransferViewModel(FakeUserDataRepository(bundle), docs, { now }, "0.1.0", gpxLabels)
        vm.readForImport("content://bad")
        advanceUntilIdle()
        assertEquals(TransferState.Invalid(listOf("Это не файл экспорта RusMap.")), vm.state.value)
        vm.readForImport("content://missing")
        advanceUntilIdle()
        assertEquals(TransferState.ReadFailed, vm.state.value)
        docs.failWrites = true
        vm.export("content://x")
        advanceUntilIdle()
        assertEquals(TransferState.ExportFailed, vm.state.value)
        vm.dismiss()
        assertEquals(TransferState.Idle, vm.state.value)
        UserDataJson.encode(bundle, Instant.ofEpochMilli(now), "0.1.0")
    }
}

class TransitViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `transit shows nothing without a provider and demo data in demo mode`() = runTest(main.dispatcher) {
        val providers = FakeProviderSource(testProviders(demo = false))
        val settings = FakeSettingsRepository()
        val vm = TransitViewModel(providers, settings)
        advanceUntilIdle()
        vm.refresh(GeoPoint(37.5663, 126.9779))
        advanceUntilIdle()
        assertEquals(FeatureAvailability.ProviderRequired, vm.state.value.availability)
        assertTrue(vm.state.value.stops.isEmpty() && vm.state.value.alerts.isEmpty())

        providers.providers.value = testProviders(demo = true)
        advanceUntilIdle()
        assertEquals(FeatureAvailability.DemoOnly, vm.state.value.availability)
        assertTrue(vm.state.value.stops.isNotEmpty())
        assertTrue(vm.state.value.stops.all { it.stop.name.startsWith("Демо") && it.arrivals.isNotEmpty() })
        assertTrue(vm.state.value.alerts.isNotEmpty())

        vm.enableDemoMode()
        advanceUntilIdle()
        assertTrue(settings.state.value.demoMode)
    }
}

class AppViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `deep links are parsed and consumed once`() = runTest(main.dispatcher) {
        val settings = FakeSettingsRepository(com.alex.rusmap.core.domain.model.AppSettings(onboardingCompleted = false))
        val vm = AppViewModel(settings)
        advanceUntilIdle()
        assertEquals(false, vm.settings.value?.onboardingCompleted)
        vm.completeOnboarding()
        advanceUntilIdle()
        assertEquals(true, vm.settings.value?.onboardingCompleted)
        vm.onDeepLink("geo:37.5,127.0?z=14")
        assertEquals(DeepLink.ShowPlace(GeoPoint(37.5, 127.0), null, 14.0), vm.pendingLink.value)
        vm.onDeepLinkHandled()
        assertNull(vm.pendingLink.value)
        vm.onDeepLink("javascript:alert(1)")
        assertIs<DeepLink.Invalid>(vm.pendingLink.value)
    }

    @Test
    fun `a link opened during guidance waits for it to end`() = runTest(main.dispatcher) {
        // Emulator QA: a place link during live guidance moved the map 2.8 km away from the route and opened a card the
        // guidance screen hid; after «Завершить» the card showed a place off the screen. A route link replaced the plan.
        val vm = AppViewModel(FakeSettingsRepository())
        vm.setNavigating(true)
        vm.onDeepLink("rusmap://place?lat=37.5796&lon=126.977&name=Gyeongbokgung")
        assertNull(vm.pendingLink.value, "nothing opens during guidance")
        assertEquals(true, vm.linkWaits.value, "the user is told the link waits")
        vm.onLinkWaitsShown()
        assertEquals(false, vm.linkWaits.value)

        vm.onDeepLink("rusmap://route?to=37.5663,126.9779&toName=CityHall")
        vm.onDeepLink("rusmap://place?lat=999&lon=0")
        assertIs<DeepLink.Invalid>(vm.pendingLink.value, "an unrecognised link is reported at once")
        vm.onDeepLinkHandled()

        vm.setNavigating(false)
        assertIs<DeepLink.Route>(vm.pendingLink.value, "the last link opens when guidance ends")
        vm.onDeepLinkHandled()
        vm.setNavigating(true)
        vm.setNavigating(false)
        assertNull(vm.pendingLink.value, "and only once")
    }
}
