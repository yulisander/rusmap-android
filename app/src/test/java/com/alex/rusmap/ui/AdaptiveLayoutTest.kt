package com.alex.rusmap.ui

import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.testing.FakeFavoritesRepository
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.core.domain.testing.FakeShortcutsRepository
import com.alex.rusmap.core.domain.testing.testPlace
import com.alex.rusmap.testing.FakeLocationSource
import com.alex.rusmap.testing.FakeOfflineMaps
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.FakeStyleSource
import com.alex.rusmap.ui.map.MapUiState
import com.alex.rusmap.ui.map.MapViewModel
import com.alex.rusmap.ui.map.PlaceSheet
import com.alex.rusmap.ui.place.PlaceActions
import com.alex.rusmap.ui.theme.RusMapTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tablet two-pane shell: layout rules, window-size wiring, pane semantics and phone behaviour. */
@RunWith(AndroidJUnit4::class)
class AdaptiveLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `width breakpoints choose the layout`() {
        assertEquals(PaneLayout.SINGLE, AdaptivePolicy.layoutFor(360))
        assertEquals(PaneLayout.SINGLE, AdaptivePolicy.layoutFor(600))
        assertEquals(PaneLayout.SINGLE, AdaptivePolicy.layoutFor(839))
        assertEquals(PaneLayout.TWO_PANE, AdaptivePolicy.layoutFor(840))
        assertEquals(PaneLayout.TWO_PANE, AdaptivePolicy.layoutFor(1280))
    }

    @Test
    fun `pane content follows the tab while full-screen modes and phones keep their layout`() {
        fun pane(tab: MainTab, search: Boolean = false, navigation: Boolean = false, fullPage: Boolean = false, layout: PaneLayout = PaneLayout.TWO_PANE) =
            AdaptivePolicy.paneContent(layout, tab, search, navigation, fullPage)
        assertEquals(PaneContent.MAP_PANEL, pane(MainTab.MAP))
        assertEquals(PaneContent.ROUTE_PLANNER, pane(MainTab.ROUTE))
        assertEquals(PaneContent.TRANSIT, pane(MainTab.TRANSIT))
        assertEquals(PaneContent.FAVORITES, pane(MainTab.FAVORITES))
        assertNull(pane(MainTab.MORE), "settings stay full screen")
        assertEquals(PaneContent.SEARCH, pane(MainTab.ROUTE, search = true), "search (also picking a route point) opens in the pane")
        assertNull(pane(MainTab.MAP, navigation = true), "navigation uses the whole screen")
        assertNull(pane(MainTab.FAVORITES, fullPage = true), "panoramas and indoor plans use the whole screen")
        MainTab.entries.forEach { tab -> assertNull(pane(tab, search = true, layout = PaneLayout.SINGLE), "phones keep the floating panels") }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `expanded windows get the two-pane layout`() {
        var layout: PaneLayout? = null
        compose.setContent { layout = rememberPaneLayout() }
        compose.waitForIdle()
        assertEquals(PaneLayout.TWO_PANE, layout)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `phone windows keep the single layout`() {
        var layout: PaneLayout? = null
        compose.setContent { layout = rememberPaneLayout() }
        compose.waitForIdle()
        assertEquals(PaneLayout.SINGLE, layout)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `the side pane is announced as a pane and sits left of the map`() {
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                AdaptiveMapFrame(pane = { Text("Содержимое панели") }, paneTitle = "Карта: поиск и места", map = { Text("Карта") })
            }
        }
        compose.onNodeWithTag(SIDE_PANE_TAG)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Карта: поиск и места"))
            .assertWidthIsEqualTo(AdaptivePolicy.PANE_WIDTH)
        compose.onNodeWithTag(MAP_AREA_TAG).assertLeftPositionInRootIsEqualTo(AdaptivePolicy.PANE_WIDTH)
        compose.onNodeWithText("Содержимое панели").assertIsDisplayed()
        compose.onNodeWithText("Карта").assertIsDisplayed()
    }

    @Test
    fun `without a pane the map uses the whole width`() {
        compose.setContent { RusMapTheme(darkTheme = false) { AdaptiveMapFrame(pane = null, paneTitle = "", map = { Text("Карта") }) } }
        compose.onNodeWithTag(SIDE_PANE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MAP_AREA_TAG).assertLeftPositionInRootIsEqualTo(0.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `the map pane holds search, categories and the place card`() {
        val vm = MapViewModel(
            FakeSettingsRepository(), FakeFavoritesRepository(), FakeShortcutsRepository(), FakeProviderSource(), FakeStyleSource(),
            FakeLocationSource(), flowOf(true), FakeOfflineMaps(), androidx.lifecycle.SavedStateHandle(), elapsedRealtimeClock = { 0L },
        ) { 1_700_000_000_000L }
        val place = testPlace("osm:N1", "서울역", 37.5547, 126.9707).copy(names = PlaceNames(local = "서울역", russian = "Сеульский вокзал"))
        var searchOpened = false
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                AdaptiveMapFrame(
                    pane = {
                        MapPane(
                            state = MapUiState(sheet = PlaceSheet(place, isDroppedPin = false)),
                            vm = vm,
                            onSearch = { searchOpened = true },
                            placeActions = NoPlaceActions,
                        )
                    },
                    paneTitle = "Карта: поиск и места",
                    map = { Text("Карта") },
                )
            }
        }
        compose.onNodeWithText("Сеульский вокзал").assertIsDisplayed()
        compose.onNodeWithText("Кафе").assertIsDisplayed()
        compose.onNodeWithText("Поиск мест и адресов").performClick()
        assertTrue(searchOpened)
    }

    private object NoPlaceActions : PlaceActions {
        override fun close() = Unit
        override fun routeTo(place: com.alex.rusmap.core.domain.model.Place) = Unit
        override fun routeFrom(place: com.alex.rusmap.core.domain.model.Place) = Unit
        override fun save() = Unit
        override fun removeFavorite() = Unit
        override fun share(place: com.alex.rusmap.core.domain.model.Place) = Unit
        override fun copyCoordinates(text: String) = Unit
        override fun openWeb(url: String) = Unit
        override fun dial(phone: String) = Unit
        override fun email(address: String) = Unit
        override fun setShortcut(kind: ShortcutKind) = Unit
        override fun retryReverse() = Unit
        override fun openPanorama(place: com.alex.rusmap.core.domain.model.Place) = Unit
    }
}
