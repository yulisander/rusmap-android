package com.alex.rusmap.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.route.VoiceAvailability
import com.alex.rusmap.ui.common.formatClock
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.common.formatDuration
import com.alex.rusmap.ui.common.maneuverIcon
import java.time.Instant

interface NavigationActions {
    fun pause()
    fun resume()
    fun setSpeed(multiplier: Int)
    fun toggleVoice()
    fun deviate()
    fun exit()
}

/** Navigation preview UI. The banner makes clear this is a simulation, not live GPS guidance. */
@Composable
fun NavigationOverlay(state: NavUiState, units: UnitSystem, actions: NavigationActions) {
    BackHandler(onBack = actions::exit)
    val progress = state.progress
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        Column(Modifier.align(Alignment.TopCenter).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium) {
                Text(
                    stringResource(R.string.nav_preview_banner),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                )
            }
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
                            Text(stringResource(R.string.nav_preview_arrived), style = MaterialTheme.typography.titleLarge)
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
                            }
                        }
                        else -> CircularProgressIndicator(color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
            val after = progress?.let { p -> state.route?.steps?.getOrNull(p.currentStepIndex + 2) }
            if (after != null && !state.arrived) {
                Surface(shape = MaterialTheme.shapes.medium, shadowElevation = 2.dp) {
                    Text(
                        stringResource(R.string.nav_preview_then, after.instruction),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            shadowElevation = 8.dp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        ) {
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
                if (state.voiceAvailability == VoiceAvailability.NO_RUSSIAN_VOICE || state.voiceAvailability == VoiceAvailability.UNAVAILABLE) {
                    Text(stringResource(R.string.nav_preview_voice_missing), style = MaterialTheme.typography.bodySmall)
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
                    if (!state.arrived) {
                        OutlinedButton(onClick = actions::deviate, enabled = !state.rerouting && !state.deviating) {
                            Icon(Icons.AutoMirrored.Filled.AltRoute, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.nav_preview_deviate))
                        }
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
}
