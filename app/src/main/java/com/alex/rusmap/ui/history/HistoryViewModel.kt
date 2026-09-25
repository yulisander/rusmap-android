package com.alex.rusmap.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.repository.HistoryRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HistoryUiState(
    val searches: List<SearchHistoryEntry> = emptyList(),
    val routes: List<RouteHistoryEntry> = emptyList(),
    val loaded: Boolean = false,
)

/** Search and route history: every entry is removable, each list can be cleared. */
class HistoryViewModel(private val historyRepository: HistoryRepository) : ViewModel() {
    val state: StateFlow<HistoryUiState> = combine(
        historyRepository.observeSearchHistory(HistoryRepository.MAX_STORED_ENTRIES),
        historyRepository.observeRouteHistory(HistoryRepository.MAX_STORED_ENTRIES),
    ) { searches, routes -> HistoryUiState(searches, routes, loaded = true) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUiState())

    fun deleteSearch(id: Long) {
        viewModelScope.launch { historyRepository.deleteSearch(id) }
    }

    fun deleteRoute(id: Long) {
        viewModelScope.launch { historyRepository.deleteRoute(id) }
    }

    fun clearSearches() {
        viewModelScope.launch { historyRepository.clearSearchHistory() }
    }

    fun clearRoutes() {
        viewModelScope.launch { historyRepository.clearRouteHistory() }
    }
}
