package com.alex.rusmap.ui.signals

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alex.rusmap.R
import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.signal.SeoulSignalProvider
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.provider.ServerAttempt
import com.alex.rusmap.core.domain.provider.ServerResult
import com.alex.rusmap.core.domain.signal.SignalFreshness
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.data.signals.SignalKeyStore
import com.alex.rusmap.platform.ExternalActions
import com.alex.rusmap.ui.common.InfoBanner
import com.alex.rusmap.ui.common.RadioRow
import com.alex.rusmap.ui.common.SectionHeader
import com.alex.rusmap.ui.common.SwitchRow
import com.alex.rusmap.ui.common.errorMessage
import com.alex.rusmap.ui.common.formatDateTime
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.settings.MorePageScaffold
import kotlinx.coroutines.launch

/** T-DATA's page for the signal API (key application and documentation). */
private const val TDATA_API_PAGE = "https://t-data.seoul.go.kr/dataprovide/trafficdataviewopenapi.do?data_id=10381"

/**
 * What TalkBack reads for a countdown marker: the colour in words and the seconds left (or that they are not known, when
 * the source gives none) — under guidance as the signal ahead, when browsing with the arm its approach comes from
 * («подъезд с севера»).
 */
fun signalDescription(resources: Resources, marker: SignalMarker): String {
    val phase = resources.getString(
        when (marker.phase) {
            SignalPhase.RED -> R.string.signal_phase_red
            SignalPhase.YELLOW -> R.string.signal_phase_yellow
            SignalPhase.GREEN -> R.string.signal_phase_green
        },
    )
    val seconds = marker.secondsLeft?.let { resources.getQuantityString(R.plurals.signal_seconds, it, it) }
        ?: resources.getString(R.string.signal_seconds_unknown)
    return if (marker.ahead) {
        resources.getString(R.string.signal_marker_description, phase, seconds)
    } else {
        resources.getString(R.string.signal_marker_arm_description, resources.getString(armRes(marker.travelBearingDegrees)), phase, seconds)
    }
}

/** The arm an approach comes from: traffic travelling south (180°) comes from the north. */
internal fun armRes(travelBearingDegrees: Double): Int {
    val from = Math.floorMod(Math.round(travelBearingDegrees + 180.0).toInt(), 360)
    return ARMS[Math.floorMod(Math.round(from / 45.0).toInt(), 8)]
}

private val ARMS = listOf(
    R.string.signal_from_north, R.string.signal_from_north_east, R.string.signal_from_east, R.string.signal_from_south_east,
    R.string.signal_from_south, R.string.signal_from_south_west, R.string.signal_from_west, R.string.signal_from_north_west,
)

/** Closer to the centre of the map than this, an OpenStreetMap light is said to be at the centre. */
private const val AT_CENTER_METERS = 15.0

/**
 * What TalkBack reads for an OpenStreetMap traffic light: that its signal is unknown, and how far and which way it is
 * from the centre of the map, so that the lights read one after another can be told apart.
 */
fun staticSignalDescription(resources: Resources, signal: StaticSignal, center: GeoPoint?, units: UnitSystem): String {
    val what = resources.getString(
        if (signal.kind == StaticSignalKind.CROSSING) R.string.signal_static_crossing_description else R.string.signal_static_description,
    )
    center ?: return what
    val meters = GeoMath.distanceMeters(center, signal.location)
    if (meters < AT_CENTER_METERS) return resources.getString(R.string.signal_static_at_center, what)
    val toward = TOWARDS[Math.floorMod(Math.round(GeoMath.bearingDegrees(center, signal.location) / 45.0).toInt(), 8)]
    return resources.getString(R.string.signal_static_where, what, formatDistance(meters, units), resources.getString(toward))
}

private val TOWARDS = listOf(
    R.string.signal_to_north, R.string.signal_to_north_east, R.string.signal_to_east, R.string.signal_to_south_east,
    R.string.signal_to_south, R.string.signal_to_south_west, R.string.signal_to_west, R.string.signal_to_north_west,
)

/** A failed request of the signal source in words: a refused key and the daily budget are said as such. */
fun signalErrorText(resources: Resources, error: AppError): String = when {
    error is AppError.Http && error.code in listOf(401, 403, 404) -> resources.getString(R.string.signals_error_key, error.code)
    error is AppError.RateLimited -> resources.getString(R.string.signals_error_quota)
    else -> errorMessage(resources, error)
}

/**
 * «Ещё → Светофоры»: whether countdowns are shown, where they come from, the user's key for the official API and its
 * daily limit, and the technical disclaimer (kept here, not over the map).
 */
