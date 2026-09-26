package com.alex.rusmap.ui.transit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.model.AlertSeverity
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.ui.common.ConfirmDialog
import com.alex.rusmap.ui.common.DemoBadge
import com.alex.rusmap.ui.common.DemoBanner
import com.alex.rusmap.ui.common.ErrorBlock
import com.alex.rusmap.ui.common.LoadingRow
import com.alex.rusmap.ui.common.ProviderRequiredCard
import com.alex.rusmap.ui.common.SectionHeader
import com.alex.rusmap.ui.common.formatClock
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.common.formatDuration
import com.alex.rusmap.ui.common.icon

@Composable
fun TransitScreen(state: TransitUiState, units: UnitSystem, nowMillis: Long, onRefresh: () -> Unit, onEnableDemo: () -> Unit) {
    // A fixed key: rotating a phone moves this screen between the full screen and the side pane (another position).
    var confirmDemo by rememberSaveable(key = "transit.confirmDemo") { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.transit_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (state.availability != FeatureAvailability.ProviderRequired) {
                    IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.transit_refresh)) }
                }
            }
        }
        when (state.availability) {
            FeatureAvailability.ProviderRequired -> item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ProviderRequiredCard(
                        text = stringResource(R.string.transit_provider_required_text),
                        details = stringResource(R.string.transit_what_needed) + ":\n" + stringResource(R.string.transit_needed_list),
                        onEnableDemo = { confirmDemo = true },
                    )
                }
            }
            else -> {
                item { DemoBanner(Modifier.padding(horizontal = 16.dp)) }
                item { SectionHeader(stringResource(R.string.transit_nearby_stops)) }
                when {
                    state.loading -> item { LoadingRow(stringResource(R.string.search_loading)) }
                    state.error != null -> item { ErrorBlock(state.error, onRetry = onRefresh) }
                    state.stops.isEmpty() -> item { Text(stringResource(R.string.transit_no_stops), modifier = Modifier.padding(16.dp)) }
                    else -> items(state.stops, key = { it.stop.id }) { stop -> StopCard(stop, units, nowMillis) }
                }
                if (state.alerts.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.transit_alerts)) }
                    items(state.alerts, key = { it.id }) { alert ->
                        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                            Row(Modifier.padding(12.dp)) {
                                Icon(
                                    if (alert.severity == AlertSeverity.INFO) Icons.Filled.Info else Icons.Filled.WarningAmber,
                                    contentDescription = null,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(alert.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                        DemoBadge()
                                    }
                                    Text(alert.description, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                item {
                    Text(stringResource(R.string.transit_route_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
    if (confirmDemo) {
        ConfirmDialog(
            title = stringResource(R.string.demo_enable_confirm_title),
            text = stringResource(R.string.demo_enable_confirm_text),
            confirmLabel = stringResource(R.string.demo_enable),
            onConfirm = onEnableDemo,
            onDismiss = { confirmDemo = false },
        )
    }
}

@Composable
private fun StopCard(stop: StopWithArrivals, units: UnitSystem, nowMillis: Long) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stop.stop.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.transit_distance, formatDistance(stop.distanceMeters, units)), style = MaterialTheme.typography.bodySmall)
                }
                DemoBadge()
            }
            Text(stringResource(R.string.transit_arrivals), style = MaterialTheme.typography.labelMedium)
            stop.arrivals.forEach { arrival ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = Color(arrival.line.color), shape = MaterialTheme.shapes.small) {
                        Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(arrival.line.vehicle.icon(), contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(arrival.line.shortName, color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(arrival.headsign, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    val seconds = (arrival.arrivesAt.toEpochMilli() - nowMillis) / 1000.0
                    Text(
                        stringResource(R.string.transit_arrival_in, formatDuration(seconds)) + " · " + formatClock(arrival.arrivesAt),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}
