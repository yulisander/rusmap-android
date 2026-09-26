package com.alex.rusmap.ui

import app.cash.turbine.test
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.search.LocalSuggestion
import com.alex.rusmap.core.domain.testing.FakeAutocompleteProvider
import com.alex.rusmap.core.domain.testing.FakeFavoritesRepository
import com.alex.rusmap.core.domain.testing.FakeGeocoder
import com.alex.rusmap.core.domain.testing.FakeHistoryRepository
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.core.domain.testing.FakeShortcutsRepository
import com.alex.rusmap.core.domain.testing.testPlace
import com.alex.rusmap.core.domain.usecase.PlaceSearchUseCase
import com.alex.rusmap.core.domain.usecase.SearchScope
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.testing.testProviders
import com.alex.rusmap.ui.search.RemoteSuggestions
import com.alex.rusmap.ui.search.SearchEvent
import com.alex.rusmap.ui.search.SearchResults
import com.alex.rusmap.ui.search.SearchViewModel
import com.alex.rusmap.ui.search.SuggestionLabels
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SearchViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val history = FakeHistoryRepository()
    private val favorites = FakeFavoritesRepository()
    private val settings = FakeSettingsRepository()
    private val geocoder = FakeGeocoder()
    private val labels = SuggestionLabels(
        categoryTitle = { if (it == PoiCategory.CAFE) "Кафе" else it.name },
        shortcutTitle = { "Дом" },
    )
    private val area = BoundingBox(37.5, 126.9, 37.6, 127.1)

    private fun TestScope.createVm() = SearchViewModel(
        history, favorites, FakeShortcutsRepository(), settings, FakeProviderSource(testProviders(geocoder = geocoder)), labels,
    ).also { advanceUntilIdle() }

    @Test
    fun `without an autocomplete service typing stays local`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.onQueryChange("Сеульский")
        advanceTimeBy(SearchViewModel.AUTOCOMPLETE_DEBOUNCE_MS + 100)
        advanceUntilIdle()
        assertEquals(RemoteSuggestions.Off, vm.state.value.remote)
        assertTrue(geocoder.searchCalls.isEmpty())
    }

    @Test
    fun `a configured autocomplete service gets debounced text but Nominatim never does`() = runTest(main.dispatcher) {
        val station = testPlace("osm:N1", "서울역", 37.55, 126.97)
        val autocomplete = FakeAutocompleteProvider(Outcome.Success(listOf(station)))
        val vm = SearchViewModel(
            history, favorites, FakeShortcutsRepository(), settings,
            FakeProviderSource(testProviders(geocoder = geocoder, autocomplete = autocomplete)), labels,
        ).also { advanceUntilIdle() }
        val centre = GeoPoint(37.5663, 126.9779)
        vm.setNear(centre)

        vm.onQueryChange("Се")
        advanceTimeBy(SearchViewModel.AUTOCOMPLETE_DEBOUNCE_MS + 100)
        assertEquals(RemoteSuggestions.Idle, vm.state.value.remote, "fewer than 3 characters are never sent")
        vm.onQueryChange("Сеу")
        advanceTimeBy(100)
        vm.onQueryChange("Сеул")
        advanceTimeBy(SearchViewModel.AUTOCOMPLETE_DEBOUNCE_MS + 100)
        advanceUntilIdle()

        val request = autocomplete.requests.single()
        assertEquals("Сеул", request.query)
        assertEquals(centre, request.near)
        val loaded = assertIs<RemoteSuggestions.Loaded>(vm.state.value.remote)
        assertEquals(listOf(station), loaded.places)
        assertEquals("Тестовая атрибуция подсказок", loaded.provider.attribution)
        assertTrue(geocoder.searchCalls.isEmpty(), "keystrokes never reach the geocoder (Nominatim)")

        vm.onQueryChange("37.5663, 126.9779")
        advanceTimeBy(SearchViewModel.AUTOCOMPLETE_DEBOUNCE_MS + 100)
        assertEquals(RemoteSuggestions.Idle, vm.state.value.remote, "typed coordinates are not sent anywhere")
        assertEquals(1, autocomplete.requests.size)
    }

    @Test
    fun `autocomplete failures are shown and switching the service off hides it`() = runTest(main.dispatcher) {
        val autocomplete = FakeAutocompleteProvider(Outcome.Failure(AppError.RateLimited(2)))
        val source = FakeProviderSource(testProviders(geocoder = geocoder, autocomplete = autocomplete))
        val vm = SearchViewModel(history, favorites, FakeShortcutsRepository(), settings, source, labels).also { advanceUntilIdle() }
        vm.onQueryChange("Пусан")
        advanceTimeBy(SearchViewModel.AUTOCOMPLETE_DEBOUNCE_MS + 100)
        advanceUntilIdle()
        assertEquals(RemoteSuggestions.Failed(AppError.RateLimited(2)), vm.state.value.remote)

        source.providers.value = testProviders(geocoder = geocoder)
        advanceTimeBy(SearchViewModel.AUTOCOMPLETE_DEBOUNCE_MS + 100)
        advanceUntilIdle()
        assertEquals(RemoteSuggestions.Off, vm.state.value.remote)
        assertTrue(geocoder.searchCalls.isEmpty())
    }

    @Test
    fun `typing only produces local suggestions and never calls the geocoder`() = runTest(main.dispatcher) {
        favorites.saveFavorite(FavoritePlace(0, null, "Кофейня у дома", "", GeoPoint(37.5, 127.0), null, null, null, 0, 0))
        val vm = createVm()
        vm.onQueryChange("ко")
        vm.onQueryChange("коф")
        advanceTimeBy(SearchViewModel.SUGGESTION_DEBOUNCE_MS + 50)
        advanceUntilIdle()
        val suggestions = vm.state.value.suggestions
        assertTrue(suggestions.any { it is LocalSuggestion.Category && it.category == PoiCategory.CAFE })
        assertTrue(suggestions.any { it is LocalSuggestion.Favorite })
        assertTrue(geocoder.searchCalls.isEmpty(), "no keystroke autocomplete against Nominatim")
    }

    @Test
    fun `submit searches once around the visible area and records history`() = runTest(main.dispatcher) {
        geocoder.searchResults = Outcome.Success(listOf(testPlace("osm:N1", "서울역", 37.55, 126.97)))
        val vm = createVm()
        vm.onQueryChange(" Сеульский вокзал ")
        vm.submit(area)
        assertEquals(SearchResults.Loading, vm.state.value.results)
        advanceUntilIdle()
        val success = assertIs<SearchResults.Success>(vm.state.value.results)
        assertEquals("Сеульский вокзал", success.query)
        assertEquals(SearchScope.NEARBY, success.scope)
        val request = geocoder.searchCalls.single()
        assertEquals("Сеульский вокзал", request.query)
        assertEquals(PlaceSearchUseCase.nearbyArea(area), request.focusArea)
        assertTrue(request.bounded)
        assertEquals("Сеульский вокзал", history.searches.value.single().query)

        vm.onPlaceChosen(success.places.single(), "Точка на карте")
        advanceUntilIdle()
        assertEquals("osm:N1", history.searches.value.first { it.place != null }.place?.placeId)
    }

    @Test
    fun `a category word near the user finds places on the map, not namesakes abroad`() = runTest(main.dispatcher) {
        // Field report: at the user's real location in Seoul «кафе» listed «Кафе» in Belgrade and Vladivostok, because
        // the visible map was only a ranking hint. Nominatim answers the same word inside a bounded box with the cafés.
        val myeongdong = BoundingBox(37.5580, 126.9780, 37.5700, 126.9880)
        val cafeFurther = testPlace("osm:N2", "Hollys Coffee", 37.5712, 126.9768, "Кафе")
        val cafeNearby = testPlace("osm:N1", "카페개네", 37.5641, 126.9831, "Кафе")
        geocoder.searchResults = Outcome.Success(listOf(testPlace("osm:W1", "Кафе", 44.8176, 20.4569), testPlace("osm:W2", "Кафе", 43.1155, 131.8855)))
        geocoder.boundedSearchResults = Outcome.Success(listOf(cafeFurther, cafeNearby))
        val vm = createVm()
        vm.onQueryChange("кафе")
        vm.submit(myeongdong)
        advanceUntilIdle()
        val success = assertIs<SearchResults.Success>(vm.state.value.results)
        assertEquals(listOf("osm:N1", "osm:N2"), success.places.map { it.id }, "nearby cafés, nearest first")
        assertEquals(SearchScope.NEARBY, success.scope)
        assertEquals(1, geocoder.searchCalls.size, "one request when the area around the map has results")
    }

    @Test
    fun `search everywhere drops the nearby restriction and an empty area falls back to it`() = runTest(main.dispatcher) {
        val moscow = testPlace("osm:R1", "Москва", 55.7558, 37.6173)
        geocoder.searchResults = Outcome.Success(listOf(moscow))
        geocoder.boundedSearchResults = Outcome.Success(emptyList())
        val vm = createVm()
        vm.onQueryChange("Москва")
        vm.submit(area)
        advanceUntilIdle()
        val fallback = assertIs<SearchResults.Success>(vm.state.value.results)
        assertEquals(listOf(moscow), fallback.places)
        assertEquals(SearchScope.EVERYWHERE, fallback.scope)
        assertTrue(fallback.nothingNearby, "the user is told why the results are far away")
        assertEquals(listOf(true, false), geocoder.searchCalls.map { it.bounded })

        geocoder.searchCalls.clear()
        vm.submit(area, everywhere = true)
        advanceUntilIdle()
        val everywhere = assertIs<SearchResults.Success>(vm.state.value.results)
        assertEquals(SearchScope.EVERYWHERE, everywhere.scope)
        assertEquals(false, everywhere.nothingNearby)
        assertEquals(listOf(false), geocoder.searchCalls.map { it.bounded })
        assertEquals(area, geocoder.searchCalls.single().focusArea, "the visible map still ranks the results")
    }

    @Test
    fun `history is not recorded when disabled`() = runTest(main.dispatcher) {
        settings.update { it.copy(saveSearchHistory = false) }
        geocoder.searchResults = Outcome.Success(listOf(testPlace("osm:N1", "A", 37.5, 127.0)))
        val vm = createVm()
        vm.onQueryChange("аптека")
        vm.submit(null)
        advanceUntilIdle()
        vm.onPlaceChosen(testPlace("osm:N1", "A", 37.5, 127.0), "Точка")
        advanceUntilIdle()
        assertTrue(history.searches.value.isEmpty())
        assertEquals(false, vm.state.value.saveHistory)
    }

    @Test
    fun `empty, error and too-short queries are distinct states`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.onQueryChange("x")
        vm.submit(null)
        assertEquals(SearchResults.Error(AppError.InvalidInput("query-too-short")), vm.state.value.results)
        vm.onQueryChange("ничего")
        vm.submit(null)
        advanceUntilIdle()
        assertIs<SearchResults.Empty>(vm.state.value.results)
        geocoder.searchResults = Outcome.Failure(AppError.RateLimited(2))
        vm.onQueryChange("кафе")
        vm.submit(null)
        advanceUntilIdle()
        assertEquals(SearchResults.Error(AppError.RateLimited(2)), vm.state.value.results)
    }

    @Test
    fun `typed coordinates jump locally without a request`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.eventFlow.test {
            vm.onQueryChange("37.5665, 126.978")
            vm.submit(null)
            assertEquals(SearchEvent.ShowCoordinates(GeoPoint(37.5665, 126.978), "37.5665, 126.978"), awaitItem())
        }
        assertTrue(geocoder.searchCalls.isEmpty())
    }

    @Test
    fun `history entries can be removed individually and cleared`() = runTest(main.dispatcher) {
        history.addSearch("первый", null)
        history.addSearch("второй", null)
        val vm = createVm()
        vm.deleteHistoryEntry(history.searches.value.first().id)
        advanceUntilIdle()
        assertEquals(listOf("второй"), history.searches.value.map { it.query })
        vm.clearHistory()
        advanceUntilIdle()
        assertTrue(history.searches.value.isEmpty())
    }

    @Test
    fun `a search link waits for the map area instead of searching the whole world`() = runTest(main.dispatcher) {
        // Emulator QA: «rusmap://search?q=аптека» starting RusMap in Seoul listed pharmacies in Yalta and Chuvashia: the
        // link ran before the map had reported its area, and a search without one is worldwide.
        geocoder.boundedSearchResults = Outcome.Success(listOf(testPlace("osm:N1", "소아제일약국", 37.555, 126.972)))
        val vm = createVm()
        val mapArea = kotlinx.coroutines.CompletableDeferred<BoundingBox>()
        vm.runQueryWhenReady("аптека", { mapArea.await() }) { GeoPoint(37.5547, 126.9707) }
        advanceUntilIdle()
        assertEquals("аптека", vm.state.value.query, "the text shows at once")
        assertTrue(geocoder.searchCalls.isEmpty(), "no worldwide search while the map is being laid out")

        mapArea.complete(area)
        advanceUntilIdle()
        val request = geocoder.searchCalls.single()
        assertEquals(PlaceSearchUseCase.nearbyArea(area), request.focusArea)
        assertTrue(request.bounded)
        assertEquals(SearchScope.NEARBY, assertIs<SearchResults.Success>(vm.state.value.results).scope)

        // Text the user typed meanwhile wins, and their own search replaces the waiting one.
        val later = kotlinx.coroutines.CompletableDeferred<BoundingBox>()
        vm.runQueryWhenReady("кафе", { later.await() }) { null }
        vm.onQueryChange("банк")
        later.complete(area)
        advanceUntilIdle()
        assertEquals(1, geocoder.searchCalls.size, "the link's «кафе» is not searched over «банк»")
        val third = kotlinx.coroutines.CompletableDeferred<BoundingBox>()
        vm.runQueryWhenReady("кафе", { third.await() }) { null }
        vm.submit(area)
        third.complete(area)
        advanceUntilIdle()
        assertEquals(2, geocoder.searchCalls.size, "one search: the user's")
    }

    @Test
    fun `editing the text after a search drops results for the old words`() = runTest(main.dispatcher) {
        // Emulator QA (qa5h2): after «аптека», editing the text kept the pharmacies on screen as if they answered the new
        // words, and «Искать везде» under them then searched the edited text.
        geocoder.boundedSearchResults = Outcome.Success(listOf(testPlace("osm:N1", "소아제일약국", 37.555, 126.972)))
        val vm = createVm()
        vm.onQueryChange("аптека")
        vm.submit(area)
        advanceUntilIdle()
        assertIs<SearchResults.Success>(vm.state.value.results)
        vm.onQueryChange("аптека ")
        assertIs<SearchResults.Success>(vm.state.value.results, "the same words: the results stay")
        vm.onQueryChange("аптека круглосуточная")
        assertEquals(SearchResults.Idle, vm.state.value.results, "other words: suggestions for them, not the old results")
        vm.onQueryChange("аптека")
        assertEquals(SearchResults.Idle, vm.state.value.results, "a new search is needed")

        // A search still running for the old words is dropped as well.
        vm.onQueryChange("банк")
        vm.submit(area)
        assertEquals(SearchResults.Loading, vm.state.value.results)
        vm.onQueryChange("банкомат")
        advanceUntilIdle()
        assertEquals(SearchResults.Idle, vm.state.value.results)
        assertEquals(listOf("аптека"), geocoder.searchCalls.map { it.query }, "«банк» was never sent")
    }
}