@Composable
fun TrafficSignalsPage(
    state: SignalsUiState,
    keyStore: SignalKeyStore,
    dailyLimit: Int,
    onDailyLimit: (Int) -> Unit,
    onEnabled: (Boolean) -> Unit,
    onRetryStatic: () -> Unit = {},
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val stored by keyStore.state.collectAsStateWithLifecycle()
    val key = stored.key
    // Not saveable: a secret is not put into the saved instance state.
    var draft by remember { mutableStateOf("") }
    var saveFailed by remember { mutableStateOf(false) }
    val source = ProviderCatalog.SEOUL_TDATA_SIGNALS
    MorePageScaffold(stringResource(R.string.signals_title), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                when (val status = state.status) {
                    is SignalSourceStatus.Live -> stringResource(R.string.signals_status_live, status.sourceName)
                    is SignalSourceStatus.NotConfigured -> stringResource(R.string.signals_status_not_configured)
                    SignalSourceStatus.DebugFake -> stringResource(R.string.signals_status_debug)
                },
                style = MaterialTheme.typography.titleSmall,
            )
            SwitchRow(stringResource(R.string.signals_show_on_map), checked = state.enabled, onChange = onEnabled)
            Text(stringResource(R.string.signals_seconds_need_key), style = MaterialTheme.typography.bodyMedium)
            SignalLegend()
            Text(
                stringResource(R.string.signals_how_it_works, (SignalFreshness.TTL_MILLIS / 1000).toInt()),
                style = MaterialTheme.typography.bodyMedium,
            )
            InfoBanner(stringResource(R.string.signals_disclaimer), icon = Icons.Filled.Warning)
            StaticLayerDiagnostics(state, onRetry = onRetryStatic)
            state.lastAnswerMillis?.let {
                Text(stringResource(R.string.signals_last_answer, formatDateTime(it)), style = MaterialTheme.typography.bodySmall)
            }
            state.lastError?.let {
                Text(
                    stringResource(R.string.signals_last_error, signalErrorText(resources, it)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            SectionHeader(stringResource(R.string.signals_source_section))
            val osm = ProviderCatalog.OSM_TRAFFIC_SIGNALS
            Text(osm.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Text(osm.attribution, style = MaterialTheme.typography.bodySmall)
            Text(osm.limitations, style = MaterialTheme.typography.bodySmall)
            Text(source.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Text(source.attribution, style = MaterialTheme.typography.bodySmall)
            Text(source.limitations, style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(if (key == null) R.string.signals_key_missing else if (stored.enteredInApp) R.string.signals_key_set else R.string.signals_key_set_build),
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = draft,
                onValueChange = {
                    draft = it.take(SignalKeyStore.MAX_KEY_LENGTH)
                    saveFailed = false
                },
                label = { Text(stringResource(R.string.signals_key_label)) },
                supportingText = {
                    Text(stringResource(if (saveFailed) R.string.signals_key_invalid else R.string.signals_key_hint))
                },
                isError = saveFailed,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    val entered = SignalKeyStore.normalize(draft)
                    if (entered == null) {
                        saveFailed = true
                    } else {
                        scope.launch {
                            saveFailed = !keyStore.save(entered)
                            if (!saveFailed) draft = ""
                        }
                    }
                },
                enabled = draft.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.signals_key_save)) }
            if (stored.enteredInApp) {
                OutlinedButton(onClick = { scope.launch { keyStore.save(null) } }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.signals_key_remove))
                }
            }
            Text(stringResource(R.string.signals_limit_title), style = MaterialTheme.typography.titleSmall)
            RadioRow(stringResource(R.string.signals_limit_development), dailyLimit == SeoulSignalProvider.DEVELOPMENT_KEY_DAILY_LIMIT) {
                onDailyLimit(SeoulSignalProvider.DEVELOPMENT_KEY_DAILY_LIMIT)
            }
            RadioRow(stringResource(R.string.signals_limit_operating), dailyLimit == SeoulSignalProvider.OPERATING_KEY_DAILY_LIMIT) {
                onDailyLimit(SeoulSignalProvider.OPERATING_KEY_DAILY_LIMIT)
            }
            Text(stringResource(R.string.signals_limit_note), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { ExternalActions.openWeb(context, TDATA_API_PAGE) }) { Text(stringResource(R.string.signals_open_portal)) }
            TextButton(onClick = { ExternalActions.openWeb(context, source.termsUrl) }) { Text(stringResource(R.string.providers_terms)) }
        }
    }
}

