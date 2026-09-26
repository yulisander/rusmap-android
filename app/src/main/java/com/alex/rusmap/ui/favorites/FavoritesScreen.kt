package com.alex.rusmap.ui.favorites

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.ui.common.ConfirmDialog
import com.alex.rusmap.ui.common.EmptyState
import com.alex.rusmap.ui.common.colorLabelRes
import com.alex.rusmap.ui.common.icon
import com.alex.rusmap.ui.common.iconLabelRes
import com.alex.rusmap.ui.place.FavoriteEditorDialog

interface FavoritesActions {
    fun showOnMap(favorite: FavoritePlace)
    fun routeTo(favorite: FavoritePlace)
    fun showShortcut(shortcut: Shortcut)
    fun routeToShortcut(shortcut: Shortcut)
}

@Composable
fun FavoritesScreen(state: FavoritesUiState, vm: FavoritesViewModel, actions: FavoritesActions) {
    // Open dialogs survive recreation (rotation, process death), saved by id under fixed keys: a phone turned to
    // landscape also moves this screen from the full-screen tab into the side pane, where position-based keys differ.
    var groupEditor by rememberSaveable(key = "favorites.groupEditor", stateSaver = GroupEditorTargetSaver) {
        mutableStateOf<GroupEditorTarget?>(null)
    }
    var editingId by rememberSaveable(key = "favorites.editing") { mutableStateOf<Long?>(null) }
    var deletingGroupId by rememberSaveable(key = "favorites.deletingGroup") { mutableStateOf<Long?>(null) }
    val groupsById = state.groups.associateBy { it.id }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(
                stringResource(R.string.favorites_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(16.dp).semantics { heading() },
            )
        }
        item { ShortcutsRow(state.shortcuts, actions, onClear = vm::clearShortcut) }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = state.filter == GroupFilter.All,
                        onClick = { vm.selectFilter(GroupFilter.All) },
                        label = { Text(stringResource(R.string.favorites_all)) },
                    )
                }
                item {
                    FilterChip(
                        selected = state.filter == GroupFilter.Ungrouped,
                        onClick = { vm.selectFilter(GroupFilter.Ungrouped) },
                        label = { Text(stringResource(R.string.favorites_ungrouped)) },
                    )
                }
                items(state.groups, key = { it.id }) { group ->
                    FilterChip(
                        selected = state.filter == GroupFilter.Group(group.id),
                        onClick = { vm.selectFilter(GroupFilter.Group(group.id)) },
                        label = { Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(group.icon.icon(), contentDescription = null, tint = Color(group.color.argb), modifier = Modifier.size(18.dp)) },
                    )
                }
                item {
                    AssistChip(
                        onClick = { groupEditor = GroupEditorTarget(null) },
                        label = { Text(stringResource(R.string.favorites_new_group)) },
                        leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    )
                }
            }
        }
        val selectedGroup = (state.filter as? GroupFilter.Group)?.let { groupsById[it.id] }
        if (selectedGroup != null) {
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { groupEditor = GroupEditorTarget(selectedGroup.id) }) {
                        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.favorites_edit_group))
                    }
                    TextButton(onClick = { deletingGroupId = selectedGroup.id }) {
                        Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.favorites_delete_group))
                    }
                }
            }
        }
        item {
            Text(
                stringResource(R.string.favorites_count, state.favorites.size),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        if (state.loaded && state.favorites.isEmpty()) {
            item {
                EmptyState(Icons.Filled.StarBorder, stringResource(R.string.favorites_empty_title), stringResource(R.string.favorites_empty_text))
            }
        }
        items(state.favorites, key = { it.id }) { favorite ->
            FavoriteRow(
                favorite = favorite,
                group = favorite.groupId?.let { groupsById[it] },
                onShow = { actions.showOnMap(favorite) },
                onRoute = { actions.routeTo(favorite) },
                onEdit = { editingId = favorite.id },
                onDelete = { vm.deleteFavorite(favorite) },
            )
            HorizontalDivider()
        }
    }
    // After process death the dialogs wait for the lists to load; a place or group that is gone shows none.
    groupEditor?.let { target ->
        val group = target.groupId?.let { groupsById[it] }
        if (target.groupId == null || group != null) {
            GroupEditorDialog(
                initial = group,
                stateKey = "favorites.group.${target.groupId ?: "new"}",
                onDismiss = { groupEditor = null },
                onSave = { name, color, icon ->
                    if (group == null) vm.createGroup(name, color, icon) else vm.updateGroup(group.copy(name = name, color = color, icon = icon))
                    groupEditor = null
                },
            )
        }
    }
    editingId?.let { id -> state.favorites.firstOrNull { it.id == id } }?.let { favorite ->
        FavoriteEditorDialog(
            isNew = false,
            initialTitle = favorite.title,
            initialNote = favorite.note,
            initialGroupId = favorite.groupId,
            groups = state.groups,
            onDismiss = { editingId = null },
            onSave = { title, note, groupId ->
                vm.updateFavorite(favorite.copy(title = title, note = note, groupId = groupId))
                editingId = null
            },
            stateKey = "favorites.edit.${favorite.id}",
        )
    }
    deletingGroupId?.let { groupsById[it] }?.let { group ->
        ConfirmDialog(
            title = stringResource(R.string.favorites_delete_group),
            text = stringResource(R.string.favorites_delete_group_confirm, group.name),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = { vm.deleteGroup(group) },
            onDismiss = { deletingGroupId = null },
        )
    }
}

