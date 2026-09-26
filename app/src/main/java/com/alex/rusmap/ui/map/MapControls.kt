package com.alex.rusmap.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.format.DistanceFormatter
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.ui.common.categoryLabel
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.common.icon
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

@Composable
fun SearchBarButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val hint = stringResource(R.string.map_search_hint)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        shadowElevation = 4.dp,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text(hint, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun CategoryChips(selected: PoiCategory?, onSelect: (PoiCategory) -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.categories_description)
    LazyRow(
        modifier = modifier.semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        items(PoiCategory.entries) { category ->
            FilterChip(
                selected = category == selected,
                onClick = { onSelect(category) },
                label = { Text(categoryLabel(category)) },
                leadingIcon = { Icon(category.icon(), contentDescription = null, modifier = Modifier.size(18.dp)) },
                colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = FilterChipDefaults.filterChipElevation(elevation = 2.dp),
            )
        }
    }
}

/** The optional map controls to show; «Моё местоположение» and, while the map is rotated, the compass always are. */
internal data class MapControlSet(val layers: Boolean, val tilt: Boolean, val zoom: Boolean)

/**
 * The controls that fit into [maxHeight]. On a short map (a small phone with the route planner above and the results
 * below) the full column grew over the planner and covered its buttons. Dropped first: 3D, then zoom (pinch still
 * works), then layers.
 */
internal fun mapControlsFitting(maxHeight: Dp, layers: Boolean, compass: Boolean): MapControlSet {
    val candidates = listOf(
        MapControlSet(layers, tilt = true, zoom = true),
        MapControlSet(layers, tilt = false, zoom = true),
        MapControlSet(layers, tilt = false, zoom = false),
        MapControlSet(layers = false, tilt = false, zoom = false),
    )
    return candidates.firstOrNull { it.height(compass) <= maxHeight } ?: candidates.last()
}

private fun MapControlSet.height(compass: Boolean): Dp {
    val small = listOf(layers, tilt, compass, zoom, zoom).count { it }
    return LOCATION_BUTTON_SIZE + (SMALL_BUTTON_SIZE + CONTROL_SPACING) * small
}

/** Icon buttons take their minimum touch target. */
private val SMALL_BUTTON_SIZE = 48.dp
private val LOCATION_BUTTON_SIZE = 56.dp
private val CONTROL_SPACING = 8.dp

