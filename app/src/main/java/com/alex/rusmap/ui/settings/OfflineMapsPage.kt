package com.alex.rusmap.ui.settings

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.offline.OfflineMapUse
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.platform.launchPicker
import com.alex.rusmap.ui.common.ConfirmDialog
import com.alex.rusmap.ui.common.RadioRow
import com.alex.rusmap.ui.common.SectionHeader
import java.util.Locale

/** MIME types a file manager may report for MBTiles (SQLite) files; the content is validated after copying anyway. */
private val MBTILES_TYPES = arrayOf("application/x-sqlite3", "application/vnd.sqlite3", "application/octet-stream", "*/*")

@Composable
fun OfflineMapsPage(state: OfflineMapsUiState, vm: OfflineMapsViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.import(uri.toString())
    }
    var confirmDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    MorePageScaffold(stringResource(R.string.offline_title), onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.offline_intro), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.offline_rights), style = MaterialTheme.typography.bodyMedium)
            val importing = state.import is OfflineImportState.Copying
            Button(onClick = { launcher.launchPicker(context, MBTILES_TYPES) }, enabled = !importing, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.offline_import))
            }
            when (val import = state.import) {
                is OfflineImportState.Copying -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val total = import.totalBytes
                    if (total != null && total > 0) {
                        LinearProgressIndicator(progress = { (import.copiedBytes.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.offline_copying, size(import.copiedBytes), size(total)), style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.offline_copying_unknown, size(import.copiedBytes)), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = vm::cancelImport) { Text(stringResource(R.string.action_cancel)) }
                }
                is OfflineImportState.Imported -> Text(stringResource(R.string.offline_imported, import.pkg.name), style = MaterialTheme.typography.bodyMedium)
                is OfflineImportState.Rejected -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.offline_rejected_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                    import.problems.forEach { problem ->
                        Text("• " + problem.replaceFirstChar { it.titlecase(Locale.forLanguageTag("ru")) } + ".", style = MaterialTheme.typography.bodySmall)
                    }
                }
                OfflineImportState.Idle -> Unit
            }

            SectionHeader(stringResource(R.string.offline_use_title))
            Column(Modifier.selectableGroup()) {
                RadioRow(stringResource(R.string.offline_use_when_offline), state.maps.use == OfflineMapUse.WHEN_OFFLINE) {
                    vm.setUse(OfflineMapUse.WHEN_OFFLINE)
                }
                RadioRow(stringResource(R.string.offline_use_always), state.maps.use == OfflineMapUse.ALWAYS) { vm.setUse(OfflineMapUse.ALWAYS) }
            }

            SectionHeader(stringResource(R.string.offline_packages_title))
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RadioRow(stringResource(R.string.offline_none), state.maps.activeId == null) { vm.select(null) }
                state.maps.packages.forEach { pkg ->
                    PackageCard(pkg, selected = state.maps.activeId == pkg.id, size = size(pkg.sizeBytes), onSelect = { vm.select(pkg.id) }) {
                        confirmDeleteId = pkg.id
                    }
                }
            }
            if (state.maps.packages.isEmpty()) {
                Text(stringResource(R.string.offline_empty), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    confirmDeleteId?.let { id -> state.maps.packages.firstOrNull { it.id == id } }?.let { pkg ->
        ConfirmDialog(
            title = stringResource(R.string.offline_delete_title),
            text = stringResource(R.string.offline_delete_text, pkg.name),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = { vm.remove(pkg.id) },
            onDismiss = { confirmDeleteId = null },
        )
    }
}

@Composable
private fun PackageCard(pkg: OfflinePackage, selected: Boolean, size: String, onSelect: () -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
            Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(pkg.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                val format = if (pkg.format.vector) {
                    stringResource(R.string.offline_format_vector)
                } else {
                    stringResource(R.string.offline_format_raster, pkg.format.key.uppercase(Locale.ROOT))
                }
                Text(
                    listOf(format, stringResource(R.string.offline_zoom, pkg.minZoom, pkg.maxZoom), size).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
                pkg.bounds?.let { b ->
                    Text(stringResource(R.string.offline_bounds, b.south, b.north, b.west, b.east), style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    stringResource(R.string.offline_attribution, pkg.attribution ?: stringResource(R.string.offline_no_attribution)),
                    style = MaterialTheme.typography.bodySmall,
                )
                pkg.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.offline_delete, pkg.name))
            }
        }
    }
}
