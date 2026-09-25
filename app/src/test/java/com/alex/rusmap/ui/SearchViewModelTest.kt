package com.alex.rusmap.ui

import app.cash.turbine.test
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.search.LocalSuggestion
import com.alex.rusmap.core.domain.testing.FakeFavoritesRepository
import com.alex.rusmap.core.domain.testing.FakeGeocoder
import com.alex.rusmap.core.domain.testing.FakeHistoryRepository
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.core.domain.testing.FakeShortcutsRepository
import com.alex.rusmap.core.domain.testing.testPlace
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.testing.testProviders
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
    fun `submit searches once with the visible area and records history`() = runTest(main.dispatcher) {
        geocoder.searchResults = Outcome.Success(listOf(testPlace("osm:N1", "서울역", 37.55, 126.97)))
        val vm = createVm()
        vm.onQueryChange(" Сеульский вокзал ")
        vm.submit(area)
        assertEquals(SearchResults.Loading, vm.state.value.results)
        advanceUntilIdle()
        val success = assertIs<SearchResults.Success>(vm.state.value.results)
        assertEquals("Сеульский вокзал", success.query)
        val request = geocoder.searchCalls.single()
        assertEquals("Сеульский вокзал", request.query)
        assertEquals(area, request.focusArea)
        assertEquals("Сеульский вокзал", history.searches.value.single().query)

        vm.onPlaceChosen(success.places.single(), "Точка на карте")
        advanceUntilIdle()
        assertEquals("osm:N1", history.searches.value.first { it.place != null }.place?.placeId)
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
}
