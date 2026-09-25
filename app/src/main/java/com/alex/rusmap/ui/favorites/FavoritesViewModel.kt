package com.alex.rusmap.ui.favorites

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.repository.FavoritesRepository
import com.alex.rusmap.core.domain.repository.ShortcutsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface GroupFilter {
    data object All : GroupFilter
    data object Ungrouped : GroupFilter
    data class Group(val id: Long) : GroupFilter
}

data class FavoritesUiState(
    val groups: List<FavoriteGroup> = emptyList(),
    val favorites: List<FavoritePlace> = emptyList(),
    val totalCount: Int = 0,
    val filter: GroupFilter = GroupFilter.All,
    val shortcuts: Map<ShortcutKind, Shortcut> = emptyMap(),
    val lastDeleted: FavoritePlace? = null,
    val loaded: Boolean = false,
)

/** Favourites organised into named groups with colours/icons and notes, plus Home/Work shortcuts. */
class FavoritesViewModel(
    private val favoritesRepository: FavoritesRepository,
    private val shortcutsRepository: ShortcutsRepository,
) : ViewModel() {
    private val filter = MutableStateFlow<GroupFilter>(GroupFilter.All)
    private val lastDeleted = MutableStateFlow<FavoritePlace?>(null)

    val state: StateFlow<FavoritesUiState> = combine(
        favoritesRepository.observeGroups(),
        favoritesRepository.observeFavorites(),
        shortcutsRepository.observeShortcuts(),
        filter,
        lastDeleted,
    ) { groups, favorites, shortcuts, f, deleted ->
        val effectiveFilter = if (f is GroupFilter.Group && groups.none { it.id == f.id }) GroupFilter.All else f
        FavoritesUiState(
            groups = groups,
            favorites = favorites.filter { fav ->
                when (effectiveFilter) {
                    GroupFilter.All -> true
                    GroupFilter.Ungrouped -> fav.groupId == null
                    is GroupFilter.Group -> fav.groupId == effectiveFilter.id
                }
            },
            totalCount = favorites.size,
            filter = effectiveFilter,
            shortcuts = shortcuts.associateBy { it.kind },
            lastDeleted = deleted,
            loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FavoritesUiState())

    fun selectFilter(value: GroupFilter) {
        filter.value = value
    }

    fun createGroup(name: String, color: GroupColor, icon: GroupIcon) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val id = favoritesRepository.createGroup(name, color, icon)
            filter.value = GroupFilter.Group(id)
        }
    }

    fun updateGroup(group: FavoriteGroup) {
        if (group.name.isBlank()) return
        viewModelScope.launch { favoritesRepository.updateGroup(group) }
    }

    fun deleteGroup(group: FavoriteGroup) {
        viewModelScope.launch {
            favoritesRepository.deleteGroup(group.id, moveFavoritesTo = null)
            filter.value = GroupFilter.All
        }
    }

    fun updateFavorite(favorite: FavoritePlace) {
        if (favorite.title.isBlank()) return
        viewModelScope.launch { favoritesRepository.saveFavorite(favorite) }
    }

    fun deleteFavorite(favorite: FavoritePlace) {
        viewModelScope.launch {
            favoritesRepository.deleteFavorite(favorite.id)
            lastDeleted.value = favorite
        }
    }

    /** Restores the last deleted place (as a new row). */
    fun undoDelete() {
        val deleted = lastDeleted.value ?: return
        lastDeleted.value = null
        viewModelScope.launch { favoritesRepository.saveFavorite(deleted.copy(id = 0)) }
    }

    fun onUndoWindowClosed() {
        lastDeleted.value = null
    }

    fun clearShortcut(kind: ShortcutKind) {
        viewModelScope.launch { shortcutsRepository.clearShortcut(kind) }
    }
}
