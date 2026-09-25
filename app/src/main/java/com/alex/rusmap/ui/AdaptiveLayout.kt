package com.alex.rusmap.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass

/** One column of floating panels over the map (phones, portrait tablets) or a side pane next to the map. */
enum class PaneLayout { SINGLE, TWO_PANE }

/** What the side pane shows in [PaneLayout.TWO_PANE]. */
enum class PaneContent { MAP_PANEL, SEARCH, ROUTE_PLANNER, TRANSIT, FAVORITES }

/**
 * Pure rules of the adaptive shell, kept free of Compose so they can be unit-tested.
 *
 * From the Material "expanded" width (840 dp, e.g. tablets in landscape) the map gets a permanent side pane for the
 * active search/place/route/favourites/transit content, so the map stays visible while working with lists. Narrower
 * windows keep the phone layout. Full-screen modes (navigation, settings, panoramas) never use the pane.
 */
object AdaptivePolicy {
    const val TWO_PANE_MIN_WIDTH_DP = 840
    val PANE_WIDTH = 400.dp

    fun layoutFor(widthDp: Int): PaneLayout = if (widthDp >= TWO_PANE_MIN_WIDTH_DP) PaneLayout.TWO_PANE else PaneLayout.SINGLE

    fun layoutFor(sizeClass: WindowSizeClass): PaneLayout =
        if (sizeClass.isWidthAtLeastBreakpoint(TWO_PANE_MIN_WIDTH_DP)) PaneLayout.TWO_PANE else PaneLayout.SINGLE

    /** Pane content for the current state, or null when the pane is not used (the phone layout applies). */
    fun paneContent(
        layout: PaneLayout,
        tab: MainTab,
        searchOpen: Boolean,
        navigationActive: Boolean,
        fullPageOpen: Boolean,
    ): PaneContent? {
        if (layout != PaneLayout.TWO_PANE || navigationActive || fullPageOpen) return null
        if (searchOpen) return PaneContent.SEARCH
        return when (tab) {
            MainTab.MAP -> PaneContent.MAP_PANEL
            MainTab.ROUTE -> PaneContent.ROUTE_PLANNER
            MainTab.TRANSIT -> PaneContent.TRANSIT
            MainTab.FAVORITES -> PaneContent.FAVORITES
            MainTab.MORE -> null
        }
    }
}

/** The layout for the current window (re-evaluated on rotation, resizing and multi-window changes). */
@Composable
fun rememberPaneLayout(): PaneLayout = AdaptivePolicy.layoutFor(currentWindowAdaptiveInfoV2().windowSizeClass)

/**
 * Map with an optional side pane. The map keeps its place in the composition in both layouts (only its start padding
 * changes), so switching layouts on rotation or window resize does not recreate the native map.
 */
@Composable
fun AdaptiveMapFrame(
    pane: (@Composable () -> Unit)?,
    paneTitle: String,
    map: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = if (pane != null) AdaptivePolicy.PANE_WIDTH else 0.dp)
                .semantics { traversalIndex = 1f }
                .testTag(MAP_AREA_TAG),
        ) { map() }
        if (pane != null) {
            Surface(
                tonalElevation = 1.dp,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .width(AdaptivePolicy.PANE_WIDTH)
                    .fillMaxHeight()
                    .semantics { this.paneTitle = paneTitle; traversalIndex = 0f }
                    .testTag(SIDE_PANE_TAG),
            ) { pane() }
        }
    }
}

const val SIDE_PANE_TAG = "side-pane"
const val MAP_AREA_TAG = "map-area"
