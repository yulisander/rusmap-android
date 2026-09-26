package com.alex.rusmap.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.provider.SuggestRequest
import com.alex.rusmap.core.domain.repository.FavoritesRepository
import com.alex.rusmap.core.domain.repository.HistoryRepository
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.repository.ShortcutsRepository
import com.alex.rusmap.core.domain.search.CoordinateParser
import com.alex.rusmap.core.domain.search.LocalSuggestion
import com.alex.rusmap.core.domain.search.LocalSuggestionEngine
import com.alex.rusmap.core.domain.search.TextNormalizer
import com.alex.rusmap.core.domain.usecase.PlaceSearchUseCase
import com.alex.rusmap.core.domain.usecase.SearchScope
import com.alex.rusmap.data.providers.ProviderSource
import com.alex.rusmap.ui.common.toSnapshot
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SearchResults {
    data object Idle : SearchResults
    data object Loading : SearchResults
    data class Success(
        val query: String,
        val places: List<Place>,
        val origin: DataOrigin,
        /** [SearchScope.NEARBY]: only around the visible map, the user can widen it with «Искать везде». */
        val scope: SearchScope,
        /** Nothing was found around the map, so these places come from elsewhere. */
        val nothingNearby: Boolean = false,
    ) : SearchResults
    data class Empty(val query: String) : SearchResults
    data class Error(val error: AppError) : SearchResults
}

/** Suggestions from the optional, user-configured autocomplete service (never Nominatim). */
sealed interface RemoteSuggestions {
    /** No autocomplete service configured: typing stays fully local. */
    data object Off : RemoteSuggestions
    data object Idle : RemoteSuggestions
    data object Loading : RemoteSuggestions
    data class Loaded(val places: List<Place>, val provider: ProviderInfo) : RemoteSuggestions
    data class Failed(val error: AppError) : RemoteSuggestions
}

data class SearchUiState(
    val query: String = "",
    val suggestions: List<LocalSuggestion> = emptyList(),
    val remote: RemoteSuggestions = RemoteSuggestions.Off,
    val results: SearchResults = SearchResults.Idle,
    val saveHistory: Boolean = true,
)

sealed interface SearchEvent {
    data class ShowCoordinates(val point: GeoPoint, val label: String) : SearchEvent
}

/** Localised labels needed to rank suggestions (resolved from resources by the factory). */
data class SuggestionLabels(val categoryTitle: (PoiCategory) -> String, val shortcutTitle: (ShortcutKind) -> String)

/**
 * Search box logic. While typing, local sources are consulted (debounced, no network): history, favourites, Home/Work,
 * categories and typed coordinates. The geocoder (Nominatim) is called on submit only, as its usage policy requires,
 * around the visible map first ([PlaceSearchUseCase]). If — and only if — the user configured a separate autocomplete
 * service, typed text (≥ 3 characters, after a pause) is also sent to that service; its answers are shown as a
 * separate, attributed section.
 */
