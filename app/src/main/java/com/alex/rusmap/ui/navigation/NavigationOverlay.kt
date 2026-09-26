package com.alex.rusmap.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.filled.LocationDisabled
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.route.VoiceAvailability
import com.alex.rusmap.ui.common.formatClock
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.common.formatDuration
import com.alex.rusmap.ui.common.maneuverIcon
import java.time.Instant
import kotlin.math.roundToInt

interface NavigationActions {
    fun pause()
    fun resume()
    fun setSpeed(multiplier: Int)
    fun toggleVoice()
    fun deviate()
    fun exit()
    fun openLocationSettings() = Unit
}

/** Keeps the display on while [enabled]; released when navigation ends or leaves the composition. */
@Composable
fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Navigation UI for both modes. The top banner always states which mode runs: live GPS guidance (only while the app is
 * on screen) or the simulated preview, which must never be mistaken for real navigation.
 */
@Composable
fun NavigationOverlay(state: NavUiState, units: UnitSystem, actions: NavigationActions) {
    BackHandler(onBack = actions::exit)
    KeepScreenOn(state.keepScreenOn)
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        // A phone in landscape (often in a car mount): stacked above and below the map, the guidance cards and the
        // controls left only a thin strip of it. There they share a side column and the rest of the map stays visible.
        if (navigationUsesSideColumn(maxWidth, maxHeight)) {
            Column(
                Modifier
                    .align(Alignment.TopStart)
                    .width(navigationSideColumnWidth(maxWidth))
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GuidanceCards(state, units, actions)
                StatusPanel(state, units, actions, Modifier.fillMaxWidth())
            }
        } else {
            Column(
                Modifier.align(Alignment.TopCenter).padding(12.dp).widthIn(max = 640.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GuidanceCards(state, units, actions)
            }
            StatusPanel(state, units, actions, Modifier.align(Alignment.BottomCenter).padding(12.dp).widthIn(max = 640.dp))
        }
    }
}

private val SIDE_LAYOUT_MAX_HEIGHT = 480.dp

/** A landscape phone: the guidance cards and controls share a side column ([navigationSideColumnWidth]) at the left. */
internal fun navigationUsesSideColumn(width: Dp, height: Dp) = width > height && height < SIDE_LAYOUT_MAX_HEIGHT

internal fun navigationSideColumnWidth(width: Dp) = minOf(width * 0.45f, 420.dp)

