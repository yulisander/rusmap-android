package com.alex.rusmap.ui.signals

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.signal.SignalMarker
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The traffic-light symbol of a live marker: the same drawing as on the map ([TrafficLightGlyph]). */
val SIGNAL_GLYPH_WIDTH = TrafficLightGlyph.WIDTH_DP.dp
val SIGNAL_GLYPH_HEIGHT = TrafficLightGlyph.HEIGHT_DP.dp

/** A live marker: the symbol and, with a countdown, its seconds beside the lit lens. */
val SIGNAL_MARKER_WIDTH = 46.dp

/** The seconds beside the lit lens: from the free corner of the symbol on. */
private val PILL_X = 18.dp
private val PILL_HEIGHT = 18.dp
private val PILL_MIN_WIDTH = 22.dp

/** How far before the intersection (along the approach) and to the right of it a marker is drawn. */
private val MARKER_BACK = 30.dp
private val MARKER_SIDE = 26.dp

/** Markers closer together than this on screen: only the nearer intersection's is drawn. */
private val MARKER_SPACING = 44.dp

/** Metres back along the approach used to find its direction on screen. */
private const val APPROACH_PROBE_METERS = 30.0

/** Fill and digit colours of a phase: white digits on red and green, dark ones on yellow (contrast ≥ 4.5:1). */
internal fun phaseColors(phase: SignalPhase): Pair<Color, Color> = when (phase) {
    SignalPhase.RED -> Color(0xFFD32F2F) to Color.White
    SignalPhase.YELLOW -> Color(0xFFF9A825) to Color(0xFF212121)
    SignalPhase.GREEN -> Color(0xFF2E7D32) to Color.White
}

/**
 * One live marker: the traffic-light symbol with only the lens of the reported phase lit (the other two dimmed) and,
 * when the source gives a countdown, the seconds left beside that lens — nothing else. The colour is not the only
 * channel: the lit lens has its place (red at the top, green at the bottom), and TalkBack reads [description]
 * («Светофор впереди: красный, 12 секунд»). The digits keep their size with large fonts (like the map's own labels), so
 * that the marker stays compact.
 */
@Composable
fun SignalCountdownMarker(marker: SignalMarker, description: String, modifier: Modifier = Modifier) {
    val kind = TrafficLightGlyph.Kind.VEHICLE
    val lensY = TrafficLightGlyph.lensCenters(kind)[TrafficLightGlyph.litLensIndex(kind, marker.phase)].dp
    val density = LocalDensity.current
    Box(modifier.size(SIGNAL_MARKER_WIDTH, SIGNAL_GLYPH_HEIGHT).clearAndSetSemantics { contentDescription = description }) {
        Canvas(Modifier.size(SIGNAL_GLYPH_WIDTH, SIGNAL_GLYPH_HEIGHT)) {
            drawIntoCanvas { TrafficLightGlyph.draw(it.nativeCanvas, density.density, TrafficLightGlyph.State.Lit(marker.phase), kind) }
        }
        marker.secondsLeft?.let { seconds ->
            val (fill, digits) = phaseColors(marker.phase)
            val pill = RoundedCornerShape(50)
            Box(
                Modifier
                    .offset(x = PILL_X, y = lensY - PILL_HEIGHT / 2)
                    .height(PILL_HEIGHT)
                    .widthIn(min = PILL_MIN_WIDTH)
                    .shadow(2.dp, pill)
                    .background(fill, pill)
                    .border(1.5.dp, Color.White, pill)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                val size = with(density) { (if (seconds >= 100) 9.dp else 11.dp).toSp() }
                Text(
                    text = seconds.toString(),
                    color = digits,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    // Tight line (no font padding): the digits sit in the middle of the small pill, not cut at its edge.
                    style = TextStyle(
                        fontSize = size,
                        lineHeight = size,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                    ),
                )
            }
        }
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
        // The housing's centre is the marker's place; the seconds stick out to its right.
        val anchorX = with(density) { TrafficLightGlyph.ANCHOR_X_DP.dp.toPx() }
        val anchorY = with(density) { SIGNAL_GLYPH_HEIGHT.toPx() / 2 }
        val half = with(density) { SIGNAL_MARKER_WIDTH.toPx() / 2 }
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
                modifier = Modifier.offset { IntOffset((center.x - anchorX).roundToInt(), (center.y - anchorY).roundToInt()) },
            )
        }
    }
}

/** At most this many OpenStreetMap lights get an accessibility node (the nearest to the centre of the map). */
private const val MAX_STATIC_SEMANTICS = 20

/** A node covers the symbol, which stands on its point by the foot of its post (see [TrafficLightGlyph]). */
private val STATIC_NODE_WIDTH = 24.dp
private val STATIC_NODE_HEIGHT = 36.dp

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
        val half = with(density) { STATIC_NODE_WIDTH.toPx() / 2 }
        val nodeHeight = with(density) { STATIC_NODE_HEIGHT.toPx() }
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
                        .offset { IntOffset((at.x - half).roundToInt(), (at.y - nodeHeight).roundToInt()) }
                        .size(STATIC_NODE_WIDTH, STATIC_NODE_HEIGHT)
                        .semantics { contentDescription = description },
                )
            }
        }
    }
}

/** The OpenStreetMap symbol as drawn on the map (legend, cards, the map's status): no colour, no time, a «?». */
@Composable
fun StaticSignalIcon(modifier: Modifier = Modifier, kind: TrafficLightGlyph.Kind = TrafficLightGlyph.Kind.VEHICLE, scale: Float = 1f) {
    Canvas(modifier.size(SIGNAL_GLYPH_WIDTH * scale, SIGNAL_GLYPH_HEIGHT * scale)) {
        drawIntoCanvas { TrafficLightGlyph.draw(it.nativeCanvas, density * scale, TrafficLightGlyph.State.Unknown, kind) }
    }
}
