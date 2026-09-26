package com.alex.rusmap.ui.search

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PinDrop
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.search.LocalSuggestion
import com.alex.rusmap.core.domain.usecase.SearchScope
import com.alex.rusmap.ui.common.ConfirmDialog
import com.alex.rusmap.ui.common.ErrorBlock
import com.alex.rusmap.ui.common.LoadingRow
import com.alex.rusmap.ui.common.SectionHeader
import com.alex.rusmap.ui.common.errorMessage
import com.alex.rusmap.ui.common.icon
import com.alex.rusmap.ui.map.ResultRow
import com.alex.rusmap.ui.map.RoughLocationNote

/** Why the search screen is open: exploring the map, or choosing a route point. */
sealed interface SearchPurpose {
    data object Explore : SearchPurpose
    data class PickPoint(val target: PickTarget) : SearchPurpose
}

enum class PickTarget { ORIGIN, DESTINATION, VIA }

/** Saves the purpose as a short string: "explore" or "pick:<target>". */
val SearchPurposeSaver: Saver<SearchPurpose?, String> = Saver(
    save = { purpose ->
        when (purpose) {
            null -> null
            SearchPurpose.Explore -> "explore"
            is SearchPurpose.PickPoint -> "pick:${purpose.target.name}"
        }
    },
    restore = { saved ->
        when {
            saved == "explore" -> SearchPurpose.Explore
            saved.startsWith("pick:") ->
                PickTarget.entries.firstOrNull { it.name == saved.removePrefix("pick:") }?.let { SearchPurpose.PickPoint(it) }
            else -> null
        }
    },
)

/** Whether (and why) the search screen is open; kept across rotation, window resizing and process death. */
@Composable
fun rememberSearchPurpose(): MutableState<SearchPurpose?> =
    rememberSaveable(stateSaver = SearchPurposeSaver) { mutableStateOf(null) }

interface SearchActions {
    fun close()
    fun submit()

    /** Repeats the query without limiting it to the area around the map. */
    fun searchEverywhere()
    fun placeChosen(place: Place)
    fun showAllOnMap(places: List<Place>, query: String, origin: DataOrigin)
    fun suggestionChosen(suggestion: LocalSuggestion)
    fun pickMyLocation()
    fun pickOnMap()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchOverlay(
    purpose: SearchPurpose,
    state: SearchUiState,
    reference: GeoPoint,
    units: UnitSystem,
    onQueryChange: (String) -> Unit,
    onDeleteHistory: (Long) -> Unit,
    onClearHistory: () -> Unit,
    actions: SearchActions,
    /** How far off [reference] may be when it is a rough position of the user (distances and order are approximate). */
    referenceUncertaintyMeters: Double? = null,
) {
    BackHandler(onBack = actions::close)
    val rough = referenceUncertaintyMeters != null
    val focusRequester = remember { FocusRequester() }
    // A fixed key: rotating a phone moves the search between the full screen and the side pane (another position).
    var confirmClear by rememberSaveable(key = "search.confirmClear") { mutableStateOf(false) }
    val unnamed = stringResource(R.string.place_unnamed)
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
        ) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = actions::close) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
                val label = when (purpose) {
                    SearchPurpose.Explore -> stringResource(R.string.search_field_label)
                    is SearchPurpose.PickPoint -> stringResource(
                        when (purpose.target) {
                            PickTarget.ORIGIN -> R.string.search_pick_title_origin
                            PickTarget.DESTINATION -> R.string.search_pick_title_destination
                            PickTarget.VIA -> R.string.search_pick_title_via
                        },
                    )
                }
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    // One line: with a large font the wrapped label climbed above the field to the screen edge.
                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { actions.submit() }),
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.search_clear_text))
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = actions::submit, enabled = state.query.isNotBlank()) { Text(stringResource(R.string.search_submit)) }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                if (purpose is SearchPurpose.PickPoint) {
                    item {
                        SuggestionRow(Icons.Filled.MyLocation, stringResource(R.string.search_pick_my_location), null, actions::pickMyLocation)
                        SuggestionRow(Icons.Filled.PinDrop, stringResource(R.string.search_pick_on_map), null, actions::pickOnMap)
                        HorizontalDivider()
                    }
                }
                when (val results = state.results) {
                    SearchResults.Idle -> {
                        val header = if (state.query.isBlank()) R.string.search_recent else R.string.search_suggestions
                        item { SectionHeader(stringResource(header)) }
                        val suggestions = if (purpose is SearchPurpose.PickPoint) {
                            state.suggestions.filterNot { it is LocalSuggestion.Category }
                        } else {
                            state.suggestions
                        }
                        items(suggestions, key = { suggestionKey(it) }) { suggestion ->
                            SuggestionItem(suggestion, onDeleteHistory) { actions.suggestionChosen(suggestion) }
                        }
                        when (val remote = state.remote) {
                            RemoteSuggestions.Loading -> item { LoadingRow(stringResource(R.string.search_remote_loading)) }
                            is RemoteSuggestions.Loaded -> if (remote.places.isNotEmpty()) {
                                item { SectionHeader(stringResource(R.string.search_remote_header, remote.provider.displayName)) }
                                itemsIndexed(remote.places, key = { index, place -> "remote-$index-${place.id}" }) { _, place ->
                                    ResultRow(place, GeoMath.distanceMeters(reference, place.location), units, unnamed, approximate = rough) {
                                        actions.placeChosen(place)
                                    }
                                    HorizontalDivider()
                                }
                                item {
                                    Text(
                                        remote.provider.attribution,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            is RemoteSuggestions.Failed -> item {
                                Text(
                                    stringResource(R.string.search_remote_failed, errorMessage(LocalResources.current, remote.error)),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                )
                            }
                            RemoteSuggestions.Off, RemoteSuggestions.Idle -> Unit
                        }
                        item {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                // With a user-configured autocomplete service typed text does leave the device: say so.
                                val note = if (state.remote == RemoteSuggestions.Off) R.string.search_policy_note else R.string.search_remote_note
                                Text(stringResource(note), style = MaterialTheme.typography.bodySmall)
                                if (!state.saveHistory) {
                                    Text(stringResource(R.string.search_history_disabled), style = MaterialTheme.typography.bodySmall)
                                }
                                if (state.query.isBlank() && suggestions.any { it is LocalSuggestion.History }) {
                                    TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.search_clear_history)) }
                                }
                            }
                        }
                    }
                    SearchResults.Loading -> item { LoadingRow(stringResource(R.string.search_loading)) }
                    is SearchResults.Empty -> item {
                        Text(stringResource(R.string.search_empty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
                    }
                    is SearchResults.Error -> item { ErrorBlock(results.error, onRetry = actions::submit) }
                    is SearchResults.Success -> {
                        item {
                            // Wraps instead of squeezing: with a large font «Показать все на карте» took the row and the
                            // title broke inside its words («Рез/уль/тат/ы…»).
                            FlowRow(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.search_results), style = MaterialTheme.typography.titleSmall)
                                if (purpose == SearchPurpose.Explore) {
                                    TextButton(onClick = { actions.showAllOnMap(results.places, results.query, results.origin) }) {
                                        Icon(Icons.Filled.Map, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.search_show_all_on_map))
                                    }
                                }
                            }
                            if (results.scope == SearchScope.NEARBY) {
                                Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        stringResource(R.string.search_scope_nearby),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = actions::searchEverywhere) {
                                        Icon(Icons.Filled.Public, contentDescription = null)
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.search_everywhere))
                                    }
                                }
                            } else if (results.nothingNearby) {
                                Text(
                                    stringResource(R.string.search_nothing_nearby),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                            if (results.origin == DataOrigin.CACHED) {
                                Text(stringResource(R.string.search_from_cache), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
                            }
                            RoughLocationNote(referenceUncertaintyMeters, units)
                        }
                        items(results.places, key = { it.id }) { place ->
                            ResultRow(place, GeoMath.distanceMeters(reference, place.location), units, unnamed, approximate = rough) {
                                actions.placeChosen(place)
                            }
                            HorizontalDivider()
                        }
                        item {
                            Text(
                                stringResource(R.string.search_attribution),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.search_clear_history),
            text = stringResource(R.string.search_clear_history_confirm),
            confirmLabel = stringResource(R.string.action_clear),
            onConfirm = onClearHistory,
            onDismiss = { confirmClear = false },
        )
    }
}

