package com.alex.rusmap.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/** Map height covered by floating overlays at the top and at the bottom, in pixels. */
internal data class ObscuredPx(val top: Float, val bottom: Float)

/**
 * How much of [area] (root coordinates) the overlays cover: from its top down to [topOverlayBottom], and from the highest
 * of [bottomOverlayTops] down to its bottom. Missing overlays cover nothing.
 */
internal fun obscured(area: Rect, topOverlayBottom: Float?, bottomOverlayTops: List<Float?>): ObscuredPx {
    if (area.height <= 0f) return ObscuredPx(0f, 0f)
    val top = (topOverlayBottom?.minus(area.top) ?: 0f).coerceIn(0f, area.height)
    val coveredFrom = bottomOverlayTops.filterNotNull().minOrNull()
    val bottom = (coveredFrom?.let { area.bottom - it } ?: 0f).coerceIn(0f, area.height)
    return ObscuredPx(top, bottom)
}

/**
 * Positions of the overlays floating over one map screen: the card or bar at the top, the panel at the bottom and the
 * scale bar/attribution above it. Camera fits use them to keep routes and results out from under the overlays.
 */
@Stable
internal class ObscuredTracker {
    var area by mutableStateOf(Rect.Zero)
    var topOverlayBottom by mutableStateOf<Float?>(null)
    var panelTop by mutableStateOf<Float?>(null)
    var chromeTop by mutableStateOf<Float?>(null)

    fun onChromeTop(top: Float) {
        chromeTop = top
    }
}

/** The area (usually the map screen) in which [tracker] measures its overlays. */
internal fun Modifier.obscuredArea(tracker: ObscuredTracker): Modifier = onGloballyPositioned { tracker.area = it.boundsInRoot() }

/** An overlay covering the top of the map down to its bottom edge. */
internal fun Modifier.obscuresTop(tracker: ObscuredTracker): Modifier =
    onGloballyPositioned { tracker.topOverlayBottom = it.boundsInRoot().bottom }

/** A panel covering the bottom of the map up to its top edge. */
internal fun Modifier.obscuresBottom(tracker: ObscuredTracker): Modifier = onGloballyPositioned { tracker.panelTop = it.boundsInRoot().top }

/**
 * Reports the heights [tracker]'s overlays cover (dp) whenever they change. [topShown]/[panelShown] false ignore an
 * overlay that is currently not composed (its last position would be stale).
 */
@Composable
internal fun ReportObscured(tracker: ObscuredTracker, topShown: Boolean, panelShown: Boolean, onChange: (top: Dp, bottom: Dp) -> Unit) {
    val density = LocalDensity.current
    val covered = obscured(
        tracker.area,
        tracker.topOverlayBottom.takeIf { topShown },
        listOf(tracker.panelTop.takeIf { panelShown }, tracker.chromeTop),
    )
    LaunchedEffect(covered, tracker.area.height > 0f) {
        if (tracker.area.height <= 0f) return@LaunchedEffect
        with(density) { onChange(covered.top.toDp(), covered.bottom.toDp()) }
    }
}
