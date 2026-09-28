package com.alex.rusmap.ui.signals

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.ui.map.MapOverlays
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Diameter of a countdown marker: room for two digits, small enough not to hide the street. */
val SIGNAL_MARKER_SIZE = 30.dp

/** How far before the intersection (along the approach) and to the right of it a marker is drawn. */
private val MARKER_BACK = 26.dp
private val MARKER_SIDE = 22.dp

/** Markers closer together than this on screen: only the nearer intersection's is drawn. */
private val MARKER_SPACING = 34.dp

/** Metres back along the approach used to find its direction on screen. */
private const val APPROACH_PROBE_METERS = 30.0

/** Fill and digit colours of a phase: white digits on red and green, dark ones on yellow (contrast ≥ 4.5:1). */
internal fun phaseColors(phase: SignalPhase): Pair<Color, Color> = when (phase) {
    SignalPhase.RED -> Color(0xFFD32F2F) to Color.White
    SignalPhase.YELLOW -> Color(0xFFF9A825) to Color(0xFF212121)
    SignalPhase.GREEN -> Color(0xFF2E7D32) to Color.White
}

/**
 * One compact countdown: the phase as the colour of a circle and only the seconds left inside it. The colour is not the
 * only channel: TalkBack reads [description] («Светофор впереди: красный, 12 секунд»). The digits keep their size with
 * large fonts (like the map's own labels), so that the marker stays compact.
 */