private fun suggestionKey(s: LocalSuggestion): String = when (s) {
    is LocalSuggestion.Coordinates -> "coord"
    is LocalSuggestion.Category -> "cat-${s.category}"
    is LocalSuggestion.ShortcutPlace -> "sc-${s.shortcut.kind}"
    is LocalSuggestion.Favorite -> "fav-${s.favorite.id}"
    is LocalSuggestion.History -> "hist-${s.entry.id}"
}

@Composable
private fun SuggestionItem(suggestion: LocalSuggestion, onDeleteHistory: (Long) -> Unit, onClick: () -> Unit) {
    when (suggestion) {
        is LocalSuggestion.Coordinates ->
            SuggestionRow(Icons.Filled.Place, stringResource(R.string.search_suggestion_coordinates), suggestion.title, onClick)
        is LocalSuggestion.Category ->
            SuggestionRow(suggestion.category.icon(), suggestion.title, stringResource(R.string.search_suggestion_category), onClick)
        is LocalSuggestion.ShortcutPlace -> SuggestionRow(
            if (suggestion.shortcut.kind == ShortcutKind.HOME) Icons.Filled.Home else Icons.Filled.Work,
            suggestion.title,
            suggestion.shortcut.address ?: stringResource(R.string.search_suggestion_shortcut),
            onClick,
        )
        is LocalSuggestion.Favorite ->
            SuggestionRow(Icons.Filled.Star, suggestion.title, suggestion.favorite.address ?: stringResource(R.string.search_suggestion_favorite), onClick)
        is LocalSuggestion.History -> SuggestionRow(
            if (suggestion.entry.place != null) Icons.Filled.Place else Icons.Filled.History,
            suggestion.title,
            suggestion.entry.place?.address,
            onClick,
            trailing = {
                IconButton(onClick = { onDeleteHistory(suggestion.entry.id) }) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.search_remove_history_item))
                }
            },
        )
    }
}

@Composable
private fun SuggestionRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke()
    }
}