/** Mode banner, GPS status (live), the next manoeuvre and the one after it. */
@Composable
private fun GuidanceCards(state: NavUiState, units: UnitSystem, actions: NavigationActions) {
    val progress = state.progress
    val live = state.mode == NavMode.LIVE
    Surface(
        color = if (live) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Text(
            stringResource(if (live) R.string.nav_live_banner else R.string.nav_preview_banner),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.fillMaxWidth().padding(8.dp),
        )
    }
    if (live) LiveStatus(state, actions)
    Surface(
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = MaterialTheme.shapes.large,
        shadowElevation = 6.dp,
    ) {
        val next = progress?.nextStep
        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                state.arrived -> {
                    Icon(Icons.Filled.SportsScore, contentDescription = null, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.width(12.dp))
                    val shortOf = state.arrivedShortOfMeters
                    Text(
                        if (shortOf != null) {
                            stringResource(R.string.nav_arrived_short, formatDistance(shortOf, units))
                        } else {
                            stringResource(R.string.nav_preview_arrived)
                        },
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                state.rerouting -> {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(32.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.nav_preview_rerouting), style = MaterialTheme.typography.titleMedium)
                }
                next != null -> {
                    Icon(maneuverIcon(next.maneuver.type, next.maneuver.modifier), contentDescription = null, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            formatDistance(progress.distanceToNextManeuverMeters, units),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(next.instruction, style = MaterialTheme.typography.titleMedium)
                        val toRoute = state.toRouteMeters
                        if (toRoute != null) {
                            Text(
                                stringResource(R.string.nav_to_route, formatDistance(toRoute, units)),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        } else if (state.deviating) {
                            Text(stringResource(R.string.nav_off_route), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                else -> CircularProgressIndicator(color = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
    val after = progress?.let { p -> state.route?.steps?.getOrNull(p.currentStepIndex + 2) }
    if (after != null && !state.arrived && !state.deviating) {
        Surface(shape = MaterialTheme.shapes.medium, shadowElevation = 2.dp) {
            Text(
                stringResource(R.string.nav_preview_then, after.instruction),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** Remaining distance and time, preview speed, voice and the pause/deviate/exit controls. */
@Composable
private fun StatusPanel(state: NavUiState, units: UnitSystem, actions: NavigationActions, modifier: Modifier = Modifier) {
    val progress = state.progress
    val live = state.mode == NavMode.LIVE
    Surface(shape = MaterialTheme.shapes.extraLarge, shadowElevation = 8.dp, modifier = modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (progress != null) {
                Text(
                    stringResource(
                        R.string.nav_preview_remaining,
                        formatDistance(progress.distanceRemainingMeters, units),
                        formatDuration(progress.durationRemainingSeconds),
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    stringResource(R.string.nav_preview_arrival, formatClock(Instant.now().plusSeconds(progress.durationRemainingSeconds.toLong()))),
                    style = MaterialTheme.typography.bodySmall,
                )
                LinearProgressIndicator(progress = { progress.fraction.toFloat() }, modifier = Modifier.fillMaxWidth())
            }
            if (!live) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(1, 2, 4, 8).forEach { multiplier ->
                        val label = stringResource(R.string.nav_preview_speed, multiplier)
                        FilterChip(
                            selected = state.speed == multiplier,
                            onClick = { actions.setSpeed(multiplier) },
                            label = { Text("×$multiplier") },
                            modifier = Modifier.semantics { contentDescription = label },
                        )
                    }
                }
            }
            if (state.voiceAvailability == VoiceAvailability.NO_RUSSIAN_VOICE || state.voiceAvailability == VoiceAvailability.UNAVAILABLE) {
                Text(stringResource(R.string.nav_preview_voice_missing), style = MaterialTheme.typography.bodySmall)
            }
            if (!live && !state.arrived) {
                // Its own row: next to the other controls it took the phone's width and pushed «Завершить» off.
                OutlinedButton(
                    onClick = actions::deviate,
                    enabled = !state.rerouting && !state.simulatedOffset,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.AutoMirrored.Filled.AltRoute, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.nav_preview_deviate))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!state.arrived) {
                    FilledIconButton(onClick = if (state.playing) actions::pause else actions::resume) {
                        Icon(
                            if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(if (state.playing) R.string.nav_preview_pause else R.string.nav_preview_play),
                        )
                    }
                }
                IconButton(onClick = actions::toggleVoice) {
                    Icon(
                        if (state.voiceEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                        contentDescription = stringResource(if (state.voiceEnabled) R.string.nav_preview_voice_on else R.string.nav_preview_voice_off),
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = actions::exit) {
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.nav_preview_exit))
                }
            }
        }
    }
}

/** Live-mode status line: GPS signal, pause and background suspension, announced politely to screen readers. */
@Composable
private fun LiveStatus(state: NavUiState, actions: NavigationActions) {
    val (icon, text) = when {
        state.arrived -> return
        !state.playing -> Icons.Filled.Pause to stringResource(R.string.nav_live_paused)
        state.signal == GpsSignal.DISABLED -> Icons.Filled.LocationDisabled to stringResource(R.string.nav_signal_disabled)
        state.signal == GpsSignal.LOST -> Icons.Filled.GpsOff to stringResource(R.string.nav_signal_lost)
        state.signal == GpsSignal.WAITING -> Icons.Filled.GpsNotFixed to stringResource(R.string.nav_signal_waiting)
        state.signal == GpsSignal.WEAK -> Icons.Filled.GpsNotFixed to (
            state.position?.accuracyMeters?.let { stringResource(R.string.nav_signal_weak, it.roundToInt()) }
                ?: stringResource(R.string.nav_signal_weak_unknown)
            )
        else -> return
    }
    StatusLine(icon, text, actionLabel = stringResource(R.string.location_enable).takeIf { state.signal == GpsSignal.DISABLED && state.playing }) {
        actions.openLocationSettings()
    }
}

@Composable
private fun StatusLine(icon: ImageVector, text: String, actionLabel: String?, onAction: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium, shadowElevation = 2.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (actionLabel != null) TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

/**
 * Offers to continue live navigation that Android interrupted (process death). It steps aside while [hidden] (the
 * precise-location rationale or the permission request of «Продолжить» is on screen) and while a snackbar is shown:
 * a message about continuing (precise location missing, location off, no fix, no route) must stay readable and its
 * action reachable. Under the dialog's scrim a tap on «Настройки» dismissed the dialog and discarded the session, so a
 * tap outside no longer does; only «Не нужно» or Back discard it.
 */
@Composable
fun InterruptedNavigationDialog(
    session: InterruptedSession,
    snackbar: SnackbarHostState,
    hidden: Boolean,
    onResume: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (hidden || snackbar.currentSnackbarData != null) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.nav_interrupted_title)) },
        text = { Text(stringResource(R.string.nav_interrupted_text, session.destination.label)) },
        confirmButton = { TextButton(onClick = onResume) { Text(stringResource(R.string.nav_interrupted_resume)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.nav_interrupted_dismiss)) } },
        properties = DialogProperties(dismissOnClickOutside = false),
    )
}
