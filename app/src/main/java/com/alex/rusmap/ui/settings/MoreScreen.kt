package com.alex.rusmap.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ImportExport
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alex.rusmap.BuildConfig
import com.alex.rusmap.R
import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.CoordinateFormat
import com.alex.rusmap.core.domain.model.PoiSource
import com.alex.rusmap.core.domain.model.ThemeMode
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.transfer.ImportMode
import com.alex.rusmap.platform.ExternalActions
import com.alex.rusmap.platform.launchPicker
import com.alex.rusmap.ui.common.ConfirmDialog
import com.alex.rusmap.ui.common.LoadingRow
import com.alex.rusmap.ui.common.NavigationRow
import com.alex.rusmap.ui.common.RadioRow
import com.alex.rusmap.ui.common.SectionHeader
import com.alex.rusmap.ui.common.SwitchRow
import java.time.LocalDate

enum class MorePage { ROOT, HISTORY, PROVIDERS, PRIVACY, LICENSES, TRANSFER, CACHE, OFFLINE, SIGNALS }

@Composable
fun MorePageScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
            },
        )
        content()
    }
}

/** Root of the «Ещё» tab: history, settings, privacy controls, data, providers, demo mode, about. */
@Composable
fun MoreRoot(state: SettingsUiState, vm: SettingsViewModel, open: (MorePage) -> Unit) {
    // Saveable: rotating the phone must not close a confirmation (the «Ещё» pages never move into the side pane).
    var confirmClearAll by rememberSaveable { mutableStateOf(false) }
    var confirmClearSearch by rememberSaveable { mutableStateOf(false) }
    var confirmClearRoutes by rememberSaveable { mutableStateOf(false) }
    var confirmDemo by rememberSaveable { mutableStateOf(false) }
    val s = state.settings
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(
                stringResource(R.string.more_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(16.dp).semantics { heading() },
            )
            NavigationRow(stringResource(R.string.more_history), stringResource(R.string.more_history_subtitle), Icons.Filled.History) { open(MorePage.HISTORY) }
            HorizontalDivider()
            SectionHeader(stringResource(R.string.settings_appearance))
            Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp))
            RadioRow(stringResource(R.string.theme_system), s.themeMode == ThemeMode.SYSTEM) { vm.setTheme(ThemeMode.SYSTEM) }
            RadioRow(stringResource(R.string.theme_light), s.themeMode == ThemeMode.LIGHT) { vm.setTheme(ThemeMode.LIGHT) }
            RadioRow(stringResource(R.string.theme_dark), s.themeMode == ThemeMode.DARK) { vm.setTheme(ThemeMode.DARK) }
            Text(stringResource(R.string.settings_units), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp))
            RadioRow(stringResource(R.string.units_metric), s.unitSystem == UnitSystem.METRIC) { vm.setUnits(UnitSystem.METRIC) }
            RadioRow(stringResource(R.string.units_imperial), s.unitSystem == UnitSystem.IMPERIAL) { vm.setUnits(UnitSystem.IMPERIAL) }
            Text(stringResource(R.string.settings_coordinates), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 16.dp))
            RadioRow(stringResource(R.string.coordinates_decimal), s.coordinateFormat == CoordinateFormat.DECIMAL) { vm.setCoordinateFormat(CoordinateFormat.DECIMAL) }
            RadioRow(stringResource(R.string.coordinates_dms), s.coordinateFormat == CoordinateFormat.DMS) { vm.setCoordinateFormat(CoordinateFormat.DMS) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}) {
                Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.settings_language_value), style = MaterialTheme.typography.bodySmall)
            }
            SwitchRow(stringResource(R.string.settings_voice), checked = s.voiceGuidance, onChange = vm::setVoiceGuidance)
            HorizontalDivider()
            SectionHeader(stringResource(R.string.settings_privacy))
            SwitchRow(stringResource(R.string.settings_save_search_history), checked = s.saveSearchHistory, onChange = vm::setSaveSearchHistory)
            SwitchRow(stringResource(R.string.settings_save_route_history), checked = s.saveRouteHistory, onChange = vm::setSaveRouteHistory)
            NavigationRow(stringResource(R.string.settings_privacy_page), null, Icons.Filled.PrivacyTip) { open(MorePage.PRIVACY) }
            TextButton(onClick = { confirmClearSearch = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(stringResource(R.string.settings_clear_search_history))
            }
            TextButton(onClick = { confirmClearRoutes = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(stringResource(R.string.settings_clear_route_history))
            }
            TextButton(onClick = { confirmClearAll = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.settings_clear_all_data)) }
            HorizontalDivider()
            SectionHeader(stringResource(R.string.settings_data))
            NavigationRow(stringResource(R.string.settings_export_import), null, Icons.Filled.ImportExport) { open(MorePage.TRANSFER) }
            NavigationRow(stringResource(R.string.settings_cache), stringResource(R.string.settings_cache_subtitle), Icons.Filled.Cached) { open(MorePage.CACHE) }
            NavigationRow(stringResource(R.string.offline_title), stringResource(R.string.offline_subtitle), Icons.Filled.Layers) { open(MorePage.OFFLINE) }
            NavigationRow(stringResource(R.string.settings_providers), stringResource(R.string.settings_providers_subtitle), Icons.Filled.Cloud) { open(MorePage.PROVIDERS) }
            NavigationRow(stringResource(R.string.signals_title), stringResource(R.string.signals_more_subtitle), Icons.Filled.Traffic) { open(MorePage.SIGNALS) }
            HorizontalDivider()
            SectionHeader(stringResource(R.string.settings_demo))
            SwitchRow(
                title = stringResource(R.string.settings_demo),
                subtitle = stringResource(R.string.settings_demo_subtitle),
                checked = s.demoMode,
                onChange = { enabled -> if (enabled) confirmDemo = true else vm.setDemoMode(false) },
            )
            HorizontalDivider()
            NavigationRow(stringResource(R.string.settings_about), stringResource(R.string.licenses_version, BuildConfig.VERSION_NAME), Icons.Filled.Info) {
                open(MorePage.LICENSES)
            }
        }
    }
    if (confirmClearAll) {
        ConfirmDialog(
            title = stringResource(R.string.settings_clear_all_data),
            text = stringResource(R.string.settings_clear_all_confirm),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = vm::clearAllUserData,
            onDismiss = { confirmClearAll = false },
        )
    }
    if (confirmDemo) {
        ConfirmDialog(
            title = stringResource(R.string.demo_enable_confirm_title),
            text = stringResource(R.string.demo_enable_confirm_text),
            confirmLabel = stringResource(R.string.demo_enable),
            onConfirm = { vm.setDemoMode(true) },
            onDismiss = { confirmDemo = false },
        )
    }
    ClearHistoryDialogs(vm, confirmClearSearch, confirmClearRoutes, { confirmClearSearch = false }, { confirmClearRoutes = false })
}

