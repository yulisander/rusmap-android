package com.alex.rusmap.ui.map

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Domain
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Streetview
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.LabelLanguage
import com.alex.rusmap.core.domain.model.MapStyleChoice
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.ui.common.DemoBadge
import com.alex.rusmap.ui.common.NavigationRow
import com.alex.rusmap.ui.common.RadioRow
import com.alex.rusmap.ui.common.SectionHeader
import com.alex.rusmap.ui.common.SwitchRow

@Composable
private fun DemoEntry(content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { content() }
        DemoBadge()
        Spacer(Modifier.width(16.dp))
    }
}

/** Callbacks of the layers & tools sheet. */
interface LayersActions {
    fun setStyle(choice: MapStyleChoice)
    fun setLabels(language: LabelLanguage)
    fun setBuildings3d(enabled: Boolean)
    fun setTraffic(enabled: Boolean)
    fun setCenterCoordinates(enabled: Boolean)
    fun openPanorama()
    fun openIndoor()
    fun openTransit()
    fun setTrafficSignals(enabled: Boolean)
    fun openTrafficSignals()
    fun startMeasure()
    fun dismiss()
}

@Composable
fun LayersSheet(
    settings: AppSettings,
    trafficOn: Boolean,
    hasRoute: Boolean,
    actions: LayersActions,
    signalStatus: SignalSourceStatus = SignalSourceStatus.NotConfigured("no-key"),
) {
    ModalBottomSheet(onDismissRequest = actions::dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Text(stringResource(R.string.layers_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
            SectionHeader(stringResource(R.string.layers_style))
            listOf(
                MapStyleChoice.AUTO to R.string.style_auto,
                MapStyleChoice.LIBERTY to R.string.style_liberty,
                MapStyleChoice.BRIGHT to R.string.style_bright,
                MapStyleChoice.POSITRON to R.string.style_positron,
                MapStyleChoice.DARK to R.string.style_dark,
                MapStyleChoice.FIORD to R.string.style_fiord,
            ).forEach { (choice, label) ->
                RadioRow(stringResource(label), settings.mapStyle == choice) { actions.setStyle(choice) }
            }
            SectionHeader(stringResource(R.string.layers_labels))
            listOf(
                LabelLanguage.RUSSIAN_WITH_LOCAL to R.string.labels_ru_local,
                LabelLanguage.LOCAL to R.string.labels_local,
                LabelLanguage.LATIN to R.string.labels_latin,
            ).forEach { (language, label) ->
                RadioRow(stringResource(label), settings.labelLanguage == language) { actions.setLabels(language) }
            }
            SwitchRow(stringResource(R.string.layers_buildings_3d), checked = settings.buildings3d, onChange = actions::setBuildings3d)
            HorizontalDivider()

            // Provider-dependent layers: live data is unavailable, so they are either demo or disabled with a reason.
            val providerHint = stringResource(R.string.layers_provider_required_hint)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SwitchRow(
                        title = stringResource(R.string.layers_traffic),
                        subtitle = when {
                            !settings.demoMode -> providerHint
                            !hasRoute -> stringResource(R.string.layers_traffic_needs_route)
                            else -> stringResource(R.string.layers_traffic_demo_note)
                        },
                        checked = trafficOn && settings.demoMode,
                        enabled = settings.demoMode,
                        onChange = actions::setTraffic,
                    )
                }
                if (settings.demoMode) {
                    DemoBadge()
                    Spacer(Modifier.width(16.dp))
                }
            }
            if (settings.demoMode) {
                DemoEntry {
                    NavigationRow(stringResource(R.string.layers_panorama_open), stringResource(R.string.layers_panorama), Icons.Filled.Streetview) {
                        actions.openPanorama()
                    }
                }
                DemoEntry {
                    NavigationRow(stringResource(R.string.layers_indoor_open), stringResource(R.string.layers_indoor), Icons.Filled.Domain) {
                        actions.openIndoor()
                    }
                }
            } else {
                NavigationRow(stringResource(R.string.layers_panorama), providerHint, Icons.Filled.Streetview) { actions.openPanorama() }
                NavigationRow(stringResource(R.string.layers_indoor), providerHint, Icons.Filled.Domain) { actions.openIndoor() }
            }
            NavigationRow(stringResource(R.string.layers_transit_open), stringResource(R.string.layers_transit), Icons.Filled.DirectionsBus) {
                actions.openTransit()
            }
            // Live signal countdowns: only from a real source (the user's own key); never demo data.
            SwitchRow(
                title = stringResource(R.string.layers_signals),
                subtitle = when (signalStatus) {
                    is SignalSourceStatus.Live -> stringResource(R.string.layers_signals_live, signalStatus.sourceName)
                    is SignalSourceStatus.NotConfigured -> stringResource(R.string.layers_signals_not_configured)
                    SignalSourceStatus.DebugFake -> stringResource(R.string.layers_signals_debug)
                },
                checked = settings.trafficSignals,
                onChange = actions::setTrafficSignals,
            )
            NavigationRow(stringResource(R.string.signals_title), stringResource(R.string.layers_signals_open), Icons.Filled.Traffic) {
                actions.openTrafficSignals()
            }
            HorizontalDivider()
            SectionHeader(stringResource(R.string.layers_tools))
            NavigationRow(stringResource(R.string.layers_measure), null, Icons.Filled.Straighten) { actions.startMeasure() }
            SwitchRow(stringResource(R.string.layers_center_coordinates), checked = settings.showCenterCoordinates, onChange = actions::setCenterCoordinates)
        }
    }
}
