package com.alex.rusmap.ui.place

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.automirrored.filled.Accessible
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Streetview
import androidx.compose.material.icons.filled.TripOrigin
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.domain.format.CoordinateFormatter
import com.alex.rusmap.core.domain.format.OpeningHoursFormatter
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.ui.common.errorText
import com.alex.rusmap.ui.common.formatDistance
import com.alex.rusmap.ui.map.PlaceSheet
import com.alex.rusmap.ui.map.ReverseState

/** Actions available from the place card; all launching of other apps is done by the caller. */
interface PlaceActions {
    fun close()
    fun routeTo(place: Place)
    fun routeFrom(place: Place)
    fun save()
    fun removeFavorite()
    fun share(place: Place)
    fun copyCoordinates(text: String)
    fun openWeb(url: String)
    fun dial(phone: String)
    fun email(address: String)
    fun setShortcut(kind: ShortcutKind)
    fun retryReverse()
    fun openPanorama(place: Place)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaceCard(
    sheet: PlaceSheet,
    settings: AppSettings,
    distanceMeters: Double?,
    distanceFromMe: Boolean,
    actions: PlaceActions,
    modifier: Modifier = Modifier,
    /** In a tablet side pane the card may use the full pane height instead of a compact floating height. */
    tall: Boolean = false,
    /** How far off the user's position may be (see [com.alex.rusmap.ui.map.MapUiState.distanceUncertaintyMeters]). */
    distanceUncertaintyMeters: Double? = null,
) {
    val place = sheet.place
    var expanded by rememberSaveable(place.id) { mutableStateOf(false) }
    val fallbackTitle = stringResource(R.string.place_unnamed)
    val title = place.title(fallbackTitle)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        shadowElevation = 8.dp,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .heightIn(max = if (tall) Dp.Infinity else if (expanded) 520.dp else 320.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                    place.typeLabel?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                    val alternatives = place.names.alternatives
                    if (alternatives.isNotEmpty()) {
                        Text(alternatives.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                IconButton(onClick = actions::close) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close)) }
            }
            if (distanceMeters != null) {
                val from = stringResource(if (distanceFromMe) R.string.place_distance_from_me else R.string.place_distance_from_center)
                val distance = formatDistance(distanceMeters, settings.unitSystem)
                val uncertainty = distanceUncertaintyMeters?.takeIf { distanceFromMe }
                Text(
                    if (uncertainty != null) {
                        stringResource(R.string.place_distance_rough, distance, formatDistance(uncertainty, settings.unitSystem))
                    } else {
                        stringResource(R.string.place_distance, distance) + " " + from
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (val reverse = sheet.reverse) {
                ReverseState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.place_address_loading), style = MaterialTheme.typography.bodySmall)
                }
                ReverseState.NotFound -> Text(stringResource(R.string.place_address_not_found), style = MaterialTheme.typography.bodySmall)
                is ReverseState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.place_address_failed) + ": " + errorText(reverse.error),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = actions::retryReverse) { Text(stringResource(R.string.action_retry)) }
                }
                ReverseState.Idle -> Unit
            }
            if (sheet.origin == DataOrigin.CACHED) {
                Text(stringResource(R.string.search_from_cache), style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { actions.routeTo(place) }) {
                    Icon(Icons.Filled.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.place_route_here))
                }
                OutlinedButton(onClick = { actions.routeFrom(place) }) {
                    Icon(Icons.Filled.TripOrigin, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.place_route_from_here))
                }
                if (sheet.favorite == null) {
                    OutlinedButton(onClick = actions::save) {
                        Icon(Icons.Filled.StarBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.place_save))
                    }
                } else {
                    OutlinedButton(onClick = actions::save) {
                        Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.place_saved))
                    }
                }
                OutlinedButton(onClick = { actions.share(place) }) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_share))
                }
            }
            TextButton(onClick = { expanded = !expanded }) {
                Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text(stringResource(if (expanded) R.string.place_collapse else R.string.place_expand))
            }
            if (expanded) PlaceDetails(sheet, settings, actions)
        }
    }
}