@OptIn(FlowPreview::class)
class SearchViewModel(
    private val historyRepository: HistoryRepository,
    favoritesRepository: FavoritesRepository,
    shortcutsRepository: ShortcutsRepository,
    private val settingsRepository: SettingsRepository,
    private val providerSource: ProviderSource,
    private val labels: SuggestionLabels,
) : ViewModel() {

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private val query = MutableStateFlow("")
    private val near = MutableStateFlow<GeoPoint?>(null)
    private val engine = LocalSuggestionEngine()
    private val placeSearch = PlaceSearchUseCase { providerSource.current().geocoder }
    private val events = Channel<SearchEvent>(Channel.BUFFERED)
    val eventFlow: Flow<SearchEvent> = events.receiveAsFlow()
    private var searchJob: Job? = null
    private var linkJob: Job? = null

    /** The words the shown (or running) remote search is for. */
    private var searchedQuery: String? = null

    init {
        viewModelScope.launch {
            combine(
                query.debounce(SUGGESTION_DEBOUNCE_MS),
                historyRepository.observeSearchHistory(HISTORY_FOR_SUGGESTIONS),
                favoritesRepository.observeFavorites(),
                shortcutsRepository.observeShortcuts(),
            ) { q, history, favorites, shortcuts ->
                engine.suggest(q, history, favorites, shortcuts, labels.categoryTitle) { shortcut: Shortcut ->
                    labels.shortcutTitle(shortcut.kind)
                }
            }.collect { suggestions -> _state.update { it.copy(suggestions = suggestions) } }
        }
        viewModelScope.launch {
            settingsRepository.settings.collect { s -> _state.update { it.copy(saveHistory = s.saveSearchHistory) } }
        }
        viewModelScope.launch {
            combine(
                query.debounce(AUTOCOMPLETE_DEBOUNCE_MS),
                providerSource.providers.map { it.autocomplete }.distinctUntilChanged(),
            ) { q, provider -> q to provider }
                .distinctUntilChanged()
                .collectLatest { (q, provider) -> refreshRemote(q, provider) }
        }
    }

    private suspend fun refreshRemote(q: String, provider: com.alex.rusmap.core.domain.provider.AutocompleteProvider?) {
        if (provider == null) {
            _state.update { it.copy(remote = RemoteSuggestions.Off) }
            return
        }
        val text = TextNormalizer.sanitizeQuery(q)
        if (text.length < AUTOCOMPLETE_MIN_LENGTH || CoordinateParser.parse(text) != null) {
            _state.update { it.copy(remote = RemoteSuggestions.Idle) }
            return
        }
        _state.update { it.copy(remote = RemoteSuggestions.Loading) }
        val remote = when (val result = provider.suggest(SuggestRequest(text, near.value))) {
            is Outcome.Success -> RemoteSuggestions.Loaded(result.value, provider.info)
            is Outcome.Failure -> RemoteSuggestions.Failed(result.error)
        }
        _state.update { it.copy(remote = remote) }
    }

    /** Where suggestions should be ranked (the map centre); only sent (rounded) to a configured autocomplete service. */
    fun setNear(point: GeoPoint?) {
        near.value = point
    }

    fun onQueryChange(text: String) {
        val limited = text.take(TextNormalizer.MAX_QUERY_LENGTH)
        query.value = limited
        // Results for other words (or a search for them still running) give way to the suggestions for the new text:
        // they would be read as the answer to it, and «Искать везде» would search the new words.
        val otherWords = TextNormalizer.sanitizeQuery(limited) != searchedQuery
        if (otherWords) {
            searchJob?.cancel()
            searchedQuery = null
        }
        _state.update {
            it.copy(query = limited, results = if (limited.isBlank() || otherWords) SearchResults.Idle else it.results)
        }
    }

    /**
     * Remote search, triggered only by an explicit user action (IME "search" / «Найти» / «Искать везде»): around
     * [focusArea] (the visible map) first, or anywhere when [everywhere] is set. Nearby places are listed from
     * [reference] (where distances are shown from) when it lies in that area.
     */
    fun submit(focusArea: BoundingBox?, everywhere: Boolean = false, reference: GeoPoint? = null) {
        linkJob?.cancel() // The user's own search replaces one a link is still waiting to run.
        search(focusArea, everywhere, reference)
    }

    private fun search(focusArea: BoundingBox?, everywhere: Boolean = false, reference: GeoPoint? = null) {
        val q = TextNormalizer.sanitizeQuery(_state.value.query)
        if (q.length < MIN_QUERY_LENGTH) {
            _state.update { it.copy(results = SearchResults.Error(AppError.InvalidInput("query-too-short"))) }
            return
        }
        CoordinateParser.parse(q)?.let { point ->
            events.trySend(SearchEvent.ShowCoordinates(point, q))
            return
        }
        searchJob?.cancel()
        searchedQuery = q
        _state.update { it.copy(results = SearchResults.Loading) }
        searchJob = viewModelScope.launch {
            val result = placeSearch(q, focusArea, everywhere, reference)
            val results = when (result) {
                is Outcome.Success -> {
                    val found = result.value
                    if (found.places.isEmpty()) {
                        SearchResults.Empty(q)
                    } else {
                        SearchResults.Success(q, found.places, result.origin, found.scope, found.nothingNearby)
                    }
                }
                is Outcome.Failure -> SearchResults.Error(result.error)
            }
            _state.update { it.copy(results = results) }
            if (result is Outcome.Success && historyEnabled()) historyRepository.addSearch(q, null)
        }
    }

    /** A result was opened: remember it (with a snapshot so history works offline). */
    fun onPlaceChosen(place: Place, fallbackTitle: String) {
        viewModelScope.launch {
            if (!historyEnabled()) return@launch
            val snapshot = place.toSnapshot(fallbackTitle)
            historyRepository.addSearch(snapshot.title, snapshot)
        }
    }

    /** Re-runs a query taken from history or a link. */
    fun runQuery(text: String, focusArea: BoundingBox?, reference: GeoPoint? = null) {
        onQueryChange(text)
        submit(focusArea, reference = reference)
    }

    /**
     * Runs a query from a link once [area] is known: a link that starts RusMap arrives before the map is laid out, and a
     * search without an area is worldwide. The text shows at once; if the user changes it meanwhile, theirs wins.
     */
    fun runQueryWhenReady(text: String, area: suspend () -> BoundingBox, reference: () -> GeoPoint?) {
        onQueryChange(text)
        val typed = _state.value.query
        linkJob?.cancel()
        linkJob = viewModelScope.launch {
            val focusArea = area()
            if (_state.value.query == typed) search(focusArea, reference = reference())
        }
    }

    fun deleteHistoryEntry(id: Long) {
        viewModelScope.launch { historyRepository.deleteSearch(id) }
    }

    fun clearHistory() {
        viewModelScope.launch { historyRepository.clearSearchHistory() }
    }

    fun reset() {
        linkJob?.cancel()
        searchJob?.cancel()
        searchedQuery = null
        query.value = ""
        _state.update { it.copy(query = "", results = SearchResults.Idle) }
    }

    private suspend fun historyEnabled(): Boolean = settingsRepository.settings.first().saveSearchHistory

    companion object {
        const val SUGGESTION_DEBOUNCE_MS = 250L
        const val AUTOCOMPLETE_DEBOUNCE_MS = 450L
        const val AUTOCOMPLETE_MIN_LENGTH = 3
        const val MIN_QUERY_LENGTH = 2
        private const val HISTORY_FOR_SUGGESTIONS = 50
    }
}
