package com.alex.rusmap.core.domain.search

import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut

/** A suggestion computed entirely on the device (no keystroke requests to public geocoders). */
sealed interface LocalSuggestion {
    val title: String

    data class Coordinates(val point: GeoPoint, override val title: String) : LocalSuggestion
    data class Category(val category: PoiCategory, override val title: String) : LocalSuggestion
    data class ShortcutPlace(val shortcut: Shortcut, override val title: String) : LocalSuggestion
    data class Favorite(val favorite: FavoritePlace, override val title: String) : LocalSuggestion
    data class History(val entry: SearchHistoryEntry, override val title: String) : LocalSuggestion
}

/**
 * Ranks local sources for the text typed so far. Remote search only happens when the user submits
 * the query (Nominatim policy forbids client-side autocomplete).
 */
class LocalSuggestionEngine(private val maxResults: Int = 8) {

    fun suggest(
        rawQuery: String,
        history: List<SearchHistoryEntry>,
        favorites: List<FavoritePlace>,
        shortcuts: List<Shortcut>,
        categoryTitle: (PoiCategory) -> String,
        shortcutTitle: (Shortcut) -> String,
    ): List<LocalSuggestion> {
        val query = TextNormalizer.normalize(rawQuery)
        if (query.isEmpty()) {
            // Empty box: recent searches first, like a "recent" list.
            return history.sortedByDescending { it.createdAt }
                .distinctBy { TextNormalizer.normalize(it.place?.title ?: it.query) }
                .take(maxResults)
                .map { LocalSuggestion.History(it, it.place?.title ?: it.query) }
        }

        val scored = mutableListOf<Pair<Int, LocalSuggestion>>()
        CoordinateParser.parse(rawQuery)?.let { point ->
            scored += 1000 to LocalSuggestion.Coordinates(point, rawQuery.trim())
        }
        for (shortcut in shortcuts) {
            val title = shortcutTitle(shortcut)
            score(query, listOf(title, shortcut.title, shortcut.address.orEmpty()))?.let {
                scored += (it + 300) to LocalSuggestion.ShortcutPlace(shortcut, title)
            }
        }
        for (category in PoiCategory.entries) {
            val title = categoryTitle(category)
            score(query, listOf(title) + category.russianKeywords)?.let {
                scored += (it + 200) to LocalSuggestion.Category(category, title)
            }
        }
        for (favorite in favorites) {
            score(query, listOf(favorite.title, favorite.note, favorite.address.orEmpty()))?.let {
                scored += (it + 100) to LocalSuggestion.Favorite(favorite, favorite.title)
            }
        }
        history.sortedByDescending { it.createdAt }
            .distinctBy { TextNormalizer.normalize(it.place?.title ?: it.query) }
            .forEach { entry ->
                val title = entry.place?.title ?: entry.query
                score(query, listOf(entry.query, title, entry.place?.address.orEmpty()))?.let {
                    scored += it to LocalSuggestion.History(entry, title)
                }
            }
        return scored.sortedByDescending { it.first }.map { it.second }.take(maxResults)
    }

    /** Higher is better; null means no match. Prefix of the text > prefix of a word > substring. */
    internal fun score(query: String, candidates: List<String>): Int? {
        var best: Int? = null
        for (candidate in candidates) {
            val text = TextNormalizer.normalize(candidate)
            if (text.isEmpty()) continue
            val s = when {
                text == query -> 90
                text.startsWith(query) -> 80
                text.split(' ', '-', ',', '«', '»', '(', ')').any { it.startsWith(query) } -> 60
                query.length >= 3 && text.contains(query) -> 40
                else -> null
            }
            if (s != null && (best == null || s > best)) best = s
        }
        return best
    }
}
