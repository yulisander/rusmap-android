package com.alex.rusmap.ui.signals

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSourceStatus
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
import com.alex.rusmap.ui.settings.MorePageScaffold
import kotlinx.coroutines.launch

/** T-DATA's page for the signal API (key application and documentation). */
private const val TDATA_API_PAGE = "https://t-data.seoul.go.kr/dataprovide/trafficdataviewopenapi.do?data_id=10381"

/** What TalkBack reads for a countdown marker: the colour in words and the seconds left. */
fun signalDescription(resources: Resources, marker: SignalMarker): String = resources.getString(
    R.string.signal_marker_description,
    resources.getString(
        when (marker.phase) {
            SignalPhase.RED -> R.string.signal_phase_red
            SignalPhase.YELLOW -> R.string.signal_phase_yellow
            SignalPhase.GREEN -> R.string.signal_phase_green
        },
    ),
    resources.getQuantityString(R.plurals.signal_seconds, marker.secondsLeft, marker.secondsLeft),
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
            Text(
                stringResource(R.string.signals_how_it_works, (SignalFreshness.TTL_MILLIS / 1000).toInt()),
                style = MaterialTheme.typography.bodyMedium,
            )
            InfoBanner(stringResource(R.string.signals_disclaimer), icon = Icons.Filled.Warning)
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