/** The group dialog: a new group (no id) or the group with [groupId]. */
private data class GroupEditorTarget(val groupId: Long?)

/** Saves the target as "new" or the group id. */
private val GroupEditorTargetSaver: Saver<GroupEditorTarget?, String> = Saver(
    save = { target -> target?.let { it.groupId?.toString() ?: "new" } },
    restore = { saved -> if (saved == "new") GroupEditorTarget(null) else saved.toLongOrNull()?.let { GroupEditorTarget(it) } },
)

@Composable
private fun ShortcutsRow(shortcuts: Map<ShortcutKind, Shortcut>, actions: FavoritesActions, onClear: (ShortcutKind) -> Unit) {
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShortcutKind.entries.forEach { kind ->
            val shortcut = shortcuts[kind]
            val label = stringResource(if (kind == ShortcutKind.HOME) R.string.shortcut_home else R.string.shortcut_work)
            Card(
                onClick = { shortcut?.let(actions::showShortcut) },
                enabled = shortcut != null,
                modifier = Modifier.weight(1f),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (kind == ShortcutKind.HOME) Icons.Filled.Home else Icons.Filled.Work, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        if (shortcut != null) {
                            IconButton(onClick = { actions.routeToShortcut(shortcut) }) {
                                Icon(Icons.Filled.Directions, contentDescription = stringResource(R.string.favorites_route_to) + ": " + label)
                            }
                        }
                    }
                    if (shortcut == null) {
                        Text(stringResource(R.string.shortcut_not_set), style = MaterialTheme.typography.bodySmall)
                    } else {
                        // The place and its address; older versions stored the label («Дом») as the title.
                        val place = shortcut.title.takeIf { it.isNotBlank() && it != label }
                        Text(
                            listOfNotNull(place, shortcut.address).distinct().joinToString(" · ").ifEmpty { label },
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = { onClear(kind) }) { Text(stringResource(R.string.shortcut_clear)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteRow(
    favorite: FavoritePlace,
    group: FavoriteGroup?,
    onShow: () -> Unit,
    onRoute: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.favorites_show_on_map), onClick = onShow)
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = group?.color?.argb?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
        Box(Modifier.size(36.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(group?.icon?.icon() ?: GroupIcon.STAR.icon(), contentDescription = null, tint = color)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(favorite.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val secondary = listOfNotNull(group?.name, favorite.typeLabel, favorite.address).joinToString(" · ")
            if (secondary.isNotEmpty()) Text(secondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (favorite.note.isNotBlank()) {
                Text(favorite.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onRoute) { Icon(Icons.Filled.Directions, contentDescription = stringResource(R.string.favorites_route_to)) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.favorites_show_on_map)) },
                    leadingIcon = { Icon(Icons.Filled.Map, contentDescription = null) },
                    onClick = {
                        menu = false
                        onShow()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_edit)) },
                    leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                    onClick = {
                        menu = false
                        onEdit()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_delete)) },
                    leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                    onClick = {
                        menu = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupEditorDialog(
    initial: FavoriteGroup?,
    onDismiss: () -> Unit,
    onSave: (String, GroupColor, GroupIcon) -> Unit,
    stateKey: String? = null,
) {
    // Fixed keys ([stateKey]) keep the typed values when the dialog comes back elsewhere, see FavoriteEditorDialog.
    var name by rememberSaveable(key = stateKey?.let { "$it.name" }) { mutableStateOf(initial?.name.orEmpty()) }
    var color by rememberSaveable(key = stateKey?.let { "$it.color" }) { mutableStateOf(initial?.color ?: GroupColor.TEAL) }
    var icon by rememberSaveable(key = stateKey?.let { "$it.icon" }) { mutableStateOf(initial?.icon ?: GroupIcon.STAR) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.favorites_new_group else R.string.favorites_edit_group)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text(stringResource(R.string.favorites_group_name)) },
                    isError = name.isBlank(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.favorites_group_color), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GroupColor.entries.forEach { option ->
                        val label = stringResource(colorLabelRes(option))
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(option.argb))
                                .border(if (option == color) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                .selectable(selected = option == color, role = Role.RadioButton) { color = option }
                                .semantics { contentDescription = label },
                        )
                    }
                }
                Text(stringResource(R.string.favorites_group_icon), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GroupIcon.entries.forEach { option ->
                        val label = stringResource(iconLabelRes(option))
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(if (option == icon) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                                .selectable(selected = option == icon, role = Role.RadioButton) { icon = option }
                                .semantics { contentDescription = label },
                            contentAlignment = Alignment.Center,
                        ) { Icon(option.icon(), contentDescription = null) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim(), color, icon) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
