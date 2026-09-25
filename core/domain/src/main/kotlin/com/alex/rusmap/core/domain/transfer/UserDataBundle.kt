package com.alex.rusmap.core.domain.transfer

import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut

/** Everything a user owns, independent of storage and file format. */
data class UserDataBundle(
    val groups: List<FavoriteGroup>,
    val favorites: List<FavoritePlace>,
    val shortcuts: List<Shortcut>,
    val searchHistory: List<SearchHistoryEntry>,
    val routeHistory: List<RouteHistoryEntry>,
) {
    val isEmpty: Boolean
        get() = groups.isEmpty() && favorites.isEmpty() && shortcuts.isEmpty() &&
            searchHistory.isEmpty() && routeHistory.isEmpty()

    companion object {
        val EMPTY = UserDataBundle(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    }
}

enum class ImportMode {
    /** Keep existing data, add imported items (duplicates by place/coordinates are skipped). */
    MERGE,

    /** Replace all local user data with the file contents. */
    REPLACE,
}

data class ImportSummary(
    val groupsAdded: Int,
    val favoritesAdded: Int,
    val favoritesSkipped: Int,
    val shortcutsSet: Int,
    val searchHistoryAdded: Int,
    val routeHistoryAdded: Int,
)