/**
 * What the kinds of marker mean, shown on the settings page only (the map itself carries no text): the OpenStreetMap
 * symbols (a traffic light, a signalised crossing: dark lenses and a «?»), and live markers drawn as examples — the lit
 * lens with its seconds, and a phase without seconds — labelled so, and never on the map.
 */
@Composable
private fun SignalLegend() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.signals_legend_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(LEGEND_SYMBOL_WIDTH), contentAlignment = Alignment.Center) { StaticSignalIcon() }
            Text(stringResource(R.string.signals_legend_static), style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(LEGEND_SYMBOL_WIDTH), contentAlignment = Alignment.Center) { StaticSignalIcon(kind = TrafficLightGlyph.Kind.CROSSING) }
            Text(stringResource(R.string.signals_legend_crossing), style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val example = SignalMarker("example", GeoPoint(0.0, 0.0), SignalPhase.RED, 12, 0.0, 0.0)
            Box(Modifier.width(LEGEND_SYMBOL_WIDTH), contentAlignment = Alignment.Center) {
                SignalCountdownMarker(example, stringResource(R.string.signals_legend_live_example))
            }
            Text(stringResource(R.string.signals_legend_live), style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val example = SignalMarker("example", GeoPoint(0.0, 0.0), SignalPhase.YELLOW, null, 0.0, 0.0)
            Box(Modifier.width(LEGEND_SYMBOL_WIDTH), contentAlignment = Alignment.Center) {
                SignalCountdownMarker(example, stringResource(R.string.signals_legend_live_phase_only))
            }
            Text(stringResource(R.string.signals_legend_live_phase_only), style = MaterialTheme.typography.bodyMedium)
        }
        Text(stringResource(R.string.signals_legend_modes), style = MaterialTheme.typography.bodySmall)
    }
}

private val LEGEND_SYMBOL_WIDTH = 48.dp

/**
 * What the OpenStreetMap layer did last: when, how many tiles (and how many from the device), how many lights, each
 * server asked and its answer — so that «no lights» can be told from «no answer» — and a way to ask again.
 */
@Composable
private fun StaticLayerDiagnostics(state: SignalsUiState, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.signals_diag_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        staticStatusText(LocalResources.current, state.staticStatus)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        val report = state.staticReport
        if (report == null) {
            Text(stringResource(R.string.signals_diag_none), style = MaterialTheme.typography.bodySmall)
        } else {
            Text(
                stringResource(R.string.signals_diag_summary, formatDateTime(report.atMillis), report.tiles, report.tilesFromCache),
                style = MaterialTheme.typography.bodySmall,
            )
            report.lights?.let { Text(stringResource(R.string.signals_diag_lights, it), style = MaterialTheme.typography.bodySmall) }
            if (report.origin == DataOrigin.CACHED) Text(stringResource(R.string.signals_diag_cached), style = MaterialTheme.typography.bodySmall)
            if ((report.error as? AppError.InvalidInput) != null) {
                Text(stringResource(R.string.signals_diag_area), style = MaterialTheme.typography.bodySmall)
            } else {
                report.error?.let {
                    Text(
                        stringResource(R.string.signals_static_error, errorMessage(LocalResources.current, it)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            report.attempts.forEach { attempt ->
                Text(serverAttemptText(LocalResources.current, attempt), style = MaterialTheme.typography.bodySmall)
            }
        }
        TextButton(onClick = onRetry, enabled = state.enabled) { Text(stringResource(R.string.signals_diag_retry)) }
    }
}

/** One server's answer to the last request, in words. */
fun serverAttemptText(resources: Resources, attempt: ServerAttempt): String = when (val result = attempt.result) {
    is ServerResult.Answered -> resources.getString(R.string.signals_diag_answered, attempt.host, attempt.durationMillis.toInt(), result.lights)
    is ServerResult.HttpError -> resources.getString(R.string.signals_diag_http, attempt.host, result.code)
    ServerResult.Busy -> resources.getString(R.string.signals_diag_busy, attempt.host)
    ServerResult.Timeout -> resources.getString(R.string.signals_diag_timeout, attempt.host)
    ServerResult.Unreachable -> resources.getString(R.string.signals_diag_unreachable, attempt.host)
    is ServerResult.Waiting -> result.seconds?.let { resources.getString(R.string.signals_diag_waiting_seconds, attempt.host, it.toInt()) }
        ?: resources.getString(R.string.signals_diag_waiting, attempt.host)
    ServerResult.NotOverpass -> resources.getString(R.string.signals_diag_not_overpass, attempt.host)
}