@Composable
fun SignalCountdownMarker(marker: SignalMarker, description: String, modifier: Modifier = Modifier) {
    val (fill, digits) = phaseColors(marker.phase)
    val density = LocalDensity.current
    Box(
        modifier
            .size(SIGNAL_MARKER_SIZE)
            .shadow(3.dp, CircleShape)
            .background(fill, CircleShape)
            .border(2.dp, Color.White, CircleShape)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = marker.secondsLeft.toString(),
            color = digits,
            fontSize = with(density) { (if (marker.secondsLeft >= 100) 10.dp else 13.dp).toSp() },
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/**
 * Screen centre of a marker: before the intersection on the user's approach and to its right (traffic keeps right in
 * Korea), so that it covers neither the junction and the route through it nor the labels at its centre.
 * [intersection] and [approach] (a point back along the approach) are screen positions in pixels.
 */
internal fun markerCenter(intersection: Offset, approach: Offset, backPx: Float, sidePx: Float): Offset {
    val dx = intersection.x - approach.x
    val dy = intersection.y - approach.y
    val length = hypot(dx, dy)
    if (length < 1f) return intersection
    val travelX = dx / length
    val travelY = dy / length
    // The right-hand side of the direction of travel (screen y grows downwards).
    val rightX = -travelY
    val rightY = travelX
    return Offset(intersection.x - travelX * backPx + rightX * sidePx, intersection.y - travelY * backPx + rightY * sidePx)
}

/**
 * The markers that fit: nearest intersections first, each at least [spacingPx] from those already placed, and only on
 * the map (with a margin of [marginPx]).
 */
internal fun placeMarkers(
    markers: List<SignalMarker>,
    centerOf: (SignalMarker) -> Offset?,
    width: Float,
    height: Float,
    spacingPx: Float,
    marginPx: Float,
): List<Pair<SignalMarker, Offset>> {
    val placed = mutableListOf<Pair<SignalMarker, Offset>>()
    for (marker in markers.sortedBy { it.distanceMeters }) {
        val center = centerOf(marker) ?: continue
        if (center.x < marginPx || center.y < marginPx || center.x > width - marginPx || center.y > height - marginPx) continue
        if (placed.any { (_, other) -> hypot(other.x - center.x, other.y - center.y) < spacingPx }) continue
        placed += marker to center
    }
    return placed
}

/**
 * Countdown markers over the native map. [project] turns a map position into pixels of the map view; [cameraVersion]
 * changes with every camera move so that the markers follow the map.
 */
@Composable
fun SignalMarkersOverlay(
    markers: List<SignalMarker>,
    cameraVersion: Int,
    project: (GeoPoint) -> Offset?,
    describe: (SignalMarker) -> String,
    modifier: Modifier = Modifier,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    Box(modifier.fillMaxSize().onSizeChanged { size = it }) {
        if (size == IntSize.Zero || markers.isEmpty()) return@Box
        val half = with(density) { SIGNAL_MARKER_SIZE.toPx() / 2 }
        // Placed again after every camera move (and when the markers or the map size change).
        val placed = remember(markers, cameraVersion, size, density) {
            placeMarkers(
                markers = markers,
                centerOf = { marker ->
                    val at = project(marker.location) ?: return@placeMarkers null
                    val back = project(GeoMath.destination(marker.location, marker.travelBearingDegrees + 180.0, APPROACH_PROBE_METERS))
                        ?: return@placeMarkers at
                    with(density) { markerCenter(at, back, MARKER_BACK.toPx(), MARKER_SIDE.toPx()) }
                },
                width = size.width.toFloat(),
                height = size.height.toFloat(),
                spacingPx = with(density) { MARKER_SPACING.toPx() },
                marginPx = half,
            )
        }
        placed.forEach { (marker, center) ->
            SignalCountdownMarker(
                marker = marker,
                description = describe(marker),
                modifier = Modifier.offset { IntOffset((center.x - half).roundToInt(), (center.y - half).roundToInt()) },
            )
        }
    }
}

/** At most this many OpenStreetMap lights get an accessibility node (the nearest to the centre of the map). */
private const val MAX_STATIC_SEMANTICS = 20
private val STATIC_NODE_SIZE = 24.dp

/**
 * Accessibility for the OpenStreetMap traffic lights, which the map draws itself: invisible nodes over the nearest
 * [MAX_STATIC_SEMANTICS] of them, placed again whenever the camera comes to rest ([idleVersion]), so that TalkBack can
 * find them by touch — one per symbol: lights closer on screen than a node's size (drawn as one) share the node of the
 * one nearest to the centre. [describe] gets the light and the centre of the map (where it is from there tells the
 * lights apart). They draw nothing and take no touches.
 */
@Composable
fun StaticSignalSemantics(
    signals: List<StaticSignal>,
    idleVersion: Int,
    center: () -> GeoPoint?,
    project: (GeoPoint) -> Offset?,
    describe: (StaticSignal, GeoPoint?) -> String,
    modifier: Modifier = Modifier,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val currentDescribe by rememberUpdatedState(describe)
    Box(modifier.fillMaxSize().onSizeChanged { size = it }) {
        if (size == IntSize.Zero) return@Box
        val half = with(density) { STATIC_NODE_SIZE.toPx() / 2 }
        val nodes = remember(signals, idleVersion, size, density) {
            val from = center()
            val placed = mutableListOf<Triple<StaticSignal, Offset, String>>()
            for (signal in signals.sortedBy { signal -> from?.let { GeoMath.distanceMeters(it, signal.location) } ?: 0.0 }) {
                if (placed.size == MAX_STATIC_SEMANTICS) break
                val at = project(signal.location)
                    ?.takeIf { it.x in 0f..size.width.toFloat() && it.y in 0f..size.height.toFloat() } ?: continue
                if (placed.any { (_, other) -> hypot(other.x - at.x, other.y - at.y) < 2 * half }) continue
                placed += Triple(signal, at, currentDescribe(signal, from))
            }
            placed
        }
        nodes.forEach { (signal, at, description) ->
            key(signal.id) {
                Box(
                    Modifier
                        .offset { IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt()) }
                        .size(STATIC_NODE_SIZE)
                        .semantics { contentDescription = description },
                )
            }
        }
    }
}

/** The OpenStreetMap traffic-light symbol as drawn on the map (for the legend): no colour, no time. */
@Composable
fun StaticSignalIcon(modifier: Modifier = Modifier) {
    Canvas(modifier.size(width = 13.dp, height = 27.dp)) {
        val edge = 1.5.dp.toPx()
        val radius = 4.dp.toPx()
        drawRoundRect(Color(MapOverlays.STATIC_SIGNAL_BODY), topLeft = Offset(edge, edge), size = Size(size.width - 2 * edge, size.height - 2 * edge), cornerRadius = CornerRadius(radius))
        drawRoundRect(Color.White, topLeft = Offset(edge, edge), size = Size(size.width - 2 * edge, size.height - 2 * edge), cornerRadius = CornerRadius(radius), style = Stroke(edge))
        listOf(0.26f, 0.5f, 0.74f).forEach { f ->
            drawCircle(Color(MapOverlays.STATIC_SIGNAL_LAMP), radius = 2.6.dp.toPx(), center = Offset(size.width / 2, size.height * f))
        }
    }
}