/** [maxHeight]: the room the column may take (see [mapControlsFitting]). */
@Composable
fun MapControlColumn(
    bearing: Double,
    tilted: Boolean,
    followMode: FollowMode,
    onLayers: () -> Unit,
    onToggle3d: () -> Unit,
    onResetNorth: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onMyLocation: () -> Unit,
    modifier: Modifier = Modifier,
    showLayers: Boolean = true,
    maxHeight: Dp = Dp.Infinity,
) {
    val rotated = kotlin.math.abs(bearing) > 0.5 && kotlin.math.abs(bearing - 360) > 0.5
    val shown = mapControlsFitting(maxHeight, layers = showLayers, compass = rotated)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(CONTROL_SPACING), horizontalAlignment = Alignment.End) {
        if (shown.layers) {
            FilledTonalIconButton(onClick = onLayers) {
                Icon(Icons.Filled.Layers, contentDescription = stringResource(R.string.map_layers))
            }
        }
        if (shown.tilt) {
            val toggleLabel = stringResource(R.string.map_toggle_3d)
            val modeText = stringResource(if (tilted) R.string.map_mode_2d else R.string.map_mode_3d)
            FilledTonalIconButton(onClick = onToggle3d, modifier = Modifier.semantics { contentDescription = "$toggleLabel: $modeText" }) {
                Text(modeText, fontWeight = FontWeight.Bold)
            }
        }
        if (rotated) {
            FilledTonalIconButton(onClick = onResetNorth) {
                Icon(
                    Icons.Filled.Explore,
                    contentDescription = stringResource(R.string.map_reset_north),
                    modifier = Modifier.rotate(-bearing.toFloat() - 45f),
                )
            }
        }
        if (shown.zoom) {
            FilledTonalIconButton(onClick = onZoomIn) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.map_zoom_in)) }
            FilledTonalIconButton(onClick = onZoomOut) { Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.map_zoom_out)) }
        }
        val followState = when (followMode) {
            FollowMode.NONE -> null
            FollowMode.FOLLOW -> stringResource(R.string.map_follow_on)
            FollowMode.FOLLOW_COMPASS -> stringResource(R.string.map_follow_compass)
        }
        FilledTonalIconButton(
            onClick = onMyLocation,
            modifier = Modifier
                .size(LOCATION_BUTTON_SIZE)
                .semantics { if (followState != null) stateDescription = followState },
        ) {
            Icon(
                when (followMode) {
                    FollowMode.NONE -> Icons.Filled.LocationSearching
                    FollowMode.FOLLOW -> Icons.Filled.MyLocation
                    FollowMode.FOLLOW_COMPASS -> Icons.Filled.Navigation
                },
                contentDescription = stringResource(R.string.map_my_location),
                tint = if (followMode == FollowMode.NONE) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Pure scale-bar math: the longest "nice" distance (1-2-5 steps) that fits into [maxDp]. */
object ScaleBarMath {
    data class Scale(val widthDp: Float, val meters: Double)

    fun compute(metersPerDp: Double, maxDp: Float, units: UnitSystem): Scale? {
        if (!metersPerDp.isFinite() || metersPerDp <= 0) return null
        val maxMeters = metersPerDp * maxDp
        val unitMeters = when (units) {
            UnitSystem.METRIC -> 1.0
            UnitSystem.IMPERIAL -> if (maxMeters < DistanceFormatter.METERS_PER_MILE * 0.2) DistanceFormatter.METERS_PER_FOOT else DistanceFormatter.METERS_PER_MILE
        }
        val maxUnits = maxMeters / unitMeters
        if (maxUnits <= 0) return null
        val magnitude = 10.0.pow(floor(log10(maxUnits)))
        val nice = listOf(5.0, 2.0, 1.0).map { it * magnitude }.first { it <= maxUnits }
        val meters = nice * unitMeters
        return Scale((meters / metersPerDp).toFloat(), meters)
    }
}

@Composable
fun ScaleBar(metersPerDp: Double?, units: UnitSystem, modifier: Modifier = Modifier) {
    val scale = metersPerDp?.let { ScaleBarMath.compute(it, 96f, units) } ?: return
    val label = formatDistance(scale.meters, units)
    val description = stringResource(R.string.map_scale_description, label)
    val lineColor = MaterialTheme.colorScheme.onSurface
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        shape = MaterialTheme.shapes.small,
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 3.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Canvas(Modifier.width(scale.widthDp.dp).height(6.dp)) {
                val y = size.height - 1f
                drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 3f)
                drawLine(lineColor, Offset(1.5f, 0f), Offset(1.5f, y), strokeWidth = 3f)
                drawLine(lineColor, Offset(size.width - 1.5f, 0f), Offset(size.width - 1.5f, y), strokeWidth = 3f)
            }
        }
    }
}

@Composable
fun AttributionLabel(onClick: () -> Unit, modifier: Modifier = Modifier, text: String? = null) {
    val description = stringResource(R.string.map_attribution_description)
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
        shape = MaterialTheme.shapes.small,
        modifier = modifier
            .heightIn(min = 24.dp)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
    ) {
        Text(
            text ?: stringResource(R.string.map_attribution),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun CenterCrosshair(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val description = stringResource(R.string.map_crosshair)
    Canvas(modifier.size(36.dp).semantics { contentDescription = description }) {
        val c = center
        drawCircle(Color.White, radius = 5.dp.toPx(), center = c)
        drawCircle(color, radius = 3.dp.toPx(), center = c)
        val arm = 14.dp.toPx()
        val gap = 7.dp.toPx()
        listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f)).forEach { d ->
            drawLine(color, Offset(c.x + d.x * gap, c.y + d.y * gap), Offset(c.x + d.x * arm, c.y + d.y * arm), strokeWidth = 2.dp.toPx())
        }
    }
}

@Composable
fun FloatingLabel(text: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

@Composable
fun MeasurePanel(state: MeasureState, units: UnitSystem, onUndo: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Surface(shape = MaterialTheme.shapes.large, shadowElevation = 6.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.measure_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onUndo, enabled = state.points.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.measure_undo))
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.measure_finish)) }
            }
            if (state.points.isEmpty()) {
                Text(stringResource(R.string.measure_hint), style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(stringResource(R.string.measure_distance, formatDistance(state.distanceMeters, units)), style = MaterialTheme.typography.bodyLarge)
                state.areaSquareMeters?.let { area ->
                    val text = if (area >= 1_000_000) "%.2f км²".format(com.alex.rusmap.ui.common.RUSSIAN, area / 1_000_000) else "%.0f м²".format(com.alex.rusmap.ui.common.RUSSIAN, area)
                    Text(stringResource(R.string.measure_area, text), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
fun PickOnMapPanel(onConfirm: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Surface(shape = MaterialTheme.shapes.large, shadowElevation = 6.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.map_pick_point_hint), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                Button(onClick = onConfirm, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.map_pick_point_confirm)) }
            }
        }
    }
}

@Composable
fun MapStatusBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.padding(horizontal = 12.dp)) { content() }
}
