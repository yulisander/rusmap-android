package com.alex.rusmap.ui.indoor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.IndoorBuilding
import com.alex.rusmap.core.domain.model.IndoorRoomKind
import com.alex.rusmap.ui.common.DemoBadge
import com.alex.rusmap.ui.common.ProviderRequiredCard
import com.alex.rusmap.ui.settings.MorePageScaffold

/** Indoor floor plans: provider-required, or a fictional demo building in demo mode. */
@Composable
fun IndoorScreen(availability: FeatureAvailability, buildings: List<IndoorBuilding>, onEnableDemo: () -> Unit, onBack: () -> Unit) {
    MorePageScaffold(stringResource(R.string.indoor_title), onBack) {
        val building = buildings.firstOrNull()
        if (availability == FeatureAvailability.ProviderRequired || building == null) {
            Column(Modifier.padding(16.dp)) {
                ProviderRequiredCard(text = stringResource(R.string.indoor_provider_required_text), onEnableDemo = onEnableDemo)
            }
        } else {
            FloorPlan(building)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FloorPlan(building: IndoorBuilding) {
    var floorIndex by rememberSaveable { mutableIntStateOf(building.floors.indexOfFirst { it.level == 1 }.coerceAtLeast(0)) }
    var selectedRoom by rememberSaveable { mutableStateOf<String?>(null) }
    val floor = building.floors[floorIndex]
    val measurer = rememberTextMeasurer()
    val outline = MaterialTheme.colorScheme.outline
    val labelColor = Color(0xFF1B1B1B)
    // Plan labels are drawn at a fixed physical size so they keep fitting their rooms at any font scale;
    // the scalable, accessible names are in the room list below the plan.
    val labelSize = with(LocalDensity.current) { 11.dp.toSp() }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(building.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            DemoBadge()
        }
        Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.indoor_demo_notice), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
        }
        PrimaryTabRow(selectedTabIndex = floorIndex) {
            building.floors.forEachIndexed { index, f ->
                Tab(selected = index == floorIndex, onClick = {
                    floorIndex = index
                    selectedRoom = null
                }, text = { Text(f.name) })
            }
        }
        Box(Modifier.padding(16.dp)) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio((building.widthMeters / building.depthMeters).toFloat())
                    .clearAndSetSemantics { }
                    .pointerInput(floor) {
                        detectTapGestures { tap ->
                            val scale = size.width / building.widthMeters
                            selectedRoom = floor.rooms.firstOrNull { r ->
                                tap.x in (r.x * scale).toFloat()..((r.x + r.width) * scale).toFloat() &&
                                    tap.y in (r.y * scale).toFloat()..((r.y + r.height) * scale).toFloat()
                            }?.id
                        }
                    },
            ) {
                val scale = (size.width / building.widthMeters).toFloat()
                drawRect(Color(0xFFF5F5F5), size = size)
                floor.rooms.forEach { room ->
                    val topLeft = Offset(room.x.toFloat() * scale, room.y.toFloat() * scale)
                    val roomSize = Size(room.width.toFloat() * scale, room.height.toFloat() * scale)
                    drawRect(kindColor(room.kind).copy(alpha = if (room.id == selectedRoom) 0.9f else 0.55f), topLeft, roomSize)
                    drawRect(outline, topLeft, roomSize, style = Stroke(width = if (room.id == selectedRoom) 6f else 2f))
                    val layout = measurer.measure(room.name, style = TextStyle(fontSize = labelSize, color = labelColor))
                    if (layout.size.width < roomSize.width && layout.size.height < roomSize.height) {
                        drawText(layout, topLeft = topLeft + Offset((roomSize.width - layout.size.width) / 2, (roomSize.height - layout.size.height) / 2))
                    }
                }
            }
        }
        Text(
            stringResource(R.string.indoor_rooms),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
        )
        floor.rooms.forEach { room ->
            val kind = stringResource(kindLabel(room.kind))
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .selectable(selected = room.id == selectedRoom, role = Role.RadioButton) { selectedRoom = room.id }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(16.dp)) { drawRect(kindColor(room.kind)) }
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.indoor_room_item, room.name, kind), style = MaterialTheme.typography.bodyLarge)
            }
        }
        selectedRoom?.let { id ->
            floor.rooms.firstOrNull { it.id == id }?.let { room ->
                Text(
                    stringResource(R.string.indoor_room_selected, room.name),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        Text(stringResource(R.string.indoor_legend), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(16.dp))
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IndoorRoomKind.entries.forEach { kind ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(14.dp)) { drawRect(kindColor(kind)) }
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(kindLabel(kind)), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Spacer(Modifier.size(24.dp))
    }
}

private fun kindColor(kind: IndoorRoomKind): Color = when (kind) {
    IndoorRoomKind.SHOP -> Color(0xFF64B5F6)
    IndoorRoomKind.FOOD -> Color(0xFFFFB74D)
    IndoorRoomKind.SERVICE -> Color(0xFF81C784)
    IndoorRoomKind.TOILET -> Color(0xFFBA68C8)
    IndoorRoomKind.ELEVATOR -> Color(0xFF90A4AE)
    IndoorRoomKind.STAIRS -> Color(0xFFA1887F)
    IndoorRoomKind.ENTRANCE -> Color(0xFFE57373)
    IndoorRoomKind.CORRIDOR -> Color(0xFFE0E0E0)
    IndoorRoomKind.OTHER -> Color(0xFFBDBDBD)
}

private fun kindLabel(kind: IndoorRoomKind): Int = when (kind) {
    IndoorRoomKind.SHOP -> R.string.indoor_kind_shop
    IndoorRoomKind.FOOD -> R.string.indoor_kind_food
    IndoorRoomKind.SERVICE -> R.string.indoor_kind_service
    IndoorRoomKind.TOILET -> R.string.indoor_kind_toilet
    IndoorRoomKind.ELEVATOR -> R.string.indoor_kind_elevator
    IndoorRoomKind.STAIRS -> R.string.indoor_kind_stairs
    IndoorRoomKind.ENTRANCE -> R.string.indoor_kind_entrance
    IndoorRoomKind.CORRIDOR -> R.string.indoor_kind_corridor
    IndoorRoomKind.OTHER -> R.string.indoor_kind_other
}
