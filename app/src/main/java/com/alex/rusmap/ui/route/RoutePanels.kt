package com.alex.rusmap.ui.route

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.geo.PolylineCodec
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.TransitItinerary
import com.alex.rusmap.core.domain.model.TransitVehicle
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.route.RouteSelection
import com.alex.rusmap.ui.common.DemoBadge
import com.alex.rusmap.ui.common.ErrorBlock
import com.alex.rusmap.ui.common.LoadingRow
import com.alex.rusmap.ui.common.ProviderRequiredCard
import com.alex.rusmap.ui.common.formatClock
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.common.formatDuration
import com.alex.rusmap.ui.common.icon
import com.alex.rusmap.ui.common.maneuverIcon
import com.alex.rusmap.ui.common.modeLabel
import com.alex.rusmap.ui.common.OneLineLabel
import com.alex.rusmap.ui.search.PickTarget
import java.time.Instant

interface RoutePlannerActions {
    fun pick(target: PickTarget, viaIndex: Int? = null)
    fun removeVia(index: Int)
    fun swap()
    fun clear()
    fun setMode(mode: TravelMode)
    fun toggleAvoid(avoidance: Avoidance)
}

/** Top card: origin / via / destination, travel modes and capability-aware options. */
@Composable
fun RoutePlannerCard(state: RouteUiState, actions: RoutePlannerActions, modifier: Modifier = Modifier) {
    Surface(shape = MaterialTheme.shapes.extraLarge, shadowElevation = 6.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(top = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PointField(stringResource(R.string.route_origin), state.origin, Color(0xFF2E7D32)) { actions.pick(PickTarget.ORIGIN) }
                    state.via.forEachIndexed { index, waypoint ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                PointField(stringResource(R.string.route_via), waypoint, Color(0xFFEF6C00)) { actions.pick(PickTarget.VIA, index) }
                            }
                            IconButton(onClick = { actions.removeVia(index) }) {
                                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.route_remove_via))
                            }
                        }
                    }
                    PointField(stringResource(R.string.route_destination), state.destination, Color(0xFFC62828)) {
                        actions.pick(PickTarget.DESTINATION)
                    }
                }
                Column {
                    IconButton(onClick = actions::swap, enabled = state.origin != null || state.destination != null) {
                        Icon(Icons.Filled.SwapVert, contentDescription = stringResource(R.string.route_swap))
                    }
                    val maxVia = state.capabilities?.maxViaPoints ?: 0
                    IconButton(onClick = { actions.pick(PickTarget.VIA) }, enabled = state.mode != TravelMode.TRANSIT && state.via.size < maxVia) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.route_add_via))
                    }
                    IconButton(onClick = actions::clear) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = stringResource(R.string.route_clear))
                    }
                }
            }
            PrimaryTabRow(selectedTabIndex = state.mode.ordinal) {
                TravelMode.entries.forEach { mode ->
                    Tab(
                        selected = state.mode == mode,
                        onClick = { actions.setMode(mode) },
                        icon = { Icon(mode.icon(), contentDescription = null) },
                        // Four tabs in a 400 dp side pane or with a large system font: shrink «Велосипед» rather than clip it.
                        text = { OneLineLabel(modeLabel(mode)) },
                    )
                }
            }
            if (state.mode != TravelMode.TRANSIT) AvoidOptions(state, actions)
        }
    }
}

@Composable
private fun PointField(label: String, waypoint: Waypoint?, color: Color, onClick: () -> Unit) {
    val placeholder = stringResource(R.string.route_choose_point)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = "$label: ${waypoint?.label ?: placeholder}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                waypoint?.label ?: placeholder,
                style = MaterialTheme.typography.bodyLarge,
                color = if (waypoint == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AvoidOptions(state: RouteUiState, actions: RoutePlannerActions) {
    val caps = state.capabilities ?: return
    // Cars see every option (unsupported ones disabled, with the reason); walking and cycling only list what the
    // provider can really avoid — disabled toll/motorway chips mean nothing there and cost the map two rows.
    val options = listOf(
        Avoidance.TOLLS to R.string.route_avoid_tolls,
        Avoidance.MOTORWAYS to R.string.route_avoid_motorways,
        Avoidance.FERRIES to R.string.route_avoid_ferries,
    ).filter { (avoidance, _) -> state.mode == TravelMode.CAR || avoidance in caps.supportedAvoidances }
    if (options.isEmpty()) return
    if (options.none { (avoidance, _) -> avoidance in caps.supportedAvoidances }) {
        // Nothing can be avoided (the public OSRM): one honest line instead of three disabled chips, which took the
        // two rows of a phone screen the car route overview needs.
        Text(
            stringResource(R.string.route_avoid_all_unsupported),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        return
    }
    val unsupported = stringResource(R.string.route_option_unsupported)
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (avoidance, label) ->
                val supported = avoidance in caps.supportedAvoidances
                FilterChip(
                    selected = avoidance in state.avoid,
                    onClick = { actions.toggleAvoid(avoidance) },
                    enabled = supported,
                    label = { Text(stringResource(label)) },
                    modifier = Modifier.semantics { if (!supported) stateDescription = unsupported },
                )
            }
        }
    }
}

