package com.alex.rusmap.ui.signals

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.ui.map.StaticSignalTap

/** What the map's chip says for [status]; null when it says nothing ([StaticLayerStatus.Hidden]). */
fun staticStatusText(resources: Resources, status: StaticLayerStatus): String? = when (status) {
    StaticLayerStatus.Hidden -> null
    StaticLayerStatus.Off -> resources.getString(R.string.signals_chip_off)
    StaticLayerStatus.ZoomIn -> resources.getString(R.string.signals_chip_zoom_in)
    StaticLayerStatus.Loading -> resources.getString(R.string.signals_chip_loading)
    is StaticLayerStatus.Shown -> resources.getQuantityString(R.plurals.signals_chip_count, status.count, status.count)
        .let { if (status.cached) resources.getString(R.string.signals_chip_cached, it) else it }
    is StaticLayerStatus.NoneMapped -> resources.getString(R.string.signals_chip_none)
        .let { if (status.cached) resources.getString(R.string.signals_chip_cached, it) else it }
    is StaticLayerStatus.Failed -> resources.getString(
        when (status.error) {
            AppError.Network -> R.string.signals_chip_failed_offline
            AppError.Timeout, is AppError.RateLimited -> R.string.signals_chip_failed_busy
            AppError.Parse -> R.string.signals_chip_failed_data
            else -> R.string.signals_chip_failed_server
        },
    ).let { if (status.retrying) resources.getString(R.string.signals_chip_retrying, it) else it }
}

/**
 * The state of the OpenStreetMap traffic-light layer on the map, in a compact chip beside the scale bar: switched off
 * (with «Включить» — the user's choice is kept until then), too far out («Показать»), loading, how many lights the map
 * shows (from saved tiles, if so), none mapped here, or failed («Повторить»). The chip itself opens the traffic-light
 * settings with the legend and what the last request did. Nothing when the map is far out.
 */
@Composable
fun SignalLayerStatusChip(
    status: StaticLayerStatus,
    onEnable: () -> Unit,
    onZoomIn: () -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text = staticStatusText(LocalResources.current, status) ?: return
    val action: Pair<String, () -> Unit>? = when (status) {
        StaticLayerStatus.Off -> stringResource(R.string.signals_chip_enable) to onEnable
        StaticLayerStatus.ZoomIn -> stringResource(R.string.signals_chip_zoom_action) to onZoomIn
        is StaticLayerStatus.Failed -> stringResource(R.string.action_retry) to onRetry
        else -> null
    }
    val openLabel = stringResource(R.string.signals_chip_open)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 3.dp,
        modifier = modifier,
    ) {
        Row(
            Modifier
                .clickable(onClickLabel = openLabel, role = Role.Button, onClick = onOpenSettings)
                .heightIn(min = 40.dp)
                .padding(start = 8.dp, end = if (action == null) 12.dp else 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (status == StaticLayerStatus.Loading) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            } else {
                StaticSignalIcon(scale = 0.5f)
            }
            Spacer(Modifier.width(6.dp))
            // The words wrap (three lines at most: a narrow phone with a large font); the action keeps its whole width.
            // The weight needs a bounded width: the chip is always given a maximum.
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            action?.let { (label, onClick) ->
                TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp)) { Text(label, maxLines = 1, softWrap = false) }
            }
        }
    }
}

/**
 * What a tapped OpenStreetMap light is: a traffic light or a signalised pedestrian crossing (or several of them, drawn as
 * one until the map is zoomed in), mapped in OpenStreetMap — its position only; its colour and seconds are not known.
 * One light links to its OpenStreetMap node, where anyone can check what is mapped.
 */
@Composable
fun StaticSignalCard(
    tap: StaticSignalTap,
    onClose: () -> Unit,
    onZoom: () -> Unit,
    onOpenOsm: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val crossing = tap.kind == StaticSignalKind.CROSSING
    val title = when {
        tap.count > 1 && crossing -> stringResource(R.string.signal_card_crossing_cluster_title, tap.count)
        tap.count > 1 -> stringResource(R.string.signal_card_cluster_title, tap.count)
        crossing -> stringResource(R.string.signal_card_crossing_title)
        else -> stringResource(R.string.signal_card_vehicle_title)
    }
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        shadowElevation = 8.dp,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                StaticSignalIcon(kind = if (crossing) TrafficLightGlyph.Kind.CROSSING else TrafficLightGlyph.Kind.VEHICLE)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(
                        stringResource(if (tap.count > 1) R.string.signal_card_cluster_source else R.string.signal_card_source),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close)) }
            }
            Text(stringResource(R.string.signal_card_unknown), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (tap.count > 1) TextButton(onClick = onZoom) { Text(stringResource(R.string.signal_card_zoom)) }
                tap.osmNodeId?.let { node -> TextButton(onClick = { onOpenOsm(node) }) { Text(stringResource(R.string.signal_card_open_osm)) } }
            }
            Text(
                stringResource(R.string.signal_card_attribution),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
