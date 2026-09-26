package com.alex.rusmap.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.ui.common.ConfirmDialog
import com.alex.rusmap.ui.common.EmptyState
import com.alex.rusmap.ui.common.formatDateTime
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.common.formatDuration
import com.alex.rusmap.ui.common.icon
import com.alex.rusmap.ui.common.modeLabel

@Composable
fun HistoryScreen(
    state: HistoryUiState,
    units: UnitSystem,
    vm: HistoryViewModel,
    onOpenSearch: (SearchHistoryEntry) -> Unit,
    onOpenRoute: (RouteHistoryEntry) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    // A list and keys per tab: search and route ids overlap, so one shared list kept a search entry's position after
    // switching and opened the routes scrolled past the newest ones.
    val searchList = rememberLazyListState()
    val routeList = rememberLazyListState()
    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.history_tab_search)) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.history_tab_routes)) })
        }
        val empty = if (tab == 0) state.searches.isEmpty() else state.routes.isEmpty()
        if (!empty) {
            TextButton(onClick = { confirmClear = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(stringResource(R.string.history_clear_all))
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = if (tab == 0) searchList else routeList, contentPadding = PaddingValues(bottom = 24.dp)) {
            if (state.loaded && empty) {
                item {
                    EmptyState(
                        Icons.Filled.History,
                        stringResource(if (tab == 0) R.string.history_empty_search else R.string.history_empty_routes),
                        "",
                    )
                }
            }
            if (tab == 0) {
                items(state.searches, key = { "search-${it.id}" }) { entry ->
                    HistoryRow(
                        icon = { Icon(if (entry.place != null) Icons.Filled.Place else Icons.Filled.History, contentDescription = null) },
                        title = entry.place?.title ?: entry.query,
                        subtitle = listOfNotNull(entry.place?.address, formatDateTime(entry.createdAt)).joinToString(" · "),
                        onClick = { onOpenSearch(entry) },
                        onDelete = { vm.deleteSearch(entry.id) },
                    )
                    HorizontalDivider()
                }
            } else {
                items(state.routes, key = { "route-${it.id}" }) { entry ->
                    HistoryRow(
                        icon = { Icon(entry.mode.icon(), contentDescription = modeLabel(entry.mode)) },
                        title = "${entry.origin.label} → ${entry.destination.label}",
                        // Imported GPX tracks have no travel time (stored as 0): it is left out rather than shown as «0 мин».
                        subtitle = listOfNotNull(
                            entry.durationSeconds.takeIf { it > 0 }?.let { formatDuration(it) },
                            formatDistance(entry.distanceMeters, units),
                            formatDateTime(entry.createdAt),
                        ).joinToString(" · "),
                        onClick = { onOpenRoute(entry) },
                        onDelete = { vm.deleteRoute(entry.id) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.history_clear_all),
            text = stringResource(R.string.history_clear_confirm),
            confirmLabel = stringResource(R.string.action_clear),
            onConfirm = { if (tab == 0) vm.clearSearches() else vm.clearRoutes() },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun HistoryRow(icon: @Composable () -> Unit, title: String, subtitle: String, onClick: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onDelete) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_delete)) }
    }
}