interface RouteResultActions {
    fun select(index: Int)
    fun fitRoute()
    /** Live GPS guidance (the caller asks for the location permission in context first). */
    fun startNavigation(route: Route)
    /** Simulated preview; never presented as navigation. */
    fun startPreview(route: Route)
    fun share()
    fun retry()
    fun enableDemo()
}

/** Bottom panel: alternatives, steps, transit itineraries or errors. */
@Composable
fun RouteResultPanel(
    state: RouteUiState,
    units: UnitSystem,
    actions: RouteResultActions,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 380.dp,
) {
    Surface(shape = MaterialTheme.shapes.extraLarge, shadowElevation = 8.dp, modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
        ) {
            when (val result = state.result) {
                RouteResult.Idle -> Text(stringResource(R.string.route_hint), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
                RouteResult.Loading -> LoadingRow(stringResource(R.string.route_loading))
                is RouteResult.Error -> if (result.error is com.alex.rusmap.core.domain.error.AppError.ProviderRequired && state.mode == TravelMode.TRANSIT) {
                    ProviderRequiredCard(
                        text = stringResource(R.string.route_transit_provider_required),
                        onEnableDemo = actions::enableDemo,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                } else {
                    ErrorBlock(result.error, onRetry = actions::retry)
                }
                is RouteResult.Routes -> RoutesContent(result, state.farStartMeters, state.farEndMeters, units, actions)
                is RouteResult.Transit -> TransitContent(result, units)
                is RouteResult.SavedOffline -> SavedRouteContent(result, units, actions)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutesContent(
    result: RouteResult.Routes,
    farStartMeters: Double?,
    farEndMeters: Double?,
    units: UnitSystem,
    actions: RouteResultActions,
) {
    var showSteps by rememberSaveable { mutableStateOf(false) }
    val selected = result.selectedRoute
    Text(
        stringResource(R.string.route_alternatives),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics { heading() },
    )
    Column(Modifier.selectableGroup()) {
        result.routes.forEachIndexed { index, route ->
            RouteOptionCard(route, result.routes, index == result.selected, units) { actions.select(index) }
        }
    }
    if (result.origin == DataOrigin.CACHED) {
        Text(stringResource(R.string.search_from_cache), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
    }
    farStartMeters?.let {
        Text(
            stringResource(R.string.route_starts_far, formatDistance(it, units)),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    farEndMeters?.let {
        Text(
            stringResource(R.string.route_ends_far, formatDistance(it, units)),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    FlowRow(
        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Button(onClick = { actions.startNavigation(selected) }) {
            Icon(Icons.Filled.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.route_start_navigation))
        }
        OutlinedButton(onClick = { actions.startPreview(selected) }) {
            Icon(Icons.Filled.PlayCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.route_start_preview))
        }
        OutlinedButton(onClick = actions::share) {
            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_share))
        }
        TextButton(onClick = { showSteps = !showSteps }) {
            Text(stringResource(if (showSteps) R.string.route_hide_steps else R.string.route_show_steps))
        }
    }
    TextButton(onClick = actions::fitRoute, modifier = Modifier.padding(horizontal = 4.dp)) {
        Icon(Icons.Filled.ZoomOutMap, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.route_fit))
    }
    if (showSteps) {
        Text(
            stringResource(R.string.route_steps),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
        )
        selected.steps.forEachIndexed { index, step ->
            // A route that stops short of the destination does not end in it (as guidance says on the way).
            val endsShort = farEndMeters != null && index == selected.steps.lastIndex && step.maneuver.type == ManeuverType.ARRIVE
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(maneuverIcon(step.maneuver.type, step.maneuver.modifier), contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Text(
                    if (endsShort) stringResource(R.string.route_step_end) else step.instruction,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (step.distanceMeters > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(formatDistance(step.distanceMeters, units), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    Text(
        stringResource(R.string.route_limitations) + "\n" + stringResource(R.string.route_provider_attribution),
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteOptionCard(route: Route, all: List<Route>, selected: Boolean, units: UnitSystem, onClick: () -> Unit) {
    val badges = RouteSelection.badges(all, route)
    val selectedLabel = stringResource(R.string.state_selected)
    Card(
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { if (selected) stateDescription = selectedLabel },
    ) {
        Column(Modifier.padding(12.dp)) {
            // Where time, distance and badges do not fit on one line (320 dp, large fonts) the badges move below as a
            // whole instead of breaking «Короче» into «Короч» / «е».
            FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(formatDuration(route.durationSeconds), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Text(formatDistance(route.distanceMeters, units), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.weight(1f))
                if (badges.isNotEmpty()) {
                    Row {
                        badges.forEach { badge ->
                            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                                Text(
                                    stringResource(if (badge == RouteSelection.Badge.FASTEST) R.string.route_fastest else R.string.route_shortest),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                }
            }
            val arrival = Instant.now().plusSeconds(route.durationSeconds.toLong())
            Text(stringResource(R.string.route_arrival, formatClock(arrival)), style = MaterialTheme.typography.bodySmall)
            route.summary?.let { Text(stringResource(R.string.route_via_roads, it), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun TransitContent(result: RouteResult.Transit, units: UnitSystem) {
    if (result.origin == DataOrigin.DEMO) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            DemoBadge()
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.route_transit_demo_notice), style = MaterialTheme.typography.bodySmall)
        }
    }
    result.itineraries.forEach { itinerary -> ItineraryCard(itinerary, units) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ItineraryCard(itinerary: TransitItinerary, units: UnitSystem) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatDuration(itinerary.durationSeconds.toDouble()), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Text("${formatClock(itinerary.departure)} – ${formatClock(itinerary.arrival)}", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.weight(1f))
                if (itinerary.origin == DataOrigin.DEMO) DemoBadge()
            }
            Text(
                stringResource(R.string.route_transit_transfers, itinerary.transfers) + " · " +
                    stringResource(R.string.route_transit_walk, formatDistance(itinerary.walkingMeters, units)),
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itinerary.legs.forEach { leg ->
                    val color = leg.line?.color?.let { Color(it) } ?: MaterialTheme.colorScheme.outline
                    Surface(shape = MaterialTheme.shapes.small, color = if (leg.vehicle == TransitVehicle.WALK) MaterialTheme.colorScheme.surfaceVariant else color) {
                        Row(Modifier.padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(leg.vehicle.icon(), contentDescription = null, modifier = Modifier.size(16.dp), tint = if (leg.vehicle == TransitVehicle.WALK) MaterialTheme.colorScheme.onSurfaceVariant else Color.White)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                leg.line?.shortName ?: formatDuration((leg.arrival.epochSecond - leg.departure.epochSecond).toDouble()),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (leg.vehicle == TransitVehicle.WALK) MaterialTheme.colorScheme.onSurfaceVariant else Color.White,
                            )
                        }
                    }
                }
            }
            itinerary.legs.filter { it.vehicle != TransitVehicle.WALK }.forEach { leg ->
                Text(
                    "${leg.line?.longName.orEmpty()}: ${leg.fromName} → ${leg.toName} · " +
                        stringResource(R.string.route_transit_stops, leg.stopCount) + " · ${formatClock(leg.departure)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun SavedRouteContent(result: RouteResult.SavedOffline, units: UnitSystem, actions: RouteResultActions) {
    val entry = result.entry
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.route_saved_offline), style = MaterialTheme.typography.bodyMedium)
        Text(
            if (entry.durationSeconds > 0) {
                stringResource(R.string.route_summary, formatDuration(entry.durationSeconds), formatDistance(entry.distanceMeters, units))
            } else {
                formatDistance(entry.distanceMeters, units)
            },
            style = MaterialTheme.typography.titleMedium,
        )
        Text("${entry.origin.label} → ${entry.destination.label}", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = actions::retry) { Text(stringResource(R.string.action_retry)) }
    }
    HorizontalDivider()
}

/** Geometry to draw for a saved (offline) route, if it was stored. */
fun RouteResult.SavedOffline.geometry() = entry.geometryPolyline6?.let { runCatching { PolylineCodec.decode(it, 6) }.getOrNull() }.orEmpty()