@Composable
private fun ClearHistoryDialogs(
    vm: SettingsViewModel,
    search: Boolean,
    routes: Boolean,
    dismissSearch: () -> Unit,
    dismissRoutes: () -> Unit,
) {
    if (search) {
        ConfirmDialog(
            title = stringResource(R.string.settings_clear_search_history),
            text = stringResource(R.string.search_clear_history_confirm),
            confirmLabel = stringResource(R.string.action_clear),
            onConfirm = vm::clearSearchHistory,
            onDismiss = dismissSearch,
        )
    }
    if (routes) {
        ConfirmDialog(
            title = stringResource(R.string.settings_clear_route_history),
            text = stringResource(R.string.route_history_clear_confirm),
            confirmLabel = stringResource(R.string.action_clear),
            onConfirm = vm::clearRouteHistory,
            onDismiss = dismissRoutes,
        )
    }
}

@Composable
fun PrivacyPage(vm: SettingsViewModel, onBack: () -> Unit) {
    var confirmClearAll by rememberSaveable { mutableStateOf(false) }
    var confirmClearSearch by rememberSaveable { mutableStateOf(false) }
    var confirmClearRoutes by rememberSaveable { mutableStateOf(false) }
    MorePageScaffold(stringResource(R.string.privacy_title), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(
                R.string.privacy_local_title to R.string.privacy_local_text,
                R.string.privacy_network_title to R.string.privacy_network_text,
                R.string.privacy_none_title to R.string.privacy_none_text,
            ).forEach { (title, text) ->
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(stringResource(text), style = MaterialTheme.typography.bodyMedium)
            }
            Text(stringResource(R.string.privacy_controls_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            OutlinedButton(onClick = { confirmClearSearch = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_clear_search_history))
            }
            OutlinedButton(onClick = { confirmClearRoutes = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_clear_route_history))
            }
            OutlinedButton(onClick = vm::clearApiCache, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cache_clear_api)) }
            OutlinedButton(onClick = vm::clearMapCache, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cache_clear_map)) }
            Button(onClick = { confirmClearAll = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.settings_clear_all_data)) }
        }
    }
    if (confirmClearAll) {
        ConfirmDialog(
            title = stringResource(R.string.settings_clear_all_data),
            text = stringResource(R.string.settings_clear_all_confirm),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = vm::clearAllUserData,
            onDismiss = { confirmClearAll = false },
        )
    }
    ClearHistoryDialogs(vm, confirmClearSearch, confirmClearRoutes, { confirmClearSearch = false }, { confirmClearRoutes = false })
}

