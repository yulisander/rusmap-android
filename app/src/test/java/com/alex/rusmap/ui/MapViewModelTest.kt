package com.alex.rusmap.ui

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.alex.rusmap.core.data.style.MapPalette
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.Address
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.MapStyleChoice
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.core.domain.offline.OfflineMapUse
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.offline.TileFormat
import com.alex.rusmap.core.domain.signal.StaticSignalPolicy
import com.alex.rusmap.core.domain.testing.FakeFavoritesRepository
import com.alex.rusmap.core.domain.testing.FakeGeocoder
import com.alex.rusmap.core.domain.testing.FakePoiProvider
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.core.domain.testing.FakeShortcutsRepository
import com.alex.rusmap.core.domain.testing.PoiCall
import com.alex.rusmap.core.domain.testing.testPlace
import com.alex.rusmap.core.domain.usecase.PlaceSearchUseCase
import com.alex.rusmap.data.offline.OfflineMapsState
import com.alex.rusmap.testing.FakeLocationSource
import com.alex.rusmap.testing.FakeOfflineMaps
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.FakeStyleSource
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.testing.testProviders
import com.alex.rusmap.ui.map.CameraAction
import com.alex.rusmap.ui.map.FollowMode
import com.alex.rusmap.ui.map.MapEvent
import com.alex.rusmap.ui.map.MapMessage
import com.alex.rusmap.ui.map.MapUiState
import com.alex.rusmap.ui.map.MapViewModel
import com.alex.rusmap.ui.map.NearbyAnchor
import com.alex.rusmap.ui.map.NearbyAnchorKind
import com.alex.rusmap.ui.map.ReverseState
import com.alex.rusmap.ui.map.StaticSignalFeature
import com.alex.rusmap.ui.map.StaticSignalTap
import com.alex.rusmap.ui.map.StyleState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class MapViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val settings = FakeSettingsRepository()
    private val favorites = FakeFavoritesRepository()
    private val shortcuts = FakeShortcutsRepository()
    private val geocoder = FakeGeocoder()
    private val poi = FakePoiProvider()
    private val providers = FakeProviderSource(testProviders(geocoder = geocoder, poi = poi))
    private val style = FakeStyleSource()
    private val location = FakeLocationSource()
    private val online = MutableStateFlow(true)
    private val offlineMaps = FakeOfflineMaps()

    private fun offlinePackage(format: TileFormat) = OfflinePackage("p1", "Сеул офлайн", null, "© Тестовые данные", format, 5, 14, null, 1_000, 0)

    private fun TestScope.createVm(clocksFollowTestTime: Boolean = false, savedState: SavedStateHandle = SavedStateHandle()): MapViewModel {
        val vm = if (clocksFollowTestTime) {
            MapViewModel(
                settings, favorites, shortcuts, providers, style, location, online, offlineMaps, savedState,
                elapsedRealtimeClock = { testScheduler.currentTime },
            ) { 1_700_000_000_000L + testScheduler.currentTime }
        } else {
            MapViewModel(
                settings, favorites, shortcuts, providers, style, location, online, offlineMaps, savedState, elapsedRealtimeClock = { 0L },
            ) { 1_700_000_000_000L }
        }
        vm.setDarkTheme(false)
        advanceUntilIdle()
        return vm
    }

    private val seoulArea = BoundingBox(37.55, 126.96, 37.58, 127.00)

    @Test
    fun `restores last camera and loads the localised style`() = runTest(main.dispatcher) {
        settings.camera = CameraPosition(GeoPoint(35.18, 129.07), 13.0)
        val vm = createVm()
        assertEquals(GeoPoint(35.18, 129.07), vm.state.value.initialCamera?.target)
        assertIs<StyleState.Ready>(vm.state.value.style)
        assertEquals("https://tiles.openfreemap.org/styles/liberty", style.requests.last().first)

        vm.setDarkTheme(true)
        advanceUntilIdle()
        assertEquals("https://tiles.openfreemap.org/styles/dark", style.requests.last().first)
        vm.setMapStyle(MapStyleChoice.POSITRON)
        advanceUntilIdle()
        assertEquals("https://tiles.openfreemap.org/styles/positron", style.requests.last().first)
    }

    @Test
    fun `every style gets distinct country borders, only the default look is recoloured`() = runTest(main.dispatcher) {
        val vm = createVm()
        assertEquals(MapPalette.DAY, style.palettes.last())
        assertEquals(MapPalette.DAY.boundaries, style.borders.last())
        vm.setMapStyle(MapStyleChoice.FIORD)
        advanceUntilIdle()
        assertNull(style.palettes.last(), "a style chosen by name keeps its colours")
        assertEquals(MapPalette.NIGHT.boundaries, style.borders.last(), "a dark style gets the night borders in the light theme too")
        vm.setMapStyle(MapStyleChoice.POSITRON)
        vm.setDarkTheme(true)
        advanceUntilIdle()
        assertEquals(MapPalette.DAY.boundaries, style.borders.last(), "a light style gets the day borders in the dark theme too")
    }

    @Test
    fun `a tapped OpenStreetMap light opens its card, a tap elsewhere closes it`() = runTest(main.dispatcher) {
        val vm = createVm()
        val at = GeoPoint(37.5638, 126.9767)
        vm.onMapClick(at, StaticSignalFeature.idOf(StaticSignal("osm:N11277565408", at)))
        assertEquals(StaticSignalTap(StaticSignalKind.VEHICLE, 11277565408, 1, at), vm.state.value.signalInfo)
        assertNull(vm.state.value.sheet)
        vm.onMapClick(GeoPoint(37.57, 126.98), null)
        assertNull(vm.state.value.signalInfo, "a tap elsewhere closes it")
        assertNull(vm.state.value.sheet, "and opens nothing else")
        // Another light tapped while a card is open: its card at once.
        vm.onMapClick(at, StaticSignalFeature.idOf(StaticSignal("osm:N1", at)))
        vm.onMapClick(at, StaticSignalFeature.idOf(StaticSignal("osm:N2", at, StaticSignalKind.CROSSING)))
        assertEquals(StaticSignalTap(StaticSignalKind.CROSSING, 2, 1, at), vm.state.value.signalInfo)
        vm.closeSignalInfo()

        // A symbol for several lights: «Показать все» brings the map close enough to tell them apart.
        vm.onMapClick(at, StaticSignalFeature.clusterIdOf(StaticSignalKind.VEHICLE, 3))
        vm.zoomToSignals(assertNotNull(vm.state.value.signalInfo))
        assertNull(vm.state.value.signalInfo)
        val move = assertIs<CameraAction.MoveTo>(vm.state.value.cameraCommand?.action)
        assertEquals(at, move.target)
        assertTrue((move.zoom ?: 0.0) >= StaticSignalPolicy.CROSSING_MIN_ZOOM)

        // The chip's «Показать» at a city scale: just past the zoom where lights begin.
        vm.onCameraMoved(CameraPosition(GeoPoint(37.55, 126.97), 12.3), 10.0)
        vm.zoomInForSignals()
        assertEquals(CameraAction.MoveTo(GeoPoint(37.55, 126.97), StaticSignalPolicy.MIN_ZOOM + 0.5), vm.state.value.cameraCommand?.action)
    }

    @Test
    fun `falls back to the offline grid and retries when back online`() = runTest(main.dispatcher) {
        style.fail = AppError.Network
        online.value = false
        val vm = createVm()
        val fallback = assertIs<StyleState.Fallback>(vm.state.value.style)
        assertEquals(AppError.Network, fallback.error)
        assertTrue(fallback.json.contains("rusmap-graticule"))
        style.fail = null
        online.value = true
        advanceUntilIdle()
        assertIs<StyleState.Ready>(vm.state.value.style)
    }

    @Test
    fun `an old copy of the style is loaded again when the network is back`() = runTest(main.dispatcher) {
        // Found in QA-045's emulator check: offline with a style older than its cache lifetime the map said «Нет сети:
        // стиль карты загружен из кэша.»; back online only a failed basemap was loaded again, so that stayed.
        style.origin = DataOrigin.CACHED
        online.value = false
        val vm = createVm()
        assertEquals(DataOrigin.CACHED, assertIs<StyleState.Ready>(vm.state.value.style).origin)
        style.origin = DataOrigin.LIVE
        online.value = true
        advanceUntilIdle()
        assertEquals(DataOrigin.LIVE, assertIs<StyleState.Ready>(vm.state.value.style).origin)
        assertEquals(2, style.requests.size)
    }

    @Test
    fun `long press drops a pin and reverse geocodes it`() = runTest(main.dispatcher) {
        val vm = createVm()
        val point = GeoPoint(37.5663, 126.9779)
        geocoder.reverseResult = Outcome.Success(
            testPlace("osm:N1", "서울시청", 37.5664, 126.9780).copy(
                names = PlaceNames(local = "서울시청", russian = "Мэрия Сеула"),
                address = Address(road = "세종대로", houseNumber = "110"),
            ),
        )
        vm.onMapLongPress(point)
        assertEquals(ReverseState.Loading, vm.state.value.sheet?.reverse)
        advanceUntilIdle()
        val sheet = assertNotNull(vm.state.value.sheet)
        assertEquals(ReverseState.Idle, sheet.reverse)
        assertEquals("Мэрия Сеула", sheet.place.names.primary)
        assertEquals(point, sheet.place.location, "the pin stays where the user pressed")
        assertEquals(listOf(point), geocoder.reverseCalls)
    }

    @Test
    fun `reverse geocoding failures and empty answers are explicit`() = runTest(main.dispatcher) {
        val vm = createVm()
        geocoder.reverseResult = Outcome.Failure(AppError.RateLimited(3))
        vm.onMapLongPress(GeoPoint(37.0, 127.0))
        advanceUntilIdle()
        assertEquals(ReverseState.Failed(AppError.RateLimited(3)), vm.state.value.sheet?.reverse)
        geocoder.reverseResult = Outcome.Success(null)
        vm.retryReverse()
        advanceUntilIdle()
        assertEquals(ReverseState.NotFound, vm.state.value.sheet?.reverse)
    }

    @Test
    fun `category search keeps places within 2 km of the map centre, nearest first, and fits the camera`() = runTest(main.dispatcher) {
        val vm = createVm()
        val centre = GeoPoint(37.565, 126.98)
        vm.onCameraIdle(CameraPosition(centre, 15.0), seoulArea, 2.0)
        val near = testPlace("a", "Аптека 1", 37.566, 126.981)
        val nearest = testPlace("b", "Аптека 2", 37.5652, 126.9802)
        // A box-shaped answer also covers its corners: 2,5 km away, outside the circle.
        val corner = testPlace("c", "Аптека 3", 37.5815, 126.9985)
        poi.result = Outcome.Success(listOf(near, corner, nearest))
        vm.onCategorySelected(PoiCategory.PHARMACY)
        with(assertNotNull(vm.state.value.results)) {
            assertTrue(loading)
            assertEquals(NearbyAnchor(centre, NearbyAnchorKind.MAP_CENTER), anchor, "the searched circle shows at once")
        }
        val searching = assertIs<CameraAction.FitBounds>(vm.state.value.cameraCommand?.action).box
        assertEquals(GeoMath.boxAround(centre, 2_000.0), searching, "while it looks, the map frames the whole circle")
        advanceUntilIdle()
        val results = assertNotNull(vm.state.value.results)
        assertEquals(PoiCategory.PHARMACY, results.category)
        assertEquals(listOf("b", "a"), results.places.map { it.id }, "only within 2 km, nearest first")
        assertEquals(PoiCall(PoiCategory.PHARMACY, centre, 2_000.0), poi.calls.single(), "a nearby request, not the whole view")
        val box = assertIs<CameraAction.FitBounds>(vm.state.value.cameraCommand?.action).box
        assertTrue(centre in box && near.location in box && nearest.location in box)
        assertFalse(corner.location in box, "the camera does not frame what is not listed")
    }

    @Test
    fun `category search looks around the user's current position, wherever the map is`() = runTest(main.dispatcher) {
        location.permission = true
        val vm = createVm(clocksFollowTestTime = true)
        vm.onForeground()
        runCurrent()
        val now = testScheduler.currentTime
        val here = GeoPoint(37.5547, 126.9707)
        location.fixes.emit(LocationFix(here, 5f, null, null, timeMillis = 1_700_000_000_000L + now, elapsedRealtimeMillis = now))
        runCurrent()
        // The user looks at Busan while standing in Seoul.
        vm.onCameraIdle(CameraPosition(GeoPoint(35.1796, 129.0756), 14.0), BoundingBox(35.16, 129.05, 35.20, 129.10), 4.0)
        vm.onCategorySelected(PoiCategory.CAFE)
        runCurrent()
        assertEquals(here, poi.calls.last().center, "around the user, not the map")
        assertEquals(NearbyAnchor(here, NearbyAnchorKind.MY_LOCATION), vm.state.value.results?.anchor)

        // The user walks on: the same category measures from the new position.
        val later = GeoPoint(37.5600, 126.9750)
        location.fixes.emit(LocationFix(later, 5f, null, null, timeMillis = 1_700_000_000_000L + now, elapsedRealtimeMillis = now))
        runCurrent()
        vm.onCategorySelected(PoiCategory.CAFE)
        runCurrent()
        assertEquals(later, poi.calls.last().center)

        // The fix grows old (no signal): the centre of the map stands in for it.
        advanceTimeBy(MapViewModel.CURRENT_LOCATION_MAX_AGE_MS + 1_000)
        assertNull(vm.state.value.currentLocation)
        vm.onCategorySelected(PoiCategory.CAFE)
        runCurrent()
        assertEquals(GeoPoint(35.1796, 129.0756), poi.calls.last().center)
        assertEquals(NearbyAnchorKind.MAP_CENTER, vm.state.value.results?.anchor?.kind)
        vm.onBackground()
    }

    @Test
    fun `without a location a repeated category searches around the map's new centre`() = runTest(main.dispatcher) {
        val vm = createVm()
        val first = GeoPoint(37.5663, 126.9779)
        val moved = GeoPoint(37.5172, 127.0473)
        vm.onCameraIdle(CameraPosition(first, 15.0), null, 2.0)
        vm.onCategorySelected(PoiCategory.FOOD)
        advanceUntilIdle()
        vm.onCameraIdle(CameraPosition(moved, 15.0), null, 2.0)
        vm.onCategorySelected(PoiCategory.FOOD)
        advanceUntilIdle()
        assertEquals(listOf(first, moved), poi.calls.map { it.center })
        assertTrue(poi.calls.all { it.radiusMeters == 2_000.0 })
    }

    @Test
    fun `nothing within 2 km shows an empty list and frames the searched circle`() = runTest(main.dispatcher) {
        val vm = createVm()
        val centre = GeoPoint(37.30, 126.40)
        vm.onCameraIdle(CameraPosition(centre, 14.0), null, 4.0)
        poi.result = Outcome.Success(listOf(testPlace("far", "Аптека вдали", 37.33, 126.40)))
        vm.onCategorySelected(PoiCategory.PHARMACY)
        advanceUntilIdle()
        with(assertNotNull(vm.state.value.results)) {
            assertFalse(loading)
            assertNull(error)
            assertTrue(places.isEmpty(), "3,3 km away is not «рядом»")
            assertEquals(centre, anchor?.point)
        }
        val box = assertIs<CameraAction.FitBounds>(vm.state.value.cameraCommand?.action).box
        assertEquals(2_000.0, GeoMath.distanceMeters(centre, GeoPoint(box.north, centre.longitude)), 1.0, "the circle is framed")
        assertNull(vm.state.value.message, "the results panel says so; no extra snackbar")
    }

    @Test
    fun `offline, a category repeated near the point just searched answers from that search's cache`() = runTest(main.dispatcher) {
        // Emulator QA: «Аптеки» online, the fit moved the map, then offline «Аптеки» again → «Нет соединения…»: the repeat
        // asked around another point, and only the first one was in the cache.
        val vm = createVm()
        val first = GeoPoint(37.5545, 126.9705)
        vm.onCameraIdle(CameraPosition(first, 17.0), null, 0.5)
        val pharmacies = listOf(
            testPlace("a", "Аптека 1", 37.553, 126.969),
            testPlace("b", "Аптека 2", 37.556, 126.972),
            GeoMath.destination(first, 90.0, 1_900.0).let { testPlace("c", "Аптека 3", it.latitude, it.longitude) },
        )
        poi.result = Outcome.Success(pharmacies)
        vm.onCategorySelected(PoiCategory.PHARMACY)
        advanceUntilIdle()
        assertEquals(3, vm.state.value.results?.places?.size)

        val moved = GeoMath.destination(first, 270.0, 500.0)
        vm.onCameraIdle(CameraPosition(moved, 16.3), null, 0.8)
        poi.answer = { call -> if (call.center == first) Outcome.Success(pharmacies, DataOrigin.CACHED) else Outcome.Failure(AppError.Network) }
        vm.onCategorySelected(PoiCategory.PHARMACY)
        advanceUntilIdle()
        with(assertNotNull(vm.state.value.results)) {
            assertNull(error, "the answer from the cache, not «Нет соединения»")
            assertEquals(listOf("a", "b"), places.map { it.id }, "only its places within 2 km of the new point (c is 2,4 km away)")
            assertEquals(DataOrigin.CACHED, origin, "said to come from the cache")
            assertEquals(moved, anchor?.point)
        }
        assertEquals(listOf(first, moved, first), poi.calls.map { it.center })

        // Online nothing changes: the point as it is is asked for.
        poi.answer = null
        vm.onCategorySelected(PoiCategory.PHARMACY)
        advanceUntilIdle()
        assertEquals(moved, poi.calls.last().center)
        // Offline somewhere else: the honest error.
        vm.onCameraIdle(CameraPosition(GeoPoint(37.51, 127.035), 15.0), null, 2.0)
        poi.answer = { _ -> Outcome.Failure(AppError.Network) }
        vm.onCategorySelected(PoiCategory.PHARMACY)
        advanceUntilIdle()
        assertEquals(AppError.Network, vm.state.value.results?.error)
    }

    @Test
    fun `offline, each category answers from its own last search`() = runTest(main.dispatcher) {
        // Review pass 4: one remembered area for all categories — «Аптеки», then «Кафе», then offline «Аптеки» had lost
        // the pharmacies' area and said «Нет соединения» although their answer was still in the cache.
        val vm = createVm()
        val first = GeoPoint(37.5545, 126.9705)
        vm.onCameraIdle(CameraPosition(first, 17.0), null, 0.5)
        val pharmacies = listOf(testPlace("a", "Аптека 1", 37.553, 126.969), testPlace("b", "Аптека 2", 37.556, 126.972))
        val cafes = listOf(testPlace("c", "Кафе 1", 37.554, 126.970))
        poi.answer = { call -> Outcome.Success(if (call.category == PoiCategory.PHARMACY) pharmacies else cafes) }
        vm.onCategorySelected(PoiCategory.PHARMACY)
        advanceUntilIdle()
        val second = GeoPoint(37.5550, 126.9712)
        vm.onCameraIdle(CameraPosition(second, 16.3), null, 0.8)
        vm.onCategorySelected(PoiCategory.CAFE)
        advanceUntilIdle()
        assertEquals(1, vm.state.value.results?.places?.size)

        vm.onCameraIdle(CameraPosition(GeoPoint(37.5548, 126.9709), 16.6), null, 0.7)
        poi.answer = { call ->
            if (call.category == PoiCategory.PHARMACY && call.center == first) Outcome.Success(pharmacies, DataOrigin.CACHED) else Outcome.Failure(AppError.Network)
        }
        vm.onCategorySelected(PoiCategory.PHARMACY)
        advanceUntilIdle()
        with(assertNotNull(vm.state.value.results)) {
            assertNull(error, "the pharmacies from their own earlier search, not «Нет соединения»")
            assertEquals(2, places.size)
            assertEquals(DataOrigin.CACHED, origin)
        }
    }

    @Test
    fun `map clicks select results or close the card`() = runTest(main.dispatcher) {
        val vm = createVm()
        val places = listOf(testPlace("x", "Кафе", 37.56, 126.97), testPlace("y", "Бар", 37.57, 126.98))
        vm.showSearchResults("кафе", places, com.alex.rusmap.core.domain.model.DataOrigin.LIVE)
        vm.onMapClick(GeoPoint(37.57, 126.98), MapViewModel.FEATURE_RESULT + "1")
        advanceUntilIdle()
        assertEquals("y", vm.state.value.sheet?.place?.id)
        vm.onMapClick(GeoPoint(37.0, 127.0), null)
        assertNull(vm.state.value.sheet)
    }

    @Test
    fun `saving a place stores it with group and note`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.selectPlace(testPlace("osm:N5", "Кофейня", 37.5, 127.0))
        advanceUntilIdle()
        vm.saveFavorite("Любимая кофейня", "латте", groupId = null)
        advanceUntilIdle()
        val saved = favorites.favorites.value.single()
        assertEquals("Любимая кофейня", saved.title)
        assertEquals("osm:N5", saved.sourceId)
        assertEquals(saved, vm.state.value.sheet?.favorite)
        assertEquals(MapMessage.FavoriteSaved, vm.state.value.message)
        vm.onMessageShown()
        vm.setShortcut(ShortcutKind.HOME, "Дом")
        advanceUntilIdle()
        assertEquals(ShortcutKind.HOME, shortcuts.shortcuts.value.single().kind)
        // Emulator QA: Home showed «Дом / Дом» — the label was stored instead of the place, so nobody could tell which.
        assertEquals("Кофейня", shortcuts.shortcuts.value.single().title)
        vm.removeFavorite()
        advanceUntilIdle()
        assertTrue(favorites.favorites.value.isEmpty())
        val removed = assertIs<MapMessage.FavoriteRemoved>(vm.state.value.message)
        vm.restoreFavorite(removed.favorite)
        advanceUntilIdle()
        assertEquals("Любимая кофейня", favorites.favorites.value.single().title)
        assertEquals("Любимая кофейня", vm.state.value.sheet?.favorite?.title, "the card shows the restored favourite")
    }

    @Test
    fun `my-location button asks for permission in context`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.eventFlow.test {
            vm.onMyLocationPressed()
            assertEquals(MapEvent.RequestLocationPermission, awaitItem())
        }
        vm.onLocationPermissionResult(granted = false, permanentlyDenied = true)
        assertEquals(MapMessage.LocationDenied(permanently = true), vm.state.value.message)
        assertEquals(FollowMode.NONE, vm.state.value.followMode)
    }

    @Test
    fun `follow modes cycle and stop when the user pans`() = runTest(main.dispatcher) {
        location.permission = true
        val vm = createVm()
        vm.onForeground()
        location.fixes.emit(LocationFix(GeoPoint(37.5, 127.0), 5f, null, null, 0))
        advanceUntilIdle()
        vm.onMyLocationPressed()
        assertEquals(FollowMode.FOLLOW, vm.state.value.followMode)
        assertEquals(GeoPoint(37.5, 127.0), vm.state.value.myLocation?.point)
        vm.onMyLocationPressed()
        assertEquals(FollowMode.FOLLOW_COMPASS, vm.state.value.followMode)
        vm.onTrackingDismissed()
        assertEquals(FollowMode.NONE, vm.state.value.followMode)
        vm.onBackground()
    }

    @Test
    fun `my location shows the whole circle of an approximate fix`() = runTest(main.dispatcher) {
        // Emulator QA: with only approximate location granted (±2 km) «Моё местоположение» zoomed to street level on a
        // point kilometres away; the accuracy circle covered the whole screen and nothing showed where the user was.
        location.permission = true
        val vm = createVm()
        vm.onForeground()
        location.fixes.emit(LocationFix(GeoPoint(37.5547, 126.9707), 2_000f, null, null, 0))
        advanceUntilIdle()
        vm.onMyLocationPressed()
        val zoom = assertIs<CameraAction.MoveTo>(vm.state.value.cameraCommand?.action).zoom!!
        assertTrue(zoom in 11.5..12.5, "a ±2 km circle fits the screen at about zoom 12, not $zoom")
        vm.onBackground()

        val precise = LocationFix(GeoPoint(37.5547, 126.9707), 8f, null, null, 0)
        assertEquals(MapViewModel.LOCATE_ZOOM, MapViewModel.locateZoom(12.0, precise), "street level for a precise fix")
        assertEquals(17.0, MapViewModel.locateZoom(17.0, precise), "a closer zoom is kept")
        assertEquals(MapViewModel.LOCATE_ZOOM, MapViewModel.locateZoom(12.0, precise.copy(accuracyMeters = null)))
    }

    @Test
    fun `an old last-known fix moves the puck but is not taken for where the user is now`() = runTest(main.dispatcher) {
        // Field QA: right after launch a pin at the user's position said «870 м от вас», nearby pharmacies were listed
        // from 1,7 км instead of 900 м, and a route from «Моё местоположение» started off-route: the platform's last
        // known fix, emitted first, was 26 minutes old.
        location.permission = true
        val vm = createVm(clocksFollowTestTime = true)
        vm.onForeground()
        runCurrent()
        val old = GeoPoint(37.5610, 126.9750)
        val now = testScheduler.currentTime
        location.fixes.emit(LocationFix(old, 5f, null, null, timeMillis = 1_700_000_000_000L + now - 26 * 60_000L, elapsedRealtimeMillis = now - 26 * 60_000L))
        runCurrent()
        with(vm.state.value) {
            assertFalse(distanceFromMe, "distances from a 26-minute-old fix are not presented as «от вас»")
            assertEquals(camera.target, distanceReference)
            assertNull(currentLocation, "not a route start for «Моё местоположение»")
            assertEquals(old, myLocation?.point, "the puck still shows the last known position")
        }

        val here = GeoPoint(37.5547, 126.9707)
        location.fixes.emit(LocationFix(here, 5f, null, null, timeMillis = 1_700_000_000_000L + now, elapsedRealtimeMillis = now))
        runCurrent()
        with(vm.state.value) {
            assertEquals(here, currentLocation?.point)
            assertTrue(distanceFromMe)
            assertEquals(here, distanceReference)
        }

        // No newer fix for longer than the limit (signal lost indoors, app in the background): not current any more.
        advanceTimeBy(MapViewModel.CURRENT_LOCATION_MAX_AGE_MS - 1_000)
        assertEquals(here, vm.state.value.currentLocation?.point)
        advanceTimeBy(2_000)
        assertNull(vm.state.value.currentLocation)
        assertEquals(here, vm.state.value.myLocation?.point)
        vm.onBackground()
    }

    @Test
    fun `my location with only an old fix says that it is not the current position`() = runTest(main.dispatcher) {
        // Review of QA-035: «Моё местоположение» still centred the map at street level on a 26-minute-old last-known
        // fix without a word. The puck (and the map following it) keep showing that fix, so the user is told.
        location.permission = true
        val vm = createVm(clocksFollowTestTime = true)
        vm.onForeground()
        runCurrent()
        val now = testScheduler.currentTime
        val old = GeoPoint(37.5610, 126.9750)
        location.fixes.emit(LocationFix(old, 5f, null, null, timeMillis = 1_700_000_000_000L + now - 26 * 60_000L, elapsedRealtimeMillis = now - 26 * 60_000L))
        runCurrent()
        vm.onMyLocationPressed()
        assertEquals(old, assertIs<CameraAction.MoveTo>(vm.state.value.cameraCommand?.action).target, "the last known position is shown")
        assertEquals(MapMessage.LocationNotCurrent, vm.state.value.message)

        vm.onMessageShown()
        vm.onMyLocationPressed() // follow with compass
        vm.onMyLocationPressed() // stop following
        location.fixes.emit(LocationFix(GeoPoint(37.5547, 126.9707), 5f, null, null, timeMillis = 1_700_000_000_000L + now, elapsedRealtimeMillis = now))
        runCurrent()
        vm.onMyLocationPressed()
        assertEquals(GeoPoint(37.5547, 126.9707), assertIs<CameraAction.MoveTo>(vm.state.value.cameraCommand?.action).target)
        assertNull(vm.state.value.message, "a current fix needs no remark")
        vm.onBackground()
    }

    @Test
    fun `only a request for my location gets the remark about an old fix`() = runTest(main.dispatcher) {
        // Self-review of the remark: coming back to the app while following restarts location updates with the last
        // known fix, minutes old after a while in the background; the remark then came on every return although a fresh
        // fix follows within a second, and it was already wrong by then.
        location.permission = true
        val vm = createVm(clocksFollowTestTime = true)
        vm.onForeground()
        runCurrent()
        vm.onMyLocationPressed() // no fix known yet: the first one answers the request
        val now = testScheduler.currentTime
        val here = GeoPoint(37.5547, 126.9707)
        location.fixes.emit(LocationFix(here, 5f, null, null, timeMillis = 1_700_000_000_000L + now - 26 * 60_000L, elapsedRealtimeMillis = now - 26 * 60_000L))
        runCurrent()
        assertEquals(MapMessage.LocationNotCurrent, vm.state.value.message, "the answer to the request is an old fix")
        vm.onMessageShown()
        location.fixes.emit(LocationFix(here, 5f, null, null, timeMillis = 1_700_000_000_000L + now, elapsedRealtimeMillis = now))
        runCurrent()
        assertNull(vm.state.value.message)

        vm.onBackground()
        advanceTimeBy(5 * 60_000L)
        vm.onForeground() // the last known fix, now five minutes old, is delivered first
        runCurrent()
        assertEquals(FollowMode.FOLLOW, vm.state.value.followMode)
        assertNull(vm.state.value.currentLocation)
        assertNull(vm.state.value.message, "no remark when nobody asked")
        vm.onBackground()
    }

    @Test
    fun `the remark answers a permission granted for my location, not one granted for navigation`() = runTest(main.dispatcher) {
        // Live navigation asks for the permission itself (announce = false) and shows its own GPS status: an old first
        // fix must not add «Текущее местоположение ещё не определено…» on top of the starting guidance.
        val now = testScheduler.currentTime
        val old = LocationFix(GeoPoint(37.5547, 126.9707), 5f, null, null, timeMillis = 1_700_000_000_000L + now - 26 * 60_000L, elapsedRealtimeMillis = now - 26 * 60_000L)
        location.permission = false
        val forNavigation = createVm(clocksFollowTestTime = true)
        forNavigation.onForeground() // no permission yet: no location updates
        location.permission = true
        forNavigation.onLocationPermissionResult(granted = true, permanentlyDenied = false, announce = false)
        location.fixes.emit(old)
        runCurrent()
        assertEquals(old.point, forNavigation.state.value.myLocation?.point, "the old fix did arrive")
        assertNull(forNavigation.state.value.message)
        forNavigation.onBackground()

        location.permission = false
        val forLocate = createVm(clocksFollowTestTime = true)
        forLocate.onForeground()
        location.permission = true
        forLocate.onLocationPermissionResult(granted = true, permanentlyDenied = false) // from «Моё местоположение»
        runCurrent() // the old fix is the first one delivered
        assertEquals(MapMessage.LocationNotCurrent, forLocate.state.value.message)
        forLocate.onBackground()
    }

    @Test
    fun `approximate location stays current between the platform's rare updates`() = runTest(main.dispatcher) {
        // Emulator QA: with approximate location only, Android throttles RusMap to one fix per 10 minutes
        // («(COARSE) Request[@+10m0s0ms]»); a one-minute limit showed «от центра карты» for good.
        location.permission = true
        location.precise = false
        val vm = createVm(clocksFollowTestTime = true)
        vm.onForeground()
        runCurrent()
        val now = testScheduler.currentTime
        val rough = GeoPoint(37.5547, 126.9707)
        location.fixes.emit(LocationFix(rough, 2_000f, null, null, timeMillis = 1_700_000_000_000L + now - 5 * 60_000L, elapsedRealtimeMillis = now - 5 * 60_000L))
        runCurrent()
        assertTrue(vm.state.value.distanceFromMe, "a 5-minute-old approximate fix is the latest there will be")
        advanceTimeBy(MapViewModel.APPROXIMATE_LOCATION_MAX_AGE_MS - 5 * 60_000L + 1_000)
        assertFalse(vm.state.value.distanceFromMe, "but not once the next one is overdue")
        vm.onBackground()
    }

    @Test
    fun `disabled location services are reported`() = runTest(main.dispatcher) {
        location.permission = true
        location.enabled = false
        val vm = createVm()
        vm.onMyLocationPressed()
        assertEquals(MapMessage.LocationDisabled, vm.state.value.message)
    }

    @Test
    fun `camera position is persisted after the map settles`() = runTest(main.dispatcher) {
        val vm = createVm()
        val camera = CameraPosition(GeoPoint(37.1, 127.1), 14.0, bearing = 30.0, tilt = 45.0)
        vm.onCameraIdle(camera, seoulArea, 1.0)
        advanceTimeBy(MapViewModel.CAMERA_SAVE_DEBOUNCE_MS + 100)
        assertEquals(camera, settings.camera)
    }

    @Test
    fun `measuring collects points from map taps`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.startMeasure()
        vm.onMapClick(GeoPoint(37.0, 127.0), null)
        vm.onMapClick(GeoPoint(37.0, 127.01), null)
        val measure = assertNotNull(vm.state.value.measure)
        assertEquals(2, measure.points.size)
        assertTrue(measure.distanceMeters in 880.0..900.0)
        vm.undoMeasurePoint()
        assertEquals(1, vm.state.value.measure?.points?.size)
        vm.stopMeasure()
        assertNull(vm.state.value.measure)
        vm.startPickOnMap()
        vm.onCameraMoved(CameraPosition(GeoPoint(37.2, 127.2), 15.0), 1.0)
        assertEquals(GeoPoint(37.2, 127.2), vm.finishPickOnMap())
        assertFalse(vm.state.value.pickingOnMap)
    }

    @Test
    fun `an offline raster package replaces the basemap only while offline by default`() = runTest(main.dispatcher) {
        offlineMaps.state.value = OfflineMapsState(listOf(offlinePackage(TileFormat.PNG)), activeId = "p1", use = OfflineMapUse.WHEN_OFFLINE)
        val vm = createVm()
        assertIs<StyleState.Ready>(vm.state.value.style, "online: the regular map")
        online.value = false
        advanceUntilIdle()
        val style = assertIs<StyleState.Package>(vm.state.value.style)
        assertEquals("Сеул офлайн", style.pkg.name)
        assertTrue(style.json.contains("mbtiles:///data/user/0/com.alex.rusmap/no_backup/offline-maps/p1.mbtiles"), style.json)
        assertTrue(style.json.contains("\"type\":\"raster\""))
        online.value = true
        advanceUntilIdle()
        assertIs<StyleState.Ready>(vm.state.value.style)
        offlineMaps.select("p1", OfflineMapUse.ALWAYS)
        advanceUntilIdle()
        assertIs<StyleState.Package>(vm.state.value.style, "the user can prefer the package even online")
        offlineMaps.remove("p1")
        advanceUntilIdle()
        assertIs<StyleState.Ready>(vm.state.value.style, "removing the package restores the online map")
    }

    @Test
    fun `a vector package reuses the localised style, or a minimal one without it`() = runTest(main.dispatcher) {
        style.json = """{"version":8,"sources":{"openmaptiles":{"type":"vector","url":"https://tiles.openfreemap.org/planet"}},"layers":[]}"""
        offlineMaps.state.value = OfflineMapsState(listOf(offlinePackage(TileFormat.PBF)), activeId = "p1", use = OfflineMapUse.ALWAYS)
        val vm = createVm()
        val patched = assertIs<StyleState.Package>(vm.state.value.style)
        assertTrue(patched.json.contains("mbtiles:///"), patched.json)
        assertFalse(patched.json.contains("tiles.openfreemap.org/planet"), "tiles come from the package, not the network")

        style.json = """{"version":8}"""
        vm.retryStyle()
        advanceUntilIdle()
        val minimal = assertIs<StyleState.Package>(vm.state.value.style)
        assertEquals("rusmap-offline", minimal.facts?.openMapTilesSourceId)
        assertTrue(minimal.json.contains("\"source-layer\":\"transportation\""))
    }

    private fun SavedStateHandle.afterProcessDeath() = SavedStateHandle(keys().associateWith { get<Any>(it) })

    @Test
    fun `the open place card comes back after process death as a snapshot`() = runTest(main.dispatcher) {
        // Emulator QA (qa5h2, evidence 08): a card open when Android ended RusMap in the background was gone on return,
        // while the camera came back. It returns with what a search history entry keeps — nothing is made up.
        val handle = SavedStateHandle()
        val first = createVm(savedState = handle)
        val place = testPlace("osm:N42", "서울역", 37.5547, 126.9707, typeLabel = "Вокзал").copy(
            names = PlaceNames(local = "서울역", russian = "Сеульский вокзал"),
            address = Address(road = "Хангандэро", houseNumber = "405", city = "Сеул"),
            openingHours = "24/7",
        )
        favorites.saveFavorite(FavoritePlace(0, null, "Вокзал", "", place.location, null, null, "osm:N42", 0, 0))
        first.selectPlace(place)
        advanceUntilIdle()

        val restoredHandle = handle.afterProcessDeath()
        val restored = createVm(savedState = restoredHandle)
        val sheet = assertNotNull(restored.state.value.sheet)
        assertEquals("osm:N42", sheet.place.id)
        assertEquals("Сеульский вокзал", sheet.place.names.primary)
        assertEquals(place.location, sheet.place.location)
        assertEquals("Хангандэро, 405, Сеул", sheet.place.address?.shortLine())
        assertFalse(sheet.isDroppedPin)
        assertNull(sheet.place.openingHours)
        assertNotNull(sheet.favorite, "still recognised as a favourite")

        restored.closeSheet()
        advanceUntilIdle()
        assertNull(createVm(savedState = restoredHandle.afterProcessDeath()).state.value.sheet, "a closed card stays closed")
    }

    @Test
    fun `a dropped pin comes back and its address is looked up again`() = runTest(main.dispatcher) {
        geocoder.reverseResult = Outcome.Success(testPlace("osm:W7", "Намдэмун", 37.5597, 126.9752))
        val handle = SavedStateHandle()
        val first = createVm(savedState = handle)
        first.onMapLongPress(GeoPoint(37.5597, 126.9752))
        advanceUntilIdle()
        assertEquals(1, geocoder.reverseCalls.size)

        geocoder.reverseResult = Outcome.Failure(AppError.Network)
        val restored = createVm(savedState = handle.afterProcessDeath())
        val sheet = assertNotNull(restored.state.value.sheet)
        assertTrue(sheet.isDroppedPin)
        assertEquals(GeoPoint(37.5597, 126.9752), sheet.place.location)
        assertEquals(2, geocoder.reverseCalls.size)
        assertIs<ReverseState.Failed>(sheet.reverse, "offline now: said so, with «Повторить», not an old address as if current")
    }

    @Test
    fun `unusable saved card values are ignored and long ones bounded`() = runTest(main.dispatcher) {
        val broken = SavedStateHandle(mapOf("map.card.id" to "osm:N1", "map.card.lat" to 123.0, "map.card.lon" to 126.9))
        assertNull(createVm(savedState = broken).state.value.sheet)
        assertTrue(broken.keys().isEmpty(), "forgotten")

        val long = SavedStateHandle(
            mapOf(
                "map.card.id" to "osm:N1",
                "map.card.lat" to 37.5,
                "map.card.lon" to 126.9,
                "map.card.title" to "Я".repeat(5_000),
                "map.card.address" to "А".repeat(5_000),
            ),
        )
        val sheet = assertNotNull(createVm(savedState = long).state.value.sheet)
        assertEquals(300, sheet.place.names.primary?.length)
        assertEquals(300, sheet.place.address?.shortLine()?.length)
    }

    @Test
    fun `a search waits for the map to report its area and never covers the whole world`() = runTest(main.dispatcher) {
        // Emulator QA: a search link that started RusMap ran before the map was laid out (no visible area yet).
        settings.camera = CameraPosition(GeoPoint(37.5547, 126.9707), 15.0)
        val vm = createVm()
        val waiting = async { vm.searchArea() }
        runCurrent()
        assertFalse(waiting.isCompleted, "waits for the map")
        vm.onCameraIdle(CameraPosition(GeoPoint(37.5547, 126.9707), 15.0), seoulArea, 1.0)
        runCurrent()
        assertEquals(seoulArea, waiting.await())
        assertEquals(seoulArea, vm.searchArea(), "known at once afterwards")

        // A map that never reports its area (e.g. failed to load): the smallest nearby area around the camera.
        val silent = createVm()
        val fallback = async { silent.searchArea() }
        advanceTimeBy(MapViewModel.SEARCH_AREA_WAIT_MS + 1)
        assertEquals(PlaceSearchUseCase.nearbyArea(GeoPoint(37.5547, 126.9707)), fallback.await())
    }

    @Test
    fun `only a rough position of the user makes distances approximate`() {
        fun state(accuracy: Float?) = MapUiState(
            currentLocation = LocationFix(GeoPoint(37.5547, 126.9707), accuracy, null, null, 0L),
        )
        assertEquals(2_000.0, state(2_000f).distanceUncertaintyMeters, "approximate location")
        assertEquals(300.0, state(300f).distanceUncertaintyMeters, "cell towers")
        assertNull(state(12f).distanceUncertaintyMeters, "GPS")
        assertNull(state(null).distanceUncertaintyMeters, "unknown accuracy")
        assertNull(MapUiState().distanceUncertaintyMeters, "distances from the map centre")
    }

    @Test
    fun `showing the user near a pole or with a huge accuracy stays within the map's zoom range`() {
        // Read-only review (qa10h): locateZoom had no lower bound — at a pole cos(latitude) is ~0 and the zoom was about
        // −34; an accuracy of thousands of kilometres gave 0.8, below the map's minimum.
        fun zoom(latitude: Double, accuracy: Float) = MapViewModel.locateZoom(12.0, LocationFix(GeoPoint(latitude, 0.0), accuracy, null, null, 0))
        listOf(90.0 to 10f, -90.0 to 2_000f, 89.99 to 10f, 37.5 to 5_000_000f).forEach { (latitude, accuracy) ->
            val z = zoom(latitude, accuracy)
            assertTrue(z.isFinite() && z in MapViewModel.MIN_LOCATE_ZOOM..MapViewModel.LOCATE_ZOOM, "latitude $latitude, ±$accuracy m → $z")
        }
        assertEquals(12.09, zoom(37.5, 2_000f), 0.05, "unchanged away from the poles")
    }

    @Test
    fun `the tilted navigation camera is not kept for the next start`() = runTest(main.dispatcher) {
        // Emulator QA: guidance that ended with the process left the navigation camera (tilt 45°) saved; the next start
        // opened tilted, and on a 320 dp phone the route fit then hid both ends of the route under the panels.
        val vm = createVm()
        vm.onCameraIdle(CameraPosition(GeoPoint(37.55, 126.97), 15.0), seoulArea, 1.0)
        advanceTimeBy(MapViewModel.CAMERA_SAVE_DEBOUNCE_MS + 100)
        assertEquals(CameraPosition(GeoPoint(37.55, 126.97), 15.0), settings.camera)

        vm.setNavigationActive(true)
        vm.onCameraIdle(CameraPosition(GeoPoint(37.56, 126.98), 17.0, bearing = 30.0, tilt = 45.0), seoulArea, 1.0)
        advanceTimeBy(MapViewModel.CAMERA_SAVE_DEBOUNCE_MS + 100)
        assertEquals(CameraPosition(GeoPoint(37.55, 126.97), 15.0), settings.camera, "the camera from before guidance stays saved")

        vm.setNavigationActive(false)
        vm.onCameraIdle(CameraPosition(GeoPoint(37.56, 126.98), 16.0), seoulArea, 1.0)
        advanceTimeBy(MapViewModel.CAMERA_SAVE_DEBOUNCE_MS + 100)
        assertEquals(CameraPosition(GeoPoint(37.56, 126.98), 16.0), settings.camera)
    }

    @Test
    fun `a move asked for as guidance ends keeps the map flat and north-up`() = runTest(main.dispatcher) {
        // Emulator QA: a link that waited for guidance opens as it ends; its move replaced the reset of the tilted,
        // heading-up navigation camera, and each move keeps the camera's tilt and bearing.
        val vm = createVm()
        val gyeongbokgung = GeoPoint(37.5796, 126.977)
        vm.moveCamera(CameraAction.ResetView)
        vm.showPoint(gyeongbokgung, "Gyeongbokgung", 16.0)
        val move = vm.state.value.cameraCommand
        assertEquals(CameraAction.MoveTo(gyeongbokgung, 16.0), move?.action)
        assertEquals(true, move?.flat, "the move replacing the reset ends flat and north-up")
        vm.moveCamera(CameraAction.ZoomBy(1.0))
        assertEquals(true, vm.state.value.cameraCommand?.flat, "until the map settles, every move does (zoom too)")

        // Review pass 4: the flag used to last until the map reported a flat camera, so after a gesture that cut the reset
        // short (the map settles tilted: the user's own tilt) the next move still flattened the map.
        vm.onCameraCommandApplied(vm.state.value.cameraCommand!!.id)
        vm.onCameraIdle(CameraPosition(GeoPoint(37.56, 126.98), 17.0, bearing = 30.0, tilt = 45.0), seoulArea, 1.0)
        vm.moveCamera(CameraAction.FitBounds(seoulArea))
        assertEquals(false, vm.state.value.cameraCommand?.flat, "once the map has settled, moves keep the user's own tilt")
    }
}