@Composable
private fun PlaceDetails(sheet: PlaceSheet, settings: AppSettings, actions: PlaceActions) {
    val place = sheet.place
    val coordinates = CoordinateFormatter.format(place.location, settings.coordinateFormat)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider()
        (place.address?.formatted ?: place.address?.shortLine())?.let { DetailRow(Icons.Filled.Place, stringResource(R.string.place_address), it) }
        DetailRow(Icons.Filled.ContentCopy, stringResource(R.string.place_coordinates), coordinates) {
            actions.copyCoordinates(CoordinateFormatter.decimal(place.location))
        }
        place.contact.phone?.let { phone -> DetailRow(Icons.Filled.Phone, stringResource(R.string.place_phone), phone) { actions.dial(phone) } }
        place.contact.website?.let { url -> DetailRow(Icons.Filled.Language, stringResource(R.string.place_website), url) { actions.openWeb(url) } }
        place.contact.email?.let { mail -> DetailRow(Icons.Filled.Email, stringResource(R.string.place_email), mail) { actions.email(mail) } }
        place.openingHours?.let { DetailRow(Icons.Filled.AccessTime, stringResource(R.string.place_opening_hours), OpeningHoursFormatter.toRussian(it)) }
        place.wheelchair?.let { value ->
            val text = when (value) {
                "yes" -> stringResource(R.string.place_wheelchair_yes)
                "limited" -> stringResource(R.string.place_wheelchair_limited)
                "no" -> stringResource(R.string.place_wheelchair_no)
                else -> value
            }
            DetailRow(Icons.AutoMirrored.Filled.Accessible, stringResource(R.string.place_wheelchair), text)
        }
        place.cuisine?.let { DetailRow(Icons.Filled.Restaurant, stringResource(R.string.place_cuisine), it.replace(';', ',').replace('_', ' ')) }
        HorizontalDivider()
        ActionRow(Icons.Filled.Home, stringResource(R.string.place_set_home)) { actions.setShortcut(ShortcutKind.HOME) }
        ActionRow(Icons.Filled.Work, stringResource(R.string.place_set_work)) { actions.setShortcut(ShortcutKind.WORK) }
        if (settings.demoMode) ActionRow(Icons.Filled.Streetview, stringResource(R.string.place_panorama)) { actions.openPanorama(place) }
        place.osmRef?.let { ref -> ActionRow(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.place_open_osm)) { actions.openWeb(ref.browseUrl) } }
        ActionRow(Icons.Filled.Flag, stringResource(R.string.place_fix_map)) { actions.openWeb(ProviderCatalog.OSM_FIX_THE_MAP_URL) }
        if (sheet.favorite != null) {
            ActionRow(Icons.Filled.StarBorder, stringResource(R.string.place_remove_favorite)) {
                actions.removeFavorite()
            }
        }
        val source = when (place.providerId) {
            ProviderCatalog.NOMINATIM.id -> ProviderCatalog.NOMINATIM.displayName + " · " + ProviderCatalog.OSM_ATTRIBUTION
            ProviderCatalog.OVERPASS.id -> ProviderCatalog.OVERPASS.displayName + " · " + ProviderCatalog.OSM_ATTRIBUTION
            else -> null
        }
        source?.let { Text(stringResource(R.string.place_source, it), style = MaterialTheme.typography.labelSmall) }
    }
}

@Composable
private fun DetailRow(icon: ImageVector, label: String, value: String, onClick: (() -> Unit)? = null) {
    val base = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
    Row(
        modifier = if (onClick != null) base.clickable(role = Role.Button, onClickLabel = label, onClick = onClick) else base,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ActionRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Title/note/group editor used when saving a place ([isNew]) and when editing a favourite.
 *
 * The typed values survive recreation. [stateKey] saves them under fixed keys, for callers that may show the dialog
 * from another place in the composition after a rotation (null: keys follow the position, as usual).
 */
@Composable
fun FavoriteEditorDialog(
    isNew: Boolean,
    initialTitle: String,
    initialNote: String,
    initialGroupId: Long?,
    groups: List<FavoriteGroup>,
    onDismiss: () -> Unit,
    onSave: (title: String, note: String, groupId: Long?) -> Unit,
    stateKey: String? = null,
) {
    var title by rememberSaveable(key = stateKey?.let { "$it.title" }) { mutableStateOf(initialTitle) }
    var note by rememberSaveable(key = stateKey?.let { "$it.note" }) { mutableStateOf(initialNote) }
    var groupId by rememberSaveable(key = stateKey?.let { "$it.group" }) { mutableStateOf(initialGroupId) }
    val titleError = title.isBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.favorites_save_place else R.string.favorites_edit_place)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(200) },
                    label = { Text(stringResource(R.string.favorites_place_title)) },
                    isError = titleError,
                    supportingText = { if (titleError) Text(stringResource(R.string.favorites_name_required)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(2000) },
                    label = { Text(stringResource(R.string.favorites_place_note)) },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                GroupPicker(groups, groupId) { groupId = it }
            }
        },
        confirmButton = {
            TextButton(enabled = !titleError, onClick = { onSave(title.trim(), note, groupId) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun GroupPicker(groups: List<FavoriteGroup>, selected: Long?, onSelect: (Long?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val ungrouped = stringResource(R.string.favorites_ungrouped)
    val current = groups.firstOrNull { it.id == selected }?.name ?: ungrouped
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = current,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.favorites_place_group)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(ungrouped) }, onClick = {
                onSelect(null)
                open = false
            })
            groups.forEach { group ->
                DropdownMenuItem(text = { Text(group.name) }, onClick = {
                    onSelect(group.id)
                    open = false
                })
            }
        }
    }
}