@Composable
fun CachePage(state: SettingsUiState, vm: SettingsViewModel, onBack: () -> Unit) {
    LaunchedEffect(Unit) { vm.refreshCacheSize() }
    MorePageScaffold(stringResource(R.string.cache_title), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.cache_offline_explanation), style = MaterialTheme.typography.bodyMedium)
            val size = state.apiCacheBytes?.let { android.text.format.Formatter.formatShortFileSize(LocalContext.current, it) } ?: "…"
            Text(stringResource(R.string.cache_api_size, size), style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = vm::clearApiCache) { Text(stringResource(R.string.cache_clear_api)) }
            Text(stringResource(R.string.cache_map_limit), style = MaterialTheme.typography.titleSmall)
            AppSettings.MAP_CACHE_CHOICES_MB.forEach { mb ->
                RadioRow(stringResource(R.string.cache_map_limit_value, mb), state.settings.mapCacheSizeMb == mb) { vm.setMapCacheLimit(mb) }
            }
            OutlinedButton(onClick = vm::clearMapCache) { Text(stringResource(R.string.cache_clear_map)) }
        }
    }
}

@Composable
fun ProvidersPage(state: SettingsUiState, vm: SettingsViewModel, userAgent: String, onBack: () -> Unit) {
    val context = LocalContext.current
    MorePageScaffold(stringResource(R.string.providers_title), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.providers_intro), style = MaterialTheme.typography.bodyMedium)
            ProviderCatalog.all.forEach { provider ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(provider.displayName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                    Text(provider.attribution, style = MaterialTheme.typography.bodySmall)
                    Text(provider.limitations, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { ExternalActions.openWeb(context, provider.termsUrl) }) { Text(stringResource(R.string.providers_terms)) }
                }
                HorizontalDivider()
            }
            Text(stringResource(R.string.providers_user_agent, userAgent), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.providers_poi_source), style = MaterialTheme.typography.titleSmall)
            RadioRow(stringResource(R.string.providers_poi_nominatim), state.settings.poiSource == PoiSource.NOMINATIM) { vm.setPoiSource(PoiSource.NOMINATIM) }
            RadioRow(stringResource(R.string.providers_poi_overpass), state.settings.poiSource == PoiSource.OVERPASS) { vm.setPoiSource(PoiSource.OVERPASS) }
            Text(stringResource(R.string.providers_overpass_warning), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.providers_endpoints), style = MaterialTheme.typography.titleSmall)
            listOf(
                EndpointField.STYLE to R.string.providers_endpoint_style,
                EndpointField.NOMINATIM to R.string.providers_endpoint_nominatim,
                EndpointField.OSRM_CAR to R.string.providers_endpoint_osrm_car,
                EndpointField.OSRM_BIKE to R.string.providers_endpoint_osrm_bike,
                EndpointField.OSRM_FOOT to R.string.providers_endpoint_osrm_foot,
                EndpointField.OVERPASS to R.string.providers_endpoint_overpass,
                EndpointField.AUTOCOMPLETE to R.string.providers_endpoint_autocomplete,
            ).forEach { (field, label) ->
                val error = state.endpointErrors[field]
                OutlinedTextField(
                    value = state.endpointDraft[field].orEmpty(),
                    onValueChange = { vm.editEndpoint(field, it) },
                    label = { Text(stringResource(label)) },
                    isError = error != null,
                    supportingText = {
                        when {
                            error != null -> Text(error)
                            field == EndpointField.AUTOCOMPLETE -> Text(stringResource(R.string.providers_autocomplete_hint))
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Button(onClick = vm::saveEndpoints, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.providers_save)) }
            OutlinedButton(onClick = vm::resetEndpoints, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.providers_reset)) }
        }
    }
}

@Composable
fun LicensesPage(onBack: () -> Unit) {
    val context = LocalContext.current
    MorePageScaffold(stringResource(R.string.licenses_title), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.licenses_about), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.licenses_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall)
            SectionHeader(stringResource(R.string.licenses_data))
            listOf(
                R.string.licenses_osm, R.string.licenses_openmaptiles, R.string.licenses_openfreemap,
                R.string.licenses_nominatim, R.string.licenses_osrm,
            ).forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
            TextButton(onClick = { ExternalActions.openWeb(context, ProviderCatalog.OSM_COPYRIGHT_URL) }) {
                Text(stringResource(R.string.licenses_copyright_link))
            }
            TextButton(onClick = { ExternalActions.openWeb(context, ProviderCatalog.OSM_FIX_THE_MAP_URL) }) {
                Text(stringResource(R.string.licenses_fix_map_link))
            }
            SectionHeader(stringResource(R.string.licenses_software))
            listOf(R.string.licenses_maplibre, R.string.licenses_androidx, R.string.licenses_okhttp, R.string.licenses_icons)
                .forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
fun TransferPage(state: TransferState, vm: DataTransferViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val fileName = stringResource(R.string.transfer_file_name, LocalDate.now().toString())
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.export(uri.toString())
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.readForImport(uri.toString())
    }
    val gpxFileName = stringResource(R.string.transfer_gpx_file_name, LocalDate.now().toString())
    val gpxExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        if (uri != null) vm.exportGpx(uri.toString())
    }
    val gpxImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.readGpxForImport(uri.toString())
    }
    MorePageScaffold(stringResource(R.string.transfer_title), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.transfer_intro), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = { exportLauncher.launchPicker(context, fileName) }, enabled = state != TransferState.Working, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.transfer_export))
            }
            OutlinedButton(
                onClick = { importLauncher.launchPicker(context, arrayOf("application/json", "text/plain", "application/octet-stream")) },
                enabled = state != TransferState.Working,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.transfer_import)) }
            HorizontalDivider()
            Text(stringResource(R.string.transfer_gpx_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.transfer_gpx_intro), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { gpxExportLauncher.launchPicker(context, gpxFileName) }, enabled = state != TransferState.Working, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.transfer_gpx_export))
            }
            OutlinedButton(
                onClick = { gpxImportLauncher.launchPicker(context, arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream")) },
                enabled = state != TransferState.Working,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.transfer_gpx_import)) }
            when (state) {
                TransferState.Working -> LoadingRow(stringResource(R.string.transfer_working))
                is TransferState.Exported -> Text(
                    stringResource(R.string.transfer_exported, state.favorites, state.groups, state.historyEntries),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TransferState.ExportFailed -> Text(stringResource(R.string.transfer_export_failed), color = MaterialTheme.colorScheme.error)
                TransferState.ReadFailed -> Text(stringResource(R.string.transfer_read_failed), color = MaterialTheme.colorScheme.error)
                is TransferState.Imported -> Text(
                    stringResource(
                        R.string.transfer_imported,
                        state.summary.favoritesAdded,
                        state.summary.favoritesSkipped,
                        state.summary.groupsAdded,
                        state.summary.searchHistoryAdded + state.summary.routeHistoryAdded,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                is TransferState.Invalid -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.transfer_invalid_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    state.errors.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
                is TransferState.GpxExported -> Text(
                    stringResource(R.string.transfer_gpx_exported, state.waypoints, state.tracks),
                    style = MaterialTheme.typography.bodyMedium,
                )
                is TransferState.Preview, is TransferState.GpxPreview, TransferState.Idle -> Unit
            }
        }
    }
    if (state is TransferState.GpxPreview) {
        val p = state.preview
        AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(stringResource(R.string.transfer_gpx_preview_title)) },
            text = {
                Text(
                    stringResource(R.string.transfer_gpx_preview_text, p.waypoints, p.tracks, p.trackPoints) +
                        if (p.skippedTracks > 0) "\n" + stringResource(R.string.transfer_gpx_skipped, p.skippedTracks) else "",
                )
            },
            confirmButton = { TextButton(onClick = vm::confirmGpxImport) { Text(stringResource(R.string.transfer_gpx_confirm)) } },
            dismissButton = { TextButton(onClick = vm::dismiss) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (state is TransferState.Preview) {
        val b = state.bundle
        AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(stringResource(R.string.transfer_preview_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.transfer_preview_text,
                        b.favorites.size, b.groups.size, b.shortcuts.size, b.searchHistory.size, b.routeHistory.size, state.exportedAt,
                    ),
                )
            },
            confirmButton = {
                Column {
                    TextButton(onClick = { vm.confirmImport(ImportMode.MERGE) }) { Text(stringResource(R.string.transfer_mode_merge)) }
                    TextButton(onClick = { vm.confirmImport(ImportMode.REPLACE) }) { Text(stringResource(R.string.transfer_mode_replace)) }
                }
            },
            dismissButton = { TextButton(onClick = vm::dismiss) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
