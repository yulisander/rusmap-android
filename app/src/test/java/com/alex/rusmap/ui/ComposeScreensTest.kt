package com.alex.rusmap.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.model.RouteCapabilities
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.offline.TileFormat
import com.alex.rusmap.core.domain.route.RouteProgressTracker
import com.alex.rusmap.core.domain.search.LocalSuggestion
import com.alex.rusmap.core.domain.testing.FakeFavoritesRepository
import com.alex.rusmap.core.domain.testing.FakeHistoryRepository
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.core.domain.testing.FakeShortcutsRepository
import com.alex.rusmap.core.domain.testing.testLRoute
import com.alex.rusmap.core.domain.testing.testPlace
import com.alex.rusmap.core.domain.usecase.SearchScope
import com.alex.rusmap.data.offline.OfflineMapsState
import com.alex.rusmap.platform.BinaryDocumentSource
import com.alex.rusmap.platform.DocumentInfo
import com.alex.rusmap.platform.launchPicker
import com.alex.rusmap.testing.FakeCacheControl
import com.alex.rusmap.testing.FakeLocationSource
import com.alex.rusmap.testing.FakeOfflineMaps
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.FakeStyleSource
import com.alex.rusmap.testing.FakeUserDataRepository
import com.alex.rusmap.ui.common.OneShotMessageEffect
import com.alex.rusmap.ui.favorites.FavoritesActions
import com.alex.rusmap.ui.favorites.FavoritesScreen
import com.alex.rusmap.ui.favorites.FavoritesViewModel
import com.alex.rusmap.ui.history.HistoryScreen
import com.alex.rusmap.ui.history.HistoryUiState
import com.alex.rusmap.ui.history.HistoryViewModel
import com.alex.rusmap.ui.map.MapUiState
import com.alex.rusmap.ui.map.MapViewModel
import com.alex.rusmap.ui.map.PlaceSheet
import com.alex.rusmap.ui.navigation.InterruptedNavigationDialog
import com.alex.rusmap.ui.navigation.InterruptedSession
import com.alex.rusmap.ui.navigation.NavUiState
import com.alex.rusmap.ui.navigation.NavigationActions
import com.alex.rusmap.ui.navigation.NavigationOverlay
import com.alex.rusmap.ui.onboarding.OnboardingScreen
import com.alex.rusmap.ui.place.PlaceActions
import com.alex.rusmap.ui.place.PlaceCard
import com.alex.rusmap.ui.route.RoutePlannerActions
import com.alex.rusmap.ui.route.RoutePlannerCard
import com.alex.rusmap.ui.route.RouteResult
import com.alex.rusmap.ui.route.RouteResultActions
import com.alex.rusmap.ui.route.RouteResultPanel
import com.alex.rusmap.ui.route.RouteUiState
import com.alex.rusmap.ui.route.RouteViewModel
import com.alex.rusmap.ui.search.PickTarget
import com.alex.rusmap.ui.search.SearchActions
import com.alex.rusmap.ui.search.SearchOverlay
import com.alex.rusmap.ui.search.SearchPurpose
import com.alex.rusmap.ui.search.SearchResults
import com.alex.rusmap.ui.search.SearchUiState
import com.alex.rusmap.ui.search.rememberSearchPurpose
import com.alex.rusmap.ui.settings.MoreRoot
import com.alex.rusmap.ui.settings.OfflineMapsPage
import com.alex.rusmap.ui.settings.OfflineMapsViewModel
import com.alex.rusmap.ui.settings.PrivacyPage
import com.alex.rusmap.ui.settings.SettingsViewModel
import com.alex.rusmap.ui.signals.StaticLayerStatus
import com.alex.rusmap.ui.theme.RusMapTheme
import com.alex.rusmap.ui.transit.StopWithArrivals
import com.alex.rusmap.ui.transit.TransitScreen
import com.alex.rusmap.ui.transit.TransitUiState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Key Russian screens rendered on the JVM (Robolectric); the native map itself is not part of these tests. */
@RunWith(AndroidJUnit4::class)
class ComposeScreensTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun onboardingIsRussianAndFinishes() {
        var finished = false
        compose.setContent { RusMapTheme(darkTheme = false) { OnboardingScreen { finished = true } } }
        compose.onNodeWithText("Добро пожаловать в RusMap").assertIsDisplayed()
        compose.onNodeWithText("Далее").performClick()
        compose.onNodeWithText("Ваши данные остаются у вас").assertIsDisplayed()
        compose.onNodeWithText("Далее").performClick()
        compose.onNodeWithText("Честно о возможностях").assertIsDisplayed()
        compose.onNodeWithText("Начать").performClick()
        assertTrue(finished)
    }

    @Test
    fun transitWithoutProviderSaysProviderRequired() {
        var enabled = false
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                TransitScreen(TransitUiState(FeatureAvailability.ProviderRequired), UnitSystem.METRIC, 0L, onRefresh = {}, onEnableDemo = { enabled = true })
            }
        }
        compose.onNodeWithText("Требуется поставщик данных").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("ДЕМО", substring = true).fetchSemanticsNodes().isEmpty(), "no demo data without demo mode")
        assertTrue(compose.onAllNodesWithContentDescription("Демо-данные, вымышленные").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Включить демо-режим").performClick()
        compose.onNodeWithText("Включить демо-режим?").assertIsDisplayed()
        compose.onAllNodesWithText("Включить демо-режим")[1].performClick()
        assertTrue(enabled)
    }

    @Test
    fun transitDemoDataIsLabelled() {
        val stop = com.alex.rusmap.core.domain.model.TransitStop(
            "demo-stop-central", "Демо-станция «Центральная»", GeoPoint(37.5, 127.0), listOf("demo-d1"),
            com.alex.rusmap.core.domain.model.DataOrigin.DEMO,
        )
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                TransitScreen(
                    TransitUiState(FeatureAvailability.DemoOnly, stops = listOf(StopWithArrivals(stop, 250.0, emptyList()))),
                    UnitSystem.METRIC, 0L, onRefresh = {}, onEnableDemo = {},
                )
            }
        }
        compose.onNodeWithText("ДЕМО-РЕЖИМ: вымышленные данные, не для поездок").assertIsDisplayed()
        compose.onNodeWithText("Демо-станция «Центральная»").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithContentDescription("Демо-данные, вымышленные").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun unsupportedRouteOptionsAreNamedAsUnavailable() {
        val caps = RouteCapabilities(TravelMode.CAR, true, true, 3, emptySet(), limitationNote = "без пробок")
        val state = RouteUiState(
            origin = Waypoint(GeoPoint(37.55, 126.97), "Вокзал"),
            destination = Waypoint(GeoPoint(37.57, 126.99), "Мэрия"),
            capabilities = caps,
        )
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                RoutePlannerCard(state, object : RoutePlannerActions {
                    override fun pick(target: PickTarget, viaIndex: Int?) = Unit
                    override fun removeVia(index: Int) = Unit
                    override fun swap() = Unit
                    override fun clear() = Unit
                    override fun setMode(mode: TravelMode) = Unit
                    override fun toggleAvoid(avoidance: Avoidance) = Unit
                })
            }
        }
        // Nothing can be avoided: one line names every option as unavailable (no disabled chips taking two rows).
        compose.onNodeWithText("Исключить платные дороги, автомагистрали и паромы нельзя", substring = true).assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Без платных дорог").fetchSemanticsNodes().size)
        compose.onNodeWithText("Вокзал").assertIsDisplayed()
        compose.onNodeWithText("Пешком").assertIsDisplayed()
        compose.onNodeWithText("Транспорт").assertIsDisplayed()
    }

    @Test
    fun partlySupportedRouteOptionsKeepDisabledChips() {
        val caps = RouteCapabilities(TravelMode.CAR, true, true, 3, setOf(Avoidance.TOLLS), limitationNote = null)
        val state = RouteUiState(
            origin = Waypoint(GeoPoint(37.55, 126.97), "Вокзал"),
            destination = Waypoint(GeoPoint(37.57, 126.99), "Мэрия"),
            capabilities = caps,
        )
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                RoutePlannerCard(state, object : RoutePlannerActions {
                    override fun pick(target: PickTarget, viaIndex: Int?) = Unit
                    override fun removeVia(index: Int) = Unit
                    override fun swap() = Unit
                    override fun clear() = Unit
                    override fun setMode(mode: TravelMode) = Unit
                    override fun toggleAvoid(avoidance: Avoidance) = Unit
                })
            }
        }
        compose.onNodeWithText("Без платных дорог").assertIsEnabled()
        compose.onNodeWithText("Без паромов").assertIsNotEnabled()
        compose.onNodeWithText("Без автомагистралей").assertIsNotEnabled()
    }

    @Test
    fun walkingAndCyclingListOnlyAvoidOptionsTheProviderSupports() {
        var state by mutableStateOf(
            RouteUiState(
                origin = Waypoint(GeoPoint(37.55, 126.97), "Вокзал"),
                destination = Waypoint(GeoPoint(37.57, 126.99), "Мэрия"),
                mode = TravelMode.WALK,
                capabilities = RouteCapabilities(TravelMode.WALK, true, true, 3, emptySet(), limitationNote = "без пробок"),
            ),
        )
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                RoutePlannerCard(state, object : RoutePlannerActions {
                    override fun pick(target: PickTarget, viaIndex: Int?) = Unit
                    override fun removeVia(index: Int) = Unit
                    override fun swap() = Unit
                    override fun clear() = Unit
                    override fun setMode(mode: TravelMode) = Unit
                    override fun toggleAvoid(avoidance: Avoidance) = Unit
                })
            }
        }
        compose.onNodeWithText("Вокзал").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Без платных дорог").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Недоступно у текущего поставщика маршрутов").fetchSemanticsNodes().size)

        state = state.copy(
            mode = TravelMode.BIKE,
            capabilities = RouteCapabilities(TravelMode.BIKE, true, true, 3, setOf(Avoidance.FERRIES), limitationNote = null),
        )
        compose.onNodeWithText("Без паромов").assertIsEnabled()
        assertEquals(0, compose.onAllNodesWithText("Без автомагистралей").fetchSemanticsNodes().size)
    }

    @Test
    fun transitRouteWithoutProviderOffersDemoInsteadOfFakeData() {
        var demo = false
        val state = RouteUiState(mode = TravelMode.TRANSIT, result = RouteResult.Error(AppError.ProviderRequired("transit")))
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                RouteResultPanel(state, UnitSystem.METRIC, object : RouteResultActions {
                    override fun select(index: Int) = Unit
                    override fun fitRoute() = Unit
                    override fun startNavigation(route: com.alex.rusmap.core.domain.model.Route) = Unit
                    override fun startPreview(route: com.alex.rusmap.core.domain.model.Route) = Unit
                    override fun share() = Unit
                    override fun retry() = Unit
                    override fun enableDemo() {
                        demo = true
                    }
                })
            }
        }
        compose.onNodeWithText("Требуется поставщик данных").assertIsDisplayed()
        compose.onNodeWithText("Включить демо-режим").performClick()
        assertTrue(demo)
    }

    @Test
    fun routeAlternativesShowRussianSummaries() {
        val routes = listOf(testLRoute("fast", 300.0), testLRoute("slow", 900.0))
        val state = RouteUiState(result = RouteResult.Routes(routes, 0, com.alex.rusmap.core.domain.model.DataOrigin.LIVE))
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                RouteResultPanel(state, UnitSystem.METRIC, object : RouteResultActions {
                    override fun select(index: Int) = Unit
                    override fun fitRoute() = Unit
                    override fun startNavigation(route: com.alex.rusmap.core.domain.model.Route) = Unit
                    override fun startPreview(route: com.alex.rusmap.core.domain.model.Route) = Unit
                    override fun share() = Unit
                    override fun retry() = Unit
                    override fun enableDemo() = Unit
                })
            }
        }
        compose.onNodeWithText("Варианты маршрута").assertIsDisplayed()
        compose.onNodeWithText("5 мин").assertIsDisplayed()
        compose.onNodeWithText("15 мин").assertIsDisplayed()
        compose.onNodeWithText("Быстрее").assertIsDisplayed()
        compose.onNodeWithText("Предпросмотр").assertIsDisplayed()
        compose.onNodeWithText("Показать весь маршрут").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Показать шаги").performScrollTo().performClick()
        compose.onNodeWithText("Поверните налево").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aRouteThatStopsShortOfTheChosenPointSaysSo() {
        // Emulator QA: a destination in the sea was «reached» on an island 45 km away («9 ч 51 мин», steps ending with
        // «Вы прибыли в пункт назначения»); nothing said that the route stops short of the point.
        val route = testLRoute("fast", 300.0)
        val start = route.geometry.first()
        val end = route.geometry.last()
        var state by mutableStateOf(
            RouteUiState(
                origin = Waypoint(GeoMath.destination(start, 180.0, 120.0), "Дом"),
                destination = Waypoint(GeoMath.destination(end, 270.0, 45_000.0), "Море"),
                result = RouteResult.Routes(listOf(route), 0, DataOrigin.LIVE),
            ),
        )
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                RouteResultPanel(state, UnitSystem.METRIC, object : RouteResultActions {
                    override fun select(index: Int) = Unit
                    override fun fitRoute() = Unit
                    override fun startNavigation(route: com.alex.rusmap.core.domain.model.Route) = Unit
                    override fun startPreview(route: com.alex.rusmap.core.domain.model.Route) = Unit
                    override fun share() = Unit
                    override fun retry() = Unit
                    override fun enableDemo() = Unit
                })
            }
        }
        compose.onNodeWithText("Маршрут заканчивается в 45 км от точки назначения: ближе дорог нет.").assertIsDisplayed()
        assertEquals(
            0,
            compose.onAllNodesWithText("Маршрут начинается", substring = true).fetchSemanticsNodes().size,
            "120 m from the start is the usual way to a door",
        )
        // The steps end with «Конец маршрута», as guidance says on the way — not «Вы прибыли в пункт назначения».
        compose.onNodeWithText("Показать шаги").performScrollTo().performClick()
        compose.onNodeWithText("Конец маршрута").performScrollTo().assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Вы прибыли в пункт назначения").fetchSemanticsNodes().size)

        state = state.copy(origin = Waypoint(GeoMath.destination(start, 180.0, 800.0), "Лес"), destination = Waypoint(end, "Вокзал"))
        compose.onNodeWithText("Маршрут начинается в 800 м от точки отправления: ближе дорог нет.").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Маршрут заканчивается", substring = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("Вы прибыли в пункт назначения").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun placeCardShowsKoreanOriginalAndActions() {
        val place = testPlace("osm:N1", "서울역", 37.5547, 126.9707, typeLabel = "Железнодорожная станция")
            .copy(names = PlaceNames(local = "서울역", russian = "Сеульский вокзал", english = "Seoul Station"))
        var routed = false
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                PlaceCard(PlaceSheet(place, isDroppedPin = false), AppSettings(), 1234.0, true, object : PlaceActions {
                    override fun close() = Unit
                    override fun routeTo(place: com.alex.rusmap.core.domain.model.Place) {
                        routed = true
                    }
                    override fun routeFrom(place: com.alex.rusmap.core.domain.model.Place) = Unit
                    override fun save() = Unit
                    override fun removeFavorite() = Unit
                    override fun share(place: com.alex.rusmap.core.domain.model.Place) = Unit
                    override fun copyCoordinates(text: String) = Unit
                    override fun openWeb(url: String) = Unit
                    override fun dial(phone: String) = Unit
                    override fun email(address: String) = Unit
                    override fun setShortcut(kind: com.alex.rusmap.core.domain.model.ShortcutKind) = Unit
                    override fun retryReverse() = Unit
                    override fun openPanorama(place: com.alex.rusmap.core.domain.model.Place) = Unit
                })
            }
        }
        compose.onNodeWithText("Сеульский вокзал").assertIsDisplayed()
        compose.onNodeWithText("서울역 · Seoul Station").assertIsDisplayed()
        compose.onNodeWithText("Расстояние: 1,2 км от вас").assertIsDisplayed()
        compose.onNodeWithText("Отсюда").assertIsDisplayed()
        compose.onNodeWithText("Сохранить").assertIsDisplayed()
        compose.onNodeWithText("Сюда").performClick()
        assertTrue(routed)
        compose.onNodeWithText("Подробнее").performClick()
        compose.onNodeWithText("Сообщить об ошибке на карте").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun searchExplainsSubmitOnlyPolicy() {
        var submitted = 0
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                SearchOverlay(
                    purpose = SearchPurpose.PickPoint(PickTarget.DESTINATION),
                    state = SearchUiState(query = ""),
                    reference = GeoPoint(37.5, 127.0),
                    units = UnitSystem.METRIC,
                    onQueryChange = {},
                    onDeleteHistory = {},
                    onClearHistory = {},
                    actions = object : SearchActions {
                        override fun close() = Unit
                        override fun submit() {
                            submitted++
                        }
                        override fun searchEverywhere() = Unit
                        override fun placeChosen(place: com.alex.rusmap.core.domain.model.Place) = Unit
                        override fun showAllOnMap(
                            places: List<com.alex.rusmap.core.domain.model.Place>,
                            query: String,
                            origin: com.alex.rusmap.core.domain.model.DataOrigin,
                        ) = Unit
                        override fun suggestionChosen(suggestion: com.alex.rusmap.core.domain.search.LocalSuggestion) = Unit
                        override fun pickMyLocation() = Unit
                        override fun pickOnMap() = Unit
                    },
                )
            }
        }
        compose.onNodeWithText("Моё местоположение").assertIsDisplayed()
        compose.onNodeWithText("Выбрать на карте").assertIsDisplayed()
        compose.onNodeWithText("Найти").assertIsNotEnabled()
        compose.onNodeWithText("Подсказки берутся только из вашей истории и избранного", substring = true).assertIsDisplayed()
        assertEquals(0, submitted)
    }

    @Test
    fun oneShotMessagesStayOnScreenAfterBeingConsumed() {
        // Field QA: denying location showed no feedback — the consumed message restarted the effect showing it.
        val snackbar = SnackbarHostState()
        var message by mutableStateOf<String?>(null)
        var consumed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                OneShotMessageEffect(message, onConsumed = {
                    consumed++
                    message = null
                }) { snackbar.showSnackbar(it) }
                SnackbarHost(snackbar)
            }
        }
        message = "Доступ к геолокации не предоставлен"
        Snapshot.sendApplyNotifications()
        repeat(5) { compose.mainClock.advanceTimeByFrame() }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Доступ к геолокации не предоставлен").assertIsDisplayed()
        assertEquals(1, consumed, "consumed once, so it is not repeated after recreation")
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(0, compose.onAllNodesWithText("Доступ к геолокации не предоставлен").fetchSemanticsNodes().size)
    }

    @Test
    fun interruptedNavigationDialogStepsAsideForItsMessages() {
        // Field QA (QA-033): «Продолжить» with only approximate location posted «Для навигации нужна точная геолокация»
        // under the dialog's scrim; a tap on its «Настройки» hit the scrim and discarded the interrupted session.
        val snackbar = SnackbarHostState()
        var hidden by mutableStateOf(false)
        var dismissed = 0
        var settingsOpened = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val scope = rememberCoroutineScope()
            RusMapTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    SnackbarHost(snackbar)
                    InterruptedNavigationDialog(
                        session = InterruptedSession(Waypoint(GeoPoint(37.5599, 126.9753), "Намдэмун"), TravelMode.WALK),
                        snackbar = snackbar,
                        hidden = hidden,
                        onResume = {
                            scope.launch {
                                val result = snackbar.showSnackbar(
                                    "Для навигации нужна точная геолокация",
                                    actionLabel = "Настройки",
                                    duration = SnackbarDuration.Long,
                                )
                                if (result == SnackbarResult.ActionPerformed) settingsOpened++
                            }
                        },
                        onDismiss = { dismissed++ },
                    )
                }
            }
        }
        fun settle() {
            Snapshot.sendApplyNotifications()
            repeat(5) { compose.mainClock.advanceTimeByFrame() }
        }
        fun dialogs() = compose.onAllNodesWithText("Навигация была прервана").fetchSemanticsNodes().size
        settle()
        compose.onNodeWithText("Навигация была прервана").assertIsDisplayed()
        compose.onNodeWithText("Продолжить").performClick()
        settle()
        compose.onNodeWithText("Для навигации нужна точная геолокация").assertIsDisplayed()
        assertEquals(0, dialogs(), "the dialog must not cover the message about continuing (its action must be reachable)")
        compose.onNodeWithText("Настройки").performClick()
        settle()
        assertEquals(1, settingsOpened)
        assertEquals(0, dismissed, "the interrupted session is kept")
        compose.onNodeWithText("Навигация была прервана").assertIsDisplayed()
        // The precise-location rationale or the system permission request for it is on screen: the dialog waits.
        hidden = true
        settle()
        assertEquals(0, dialogs())
        hidden = false
        settle()
        compose.onNodeWithText("Навигация была прервана").assertIsDisplayed()
        assertEquals(0, dismissed)
    }

    @Test
    fun historyRoutesOpenAtTheNewestEntry() {
        // Emulator QA (QA-038): History → «Маршруты» opened at an older route, the newest ones were above the top edge.
        // Both tabs keyed their rows by id in one list, so it kept the position of the first search entry's id.
        val searches = (13L downTo 1L).map { SearchHistoryEntry(it, "запрос $it", null, 1_700_000_000_000L + it) }
        val routes = (16L downTo 1L).map { id ->
            RouteHistoryEntry(
                id, Waypoint(GeoPoint(37.55, 126.97), "Откуда $id"), Waypoint(GeoPoint(37.56, 126.98), "Куда $id"), emptyList(),
                TravelMode.WALK, 900.0, 600.0, null, 1_700_000_000_000L + id,
            )
        }
        val vm = HistoryViewModel(FakeHistoryRepository())
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                HistoryScreen(HistoryUiState(searches, routes, loaded = true), UnitSystem.METRIC, vm, {}, {})
            }
        }
        compose.onNodeWithText("запрос 13").assertIsDisplayed()
        compose.onNodeWithText("Маршруты").performClick()
        compose.onNodeWithText("Откуда 16 → Куда 16").assertIsDisplayed()
    }

    @Test
    fun searchScreenAndFullPagesSurviveRecreation() {
        // Field QA: rotating the phone with search results open closed the search screen (plain `remember`).
        val tester = StateRestorationTester(compose)
        var purpose: MutableState<SearchPurpose?>? = null
        var page: MutableState<FullPage?>? = null
        tester.setContent {
            purpose = rememberSearchPurpose()
            page = rememberFullPage()
        }
        compose.runOnIdle {
            purpose!!.value = SearchPurpose.PickPoint(PickTarget.VIA)
            page!!.value = FullPage.PanoramaAt(GeoPoint(37.5665, 126.978))
        }
        tester.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(SearchPurpose.PickPoint(PickTarget.VIA), purpose!!.value)
            assertEquals(FullPage.PanoramaAt(GeoPoint(37.5665, 126.978)), page!!.value)
            purpose!!.value = SearchPurpose.Explore
            page!!.value = FullPage.Indoor
        }
        tester.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(SearchPurpose.Explore, purpose!!.value)
            assertEquals(FullPage.Indoor, page!!.value)
            purpose!!.value = null
            page!!.value = null
        }
        tester.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(null, purpose!!.value)
            assertEquals(null, page!!.value)
        }
    }

    private val noFavoritesActions = object : FavoritesActions {
        override fun showOnMap(favorite: FavoritePlace) = Unit
        override fun routeTo(favorite: FavoritePlace) = Unit
        override fun showShortcut(shortcut: Shortcut) = Unit
        override fun routeToShortcut(shortcut: Shortcut) = Unit
    }

    /**
     * Favourites the way a rotated phone shows them: after each emulated restore the screen is composed again in the
     * other host, because a phone in landscape is wide enough for the side pane. [vm] is read at every composition, so
     * a test can swap it to emulate process death (a new view model that loads the lists again).
     */
    private class RotatingFavorites(val repository: FakeFavoritesRepository, var vm: FavoritesViewModel) {
        var inPane = false // A plain var: only read when the content is composed again after a restore.
    }

    private fun setRotatingFavorites(tester: StateRestorationTester, screen: RotatingFavorites) {
        tester.setContent {
            val vm = screen.vm
            val state by vm.state.collectAsState()
            RusMapTheme(darkTheme = false) {
                if (screen.inPane) {
                    androidx.compose.foundation.layout.Row {
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(400.dp)) {
                            FavoritesScreen(state, vm, noFavoritesActions)
                        }
                    }
                } else {
                    androidx.compose.material3.Surface { FavoritesScreen(state, vm, noFavoritesActions) }
                }
            }
        }
    }

    @Test
    fun favoriteEditorSurvivesRotationAndProcessDeath() {
        // Emulator QA (QA-040): Избранное → «Ещё» → «Изменить», a new title typed, rotation → the editor closed and the
        // typed title was lost. The rotated phone also shows the screen in the side pane (another composition position).
        val repository = FakeFavoritesRepository().apply {
            favorites.value = listOf(FavoritePlace(1, null, "Namdaemun", "", GeoPoint(37.5597, 126.9752), null, null, null, 0, 0))
        }
        val screen = RotatingFavorites(repository, FavoritesViewModel(repository, FakeShortcutsRepository()))
        val tester = StateRestorationTester(compose)
        setRotatingFavorites(tester, screen)
        val titleField = hasSetTextAction() and hasText("Название")
        compose.onNodeWithContentDescription("Ещё").performClick()
        compose.onNodeWithText("Изменить").performClick()
        compose.onNode(titleField).performTextReplacement("NamdaemunMoy")

        screen.inPane = true
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Изменить место").assertIsDisplayed()
        compose.onNode(titleField).assert(hasText("NamdaemunMoy"))

        // Back to portrait after Android ended the app in the background: a new view model loads the places again.
        screen.inPane = false
        screen.vm = FavoritesViewModel(repository, FakeShortcutsRepository())
        tester.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Изменить место").assertIsDisplayed()
        compose.onNode(titleField).assert(hasText("NamdaemunMoy"))
        compose.onNodeWithText("Сохранить").performClick()
        compose.runOnIdle { assertEquals(listOf("NamdaemunMoy"), repository.favorites.value.map { it.title }) }
        assertEquals(0, compose.onAllNodesWithText("Изменить место").fetchSemanticsNodes().size)
    }

    @Test
    fun groupDialogsSurviveRotation() {
        // Same class as QA-040: the group name dialog and the delete confirmation were kept in plain `remember`.
        val repository = FakeFavoritesRepository().apply {
            groups.value = listOf(FavoriteGroup(7, "Поездка", GroupColor.TEAL, GroupIcon.STAR, 0, 0))
        }
        val screen = RotatingFavorites(repository, FavoritesViewModel(repository, FakeShortcutsRepository()))
        val tester = StateRestorationTester(compose)
        setRotatingFavorites(tester, screen)
        val nameField = hasSetTextAction() and hasText("Название группы")
        fun rotate() {
            screen.inPane = !screen.inPane
            tester.emulateSavedInstanceStateRestore()
        }

        // A new group: the typed name stays and it is still a new group.
        compose.onNodeWithText("Новая группа").performClick()
        compose.onNode(nameField).performTextInput("Пусан")
        rotate()
        compose.onNode(nameField).assert(hasText("Пусан"))
        compose.onNodeWithText("Сохранить").performClick()
        compose.runOnIdle { assertEquals(listOf("Поездка", "Пусан"), repository.groups.value.map { it.name }) }

        // An existing group: the dialog still edits that group.
        compose.onNodeWithText("Поездка").performClick()
        compose.onNodeWithText("Изменить группу").performClick()
        compose.onNode(nameField).performTextReplacement("Поездка 2")
        rotate()
        compose.onNode(nameField).assert(hasText("Поездка 2"))
        compose.onNodeWithText("Сохранить").performClick()
        compose.runOnIdle { assertEquals(listOf("Поездка 2", "Пусан"), repository.groups.value.map { it.name }) }

        // The delete confirmation stays open for the same group.
        compose.onNodeWithText("Удалить группу").performClick()
        rotate()
        compose.onNodeWithText("Удалить группу «Поездка 2»? Места из неё останутся в избранном без группы.").assertIsDisplayed()
        compose.onNodeWithText("Удалить").performClick()
        compose.runOnIdle { assertEquals(listOf("Пусан"), repository.groups.value.map { it.name }) }
    }

    @Test
    fun confirmationsSurviveRotation() {
        // Audit after QA-040: these confirmations were kept in plain `remember`, so rotating the phone closed them.
        // Search and transit also move into the side pane of a landscape phone; the «Ещё» pages never do.
        val offline = OfflineMapsViewModel(
            FakeOfflineMaps(OfflineMapsState(packages = listOf(OfflinePackage("p1", "Сеул", null, null, TileFormat.PNG, 5, 14, null, 3, 0)))),
            object : BinaryDocumentSource {
                override suspend fun describe(uri: String) = DocumentInfo("seoul.mbtiles", null)
                override fun open(uri: String): java.io.InputStream = throw java.io.IOException("not used")
            },
        )
        val history = HistoryViewModel(FakeHistoryRepository())
        val settings = SettingsViewModel(FakeSettingsRepository(), FakeHistoryRepository(), FakeUserDataRepository(), FakeCacheControl())
        val searched = SearchHistoryEntry(1, "кафе", null, 1_700_000_000_000L)
        val tester = StateRestorationTester(compose)
        var page = "" // Plain vars: only read when the content is composed again after a restore.
        var inPane = false
        tester.setContent {
            val content: @androidx.compose.runtime.Composable () -> Unit = {
                when (page) {
                    "transit" -> TransitScreen(TransitUiState(FeatureAvailability.ProviderRequired), UnitSystem.METRIC, 0L, onRefresh = {}, onEnableDemo = {})
                    "search" -> SearchOverlay(
                        SearchPurpose.Explore, SearchUiState(suggestions = listOf(LocalSuggestion.History(searched, "кафе"))),
                        GeoPoint(37.5, 127.0), UnitSystem.METRIC, {}, {}, {}, RecordingSearchActions(),
                    )
                    "history" -> HistoryScreen(HistoryUiState(listOf(searched), emptyList(), loaded = true), UnitSystem.METRIC, history, {}, {})
                    "offline" -> OfflineMapsPage(offline.state.collectAsState().value, offline) {}
                    "more" -> MoreRoot(settings.state.collectAsState().value, settings) {}
                    "privacy" -> PrivacyPage(settings) {}
                }
            }
            RusMapTheme(darkTheme = false) {
                if (inPane) {
                    androidx.compose.foundation.layout.Row {
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(400.dp)) { content() }
                    }
                } else {
                    androidx.compose.material3.Surface { content() }
                }
            }
        }
        val kept = linkedMapOf<String, Int>()
        fun rotate(name: String, confirm: String, movesIntoPane: Boolean, open: () -> Unit) {
            page = name
            inPane = false
            tester.emulateSavedInstanceStateRestore()
            open()
            compose.onNodeWithText(confirm).assertIsDisplayed()
            inPane = movesIntoPane
            tester.emulateSavedInstanceStateRestore()
            kept[name] = compose.onAllNodesWithText(confirm).fetchSemanticsNodes().size
            if (kept[name] == 1) compose.onNodeWithText("Отмена").performClick()
        }
        rotate("transit", "Включить демо-режим?", movesIntoPane = true) { compose.onNodeWithText("Включить демо-режим").performClick() }
        rotate("search", "Удалить всю историю поиска? Это действие нельзя отменить.", movesIntoPane = true) {
            compose.onNodeWithText("Очистить историю поиска").performScrollTo().performClick()
        }
        rotate("history", "Удалить все записи в этом разделе?", movesIntoPane = false) { compose.onNodeWithText("Очистить всё").performClick() }
        rotate("offline", "Файл пакета «Сеул» будет удалён из памяти приложения.", movesIntoPane = false) {
            compose.onNodeWithContentDescription("Удалить пакет «Сеул»").performScrollTo().performClick()
        }
        val clearAll = "Удалить избранное, группы, ярлыки и всю историю на этом устройстве? Это действие нельзя отменить. " +
            "Сначала можно сделать экспорт."
        rotate("more", clearAll, movesIntoPane = false) { compose.onNodeWithText("Удалить все мои данные").performScrollTo().performClick() }
        rotate("privacy", clearAll, movesIntoPane = false) { compose.onNodeWithText("Удалить все мои данные").performScrollTo().performClick() }
        assertEquals(
            mapOf("transit" to 1, "search" to 1, "history" to 1, "offline" to 1, "more" to 1, "privacy" to 1),
            kept.toMap(),
            "confirmations still open after the rotation",
        )
    }

    private val noPlaceActions = object : PlaceActions {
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
        override fun setShortcut(kind: com.alex.rusmap.core.domain.model.ShortcutKind) = Unit
        override fun retryReverse() = Unit
        override fun openPanorama(place: com.alex.rusmap.core.domain.model.Place) = Unit
    }

    @Test
    fun distancesFromARoughPositionSayTheyAreApproximate() {
        // Emulator QA (qa5h2): with approximate location only, a place at the device's position was «Расстояние: 1,5 км
        // от вас» — the position is ±2 km off, and nothing said so; nearby lists were ordered from it as well.
        val station = testPlace("osm:N1", "서울역", 37.5547, 126.9707)
        val pharmacy = testPlace("osm:N2", "소아제일약국", 37.5560, 126.9720)
        var uncertainty by mutableStateOf<Double?>(2_000.0)
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                androidx.compose.foundation.layout.Column {
                    PlaceCard(
                        PlaceSheet(station, isDroppedPin = false), AppSettings(), 1_500.0, true, noPlaceActions,
                        distanceUncertaintyMeters = uncertainty,
                    )
                    com.alex.rusmap.ui.map.ResultsPanel(
                        com.alex.rusmap.ui.map.ResultsState(com.alex.rusmap.ui.map.ResultsKind.SEARCH, "аптека", null, places = listOf(pharmacy)),
                        GeoPoint(37.5547, 126.9707), UnitSystem.METRIC, {}, {}, {},
                        referenceUncertaintyMeters = uncertainty,
                    )
                }
            }
        }
        compose.onNodeWithText("Расстояние: ≈1,5 км от вас (±2 км)").assertIsDisplayed()
        compose.onNodeWithText("Геолокация приблизительная (±2 км): расстояния и порядок примерные.").assertIsDisplayed()
        compose.onNodeWithText("≈180 м").assertIsDisplayed()

        uncertainty = null // A good fix: plain distances, no note.
        compose.onNodeWithText("Расстояние: 1,5 км от вас").assertIsDisplayed()
        compose.onNodeWithText("180 м").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Геолокация приблизительная", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun nearbySearchResultsFromARoughPositionSaySo() {
        val pharmacy = testPlace("osm:N2", "소아제일약국", 37.5560, 126.9720)
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                SearchOverlay(
                    SearchPurpose.Explore,
                    SearchUiState(query = "аптека", results = SearchResults.Success("аптека", listOf(pharmacy), DataOrigin.LIVE, SearchScope.NEARBY)),
                    GeoPoint(37.5547, 126.9707), UnitSystem.METRIC, {}, {}, {}, RecordingSearchActions(),
                    referenceUncertaintyMeters = 2_000.0,
                )
            }
        }
        compose.onNodeWithText("Места рядом с видимой частью карты").assertIsDisplayed()
        compose.onNodeWithText("Геолокация приблизительная (±2 км): расстояния и порядок примерные.").assertIsDisplayed()
        compose.onNodeWithText("≈180 м").assertIsDisplayed()
    }

    @Test
    fun anOldStyleCopySaysSoOnlyWhereItAddsSomething() {
        // Emulator QA (`qa15h3/evidence/08-qa045-cache-note/5-…`): offline, two banners said «Нет сети»; online the style
        // banner also claimed «Нет сети» when only the style server had not answered.
        val cachedStyle = com.alex.rusmap.ui.map.StyleState.Ready("{}", com.alex.rusmap.testing.TEST_STYLE_FACTS, DataOrigin.CACHED)
        var state by mutableStateOf(MapUiState(online = false, style = cachedStyle))
        compose.setContent { RusMapTheme(darkTheme = false) { MapBanners(state) {} } }
        compose.onNodeWithText("Нет сети. Доступны сохранённые места, история и ранее просмотренные районы.").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("стиль", substring = true).fetchSemanticsNodes().size, "offline: one banner")
        state = MapUiState(online = true, style = cachedStyle)
        compose.onNodeWithText("Сервер стиля карты не ответил: стиль загружен из кэша.").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Нет сети", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @org.robolectric.annotation.Config(qualifiers = "w411dp-h891dp")
    fun searchResultsTitleStaysWholeWithALargeFont() {
        // Emulator QA at font scale 2.0: «Показать все на карте» took the header row and «Результаты поиска» broke into
        // «Рез/уль/тат/ы/пои/ска».
        val pharmacy = testPlace("osm:N2", "소아제일약국", 37.5560, 126.9720)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                RusMapTheme(darkTheme = false) {
                    SearchOverlay(
                        SearchPurpose.Explore,
                        SearchUiState(query = "аптека", results = SearchResults.Success("аптека", listOf(pharmacy), DataOrigin.LIVE, SearchScope.NEARBY)),
                        GeoPoint(37.5547, 126.9707), UnitSystem.METRIC, {}, {}, {}, RecordingSearchActions(),
                    )
                }
            }
        }
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText("Результаты поиска").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        assertEquals(1, layouts.single().lineCount, "the title must not break inside its words")
        compose.onNodeWithText("Показать все на карте").assertIsDisplayed()
    }

    @Test
    fun tabLabelsStayOnOneLineWithALargeSystemFont() {
        // Emulator QA at font scale 1.3: the bottom bar showed «Транспор/т» and «Избранно/е».
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, fontScale = 1.3f),
            ) {
                RusMapTheme(darkTheme = false) {
                    androidx.compose.foundation.layout.Row {
                        listOf("Транспорт", "Избранное").forEach { label ->
                            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(64.dp)) {
                                com.alex.rusmap.ui.common.OneLineLabel(label)
                            }
                        }
                    }
                }
            }
        }
        listOf("Транспорт", "Избранное").forEach { label ->
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            compose.onNodeWithText(label).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            assertEquals(1, layouts.single().lineCount, "$label must not wrap")
            assertFalse(layouts.single().hasVisualOverflow, "$label must fit")
        }
    }

    @Test
    fun aMissingFilePickerIsExplainedInsteadOfCrashing() {
        // Emulator QA: «Выбрать файл MBTiles» on an image without DocumentsUI → FATAL ActivityNotFoundException.
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        class FakeLauncher(private val fail: Boolean) : androidx.activity.result.ActivityResultLauncher<Array<String>>() {
            var launched: Array<String>? = null
            override fun launch(input: Array<String>, options: androidx.core.app.ActivityOptionsCompat?) {
                if (fail) throw android.content.ActivityNotFoundException("no OPEN_DOCUMENT handler")
                launched = input
            }
            override fun unregister() = Unit
            override val contract: androidx.activity.result.contract.ActivityResultContract<Array<String>, *>
                get() = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
        }
        val missing = FakeLauncher(fail = true)
        assertFalse(missing.launchPicker(context, arrayOf("*/*")))
        assertEquals(
            "Не удалось открыть выбор файлов: на устройстве нет или отключено приложение «Файлы».",
            org.robolectric.shadows.ShadowToast.getTextOfLatestToast(),
        )
        val present = FakeLauncher(fail = false)
        assertTrue(present.launchPicker(context, arrayOf("*/*")))
        assertEquals(listOf("*/*"), present.launched?.toList())
    }

    @Test
    fun invalidInputOffersNoPointlessRetry() {
        // Emulator QA: «   » + search key → «Введите не меньше 2 символов.» with a «Повторить» that repeats the same input.
        var error by mutableStateOf<AppError>(AppError.InvalidInput("query-too-short"))
        compose.setContent {
            RusMapTheme(darkTheme = false) { com.alex.rusmap.ui.common.ErrorBlock(error, onRetry = {}) }
        }
        compose.onNodeWithText("Введите не меньше 2 символов.").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Повторить").fetchSemanticsNodes().size)
        error = AppError.Network
        compose.onNodeWithText("Повторить").assertIsDisplayed()
    }

    @Test
    fun providerErrorsSayWhatToDo() {
        // Emulator QA: with a wrong geocoder address search only said «Сервис вернул ошибку (код 404).»
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        val clientError = com.alex.rusmap.ui.common.errorMessage(res, AppError.Http(404))
        assertTrue("404" in clientError && "Поставщики данных" in clientError, clientError)
        val serverError = com.alex.rusmap.ui.common.errorMessage(res, AppError.Http(503))
        assertTrue("503" in serverError && "временно" in serverError, serverError)
    }

    private class RecordingSearchActions : SearchActions {
        var everywhere = 0
        var shownOrigin: com.alex.rusmap.core.domain.model.DataOrigin? = null
        override fun close() = Unit
        override fun submit() = Unit
        override fun searchEverywhere() {
            everywhere++
        }
        override fun placeChosen(place: com.alex.rusmap.core.domain.model.Place) = Unit
        override fun showAllOnMap(
            places: List<com.alex.rusmap.core.domain.model.Place>,
            query: String,
            origin: com.alex.rusmap.core.domain.model.DataOrigin,
        ) {
            shownOrigin = origin
        }
        override fun suggestionChosen(suggestion: com.alex.rusmap.core.domain.search.LocalSuggestion) = Unit
        override fun pickMyLocation() = Unit
        override fun pickOnMap() = Unit
    }

    @Test
    fun nearbyResultsSaySoAndOfferSearchingEverywhere() {
        val actions = RecordingSearchActions()
        var results by mutableStateOf<SearchResults>(
            SearchResults.Success(
                "кафе",
                listOf(testPlace("osm:N1", "카페개네", 37.5641, 126.9831, "Кафе")),
                com.alex.rusmap.core.domain.model.DataOrigin.CACHED,
                SearchScope.NEARBY,
            ),
        )
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                SearchOverlay(
                    purpose = SearchPurpose.Explore,
                    state = SearchUiState(query = "кафе", results = results),
                    reference = GeoPoint(37.5636, 126.9826),
                    units = UnitSystem.METRIC,
                    onQueryChange = {},
                    onDeleteHistory = {},
                    onClearHistory = {},
                    actions = actions,
                )
            }
        }
        compose.onNodeWithText("카페개네").assertIsDisplayed()
        compose.onNodeWithText("Места рядом с видимой частью карты").assertIsDisplayed()
        compose.onNodeWithText("Искать везде").performClick()
        assertEquals(1, actions.everywhere)
        compose.onNodeWithText("Показать все на карте").performClick()
        assertEquals(com.alex.rusmap.core.domain.model.DataOrigin.CACHED, actions.shownOrigin, "cached results stay marked on the map")

        results = SearchResults.Success(
            "Москва",
            listOf(testPlace("osm:R1", "Москва", 55.7558, 37.6173)),
            com.alex.rusmap.core.domain.model.DataOrigin.LIVE,
            SearchScope.EVERYWHERE,
            nothingNearby = true,
        )
        compose.onNodeWithText("Рядом с картой ничего не найдено", substring = true).assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Искать везде").fetchSemanticsNodes().size)
    }

    @Test
    fun indoorDemoPlanHasAnAccessibleRoomList() {
        val building = com.alex.rusmap.core.data.demo.DemoFixtures.indoorBuildings.single()
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                com.alex.rusmap.ui.indoor.IndoorScreen(FeatureAvailability.DemoOnly, listOf(building), onEnableDemo = {}, onBack = {})
            }
        }
        compose.onNodeWithText("ДЕМО: вымышленное здание, не привязано к реальному месту").assertIsDisplayed()
        compose.onNodeWithText("Аптека · Услуги").performScrollTo().performClick()
        compose.onNodeWithText("Выбрано: Аптека").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun indoorWithoutProviderSaysProviderRequired() {
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                com.alex.rusmap.ui.indoor.IndoorScreen(FeatureAvailability.ProviderRequired, emptyList(), onEnableDemo = {}, onBack = {})
            }
        }
        compose.onNodeWithText("Требуется поставщик данных").assertIsDisplayed()
    }

    /** The route tab over the map with two walking alternatives to Namdaemun, as in the emulator QA. */
    private fun showRouteTabWithResults() {
        val mapVm = MapViewModel(
            FakeSettingsRepository(), FakeFavoritesRepository(), FakeShortcutsRepository(), FakeProviderSource(), FakeStyleSource(),
            FakeLocationSource(), flowOf(true), FakeOfflineMaps(), androidx.lifecycle.SavedStateHandle(), elapsedRealtimeClock = { 0L },
        ) { 1_700_000_000_000L }
        val routeVm = RouteViewModel(FakeProviderSource(), FakeHistoryRepository(), FakeSettingsRepository(), SavedStateHandle()) { 1_700_000_000_000L }
        val routeState = RouteUiState(
            origin = Waypoint(GeoPoint(37.5547, 126.9707), "Моё местоположение"),
            destination = Waypoint(GeoPoint(37.5600, 126.9754), "Namdaemun"),
            mode = TravelMode.WALK,
            result = RouteResult.Routes(listOf(testLRoute("fast", 720.0), testLRoute("short", 780.0)), 0, DataOrigin.LIVE),
        )
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                RouteTabOverlay(
                    mapState = MapUiState(),
                    routeState = routeState,
                    units = UnitSystem.METRIC,
                    mapVm = mapVm,
                    routeVm = routeVm,
                    onPick = { _, _ -> },
                    onConfirmPick = {},
                    onFitRoute = {},
                    onStartNavigation = {},
                    onStartPreview = {},
                    onShare = {},
                    onEnableDemo = {},
                    onOpenLicenses = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private val modeTabs = listOf("Авто", "Пешком", "Велосипед", "Транспорт")

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h720dp")
    fun routeMapControlsStayOffThePlannerOnASmallPhone() {
        // Emulator QA (360 dp wide, e.g. display size «large»): the 3D, zoom and location buttons stacked on the route
        // results grew over the planner and covered «Очистить маршрут» and the «Транспорт» mode.
        showRouteTabWithResults()
        val planner = listOf("Поменять местами начало и конец", "Добавить промежуточную точку", "Очистить маршрут")
            .map { compose.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot } +
            modeTabs.map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        val controls = compose.onAllNodes(
            hasContentDescription("Приблизить") or hasContentDescription("Отдалить") or hasContentDescription("Моё местоположение") or
                hasContentDescription("Переключить 2D/3D", substring = true),
        ).fetchSemanticsNodes().map { it.boundsInRoot }
        compose.onNodeWithContentDescription("Моё местоположение").assertIsDisplayed()
        for (control in controls) {
            for (item in planner) assertFalse(control.overlaps(item), "map control $control covers planner item $item")
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "ru-w320dp-h640dp-xxhdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun theTrafficLightChipLeavesTheMapButtonsWhole() {
        // Review of 0.2.1: the chip (up to 290 dp) was measured before the map's buttons, which got what was left — on
        // a 360 dp phone 46 dp for the 56 dp location button, on 320 dp almost nothing. The buttons keep their size; the
        // chip's words wrap beside them. A larger font too, native graphics for real text widths.
        val mapVm = MapViewModel(
            FakeSettingsRepository(), FakeFavoritesRepository(), FakeShortcutsRepository(), FakeProviderSource(), FakeStyleSource(),
            FakeLocationSource(), flowOf(true), FakeOfflineMaps(), SavedStateHandle(), elapsedRealtimeClock = { 0L },
        ) { 1_700_000_000_000L }
        val actions = object : SignalLayerActions {
            override fun enable() = Unit
            override fun retry() = Unit
            override fun openSettings() = Unit
        }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                RusMapTheme(darkTheme = false) {
                    MapTabOverlay(
                        state = MapUiState(),
                        vm = mapVm,
                        onSearch = {},
                        onLayers = {},
                        onOpenLicenses = {},
                        placeActions = noPlaceActions,
                        signalStatus = StaticLayerStatus.ZoomIn,
                        signalActions = actions,
                    )
                }
            }
        }
        val px = compose.onRoot().fetchSemanticsNode().layoutInfo.density.density
        val location = compose.onNodeWithContentDescription("Моё местоположение").fetchSemanticsNode().boundsInRoot
        val zoomIn = compose.onNodeWithContentDescription("Приблизить").fetchSemanticsNode().boundsInRoot
        val chip = compose.onNodeWithText("Светофоры видны при приближении").fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithText("Показать", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val words = compose.onNodeWithText("Светофоры видны при приближении", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(location.width >= 55.5f * px, "location button ${location.width / px} dp wide")
        assertTrue(zoomIn.width >= 39.5f * px, "zoom button ${zoomIn.width / px} dp wide")
        assertTrue(chip.right <= zoomIn.left && chip.right <= location.left, "chip $chip reaches the buttons $zoomIn / $location")
        assertTrue(action.width > 50 * px && action.height < 30 * px * 1.3f, "action ${action.width / px} × ${action.height / px} dp")
        assertTrue(words.height < 4 * 20 * px * 1.3f, "at most three lines of words: ${words.height / px} dp")
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w320dp-h630dp")
    fun routeResultsLeaveSomeMapOnTheSmallestPhones() {
        // Emulator QA (320 dp, display size «largest»): the planner and the 380 dp results panel left no map at all; the
        // location button, scale bar and attribution lay on the travel-mode tabs.
        showRouteTabWithResults()
        val plannerBottom = modeTabs.maxOf { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.bottom }
        // The map's own attribution (the results panel also credits OpenStreetMap for the routes).
        val attribution = compose.onNodeWithText("© участники OpenStreetMap · OpenMapTiles · OpenFreeMap").fetchSemanticsNode().boundsInRoot
        val location = compose.onNodeWithContentDescription("Моё местоположение").fetchSemanticsNode().boundsInRoot
        assertTrue(attribution.top >= plannerBottom, "attribution $attribution lies on the planner (bottom $plannerBottom)")
        assertTrue(location.top >= plannerBottom, "location button $location lies on the planner (bottom $plannerBottom)")
        compose.onNodeWithText("Начать навигацию").performScrollTo().assertIsDisplayed()
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w320dp-h640dp")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun routeBadgesNeverBreakMidWord() {
        // Emulator QA (320 dp): next to «12 мин 920 м» and «Быстрее» the «Короче» badge broke into «Короч» / «е». The
        // badges now move below time and distance as a whole. Native graphics for real text widths; the card is squeezed
        // a little harder than on the phone (300 dp, the largest font scale).
        val routes = listOf(testLRoute("fast", 720.0), testLRoute("slow", 780.0))
        val state = RouteUiState(result = RouteResult.Routes(routes, 0, DataOrigin.LIVE))
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                RusMapTheme(darkTheme = false) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(300.dp)) {
                        RouteResultPanel(state, UnitSystem.METRIC, object : RouteResultActions {
                            override fun select(index: Int) = Unit
                            override fun fitRoute() = Unit
                            override fun startNavigation(route: com.alex.rusmap.core.domain.model.Route) = Unit
                            override fun startPreview(route: com.alex.rusmap.core.domain.model.Route) = Unit
                            override fun share() = Unit
                            override fun retry() = Unit
                            override fun enableDemo() = Unit
                        })
                    }
                }
            }
        }
        // Unmerged: in the merged tree the badge texts belong to the selectable route card.
        val badges = listOf("Быстрее", "Короче")
            .flatMap { compose.onAllNodesWithText(it, useUnmergedTree = true).fetchSemanticsNodes() }
            .map { it.boundsInRoot }
        assertEquals(3, badges.size, "the faster route is also the shortest; the other is as short")
        val heights = badges.map { it.height }
        assertEquals(heights.min(), heights.max(), 0.5f, "every badge stays on one line: $badges")
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w800dp-h380dp-land")
    fun landscapeNavigationKeepsTheMapVisible() {
        // Emulator QA: a landscape phone showed the guidance cards on top and the controls at the bottom, leaving a thin
        // strip of map. In landscape both now share a side column on the left.
        val route = testLRoute()
        val progress = RouteProgressTracker(route).update(route.geometry[2])
        compose.setContent {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                RusMapTheme(darkTheme = false) {
                    NavigationOverlay(
                        NavUiState(active = true, route = route, progress = progress, playing = true),
                        UnitSystem.METRIC,
                        object : NavigationActions {
                            override fun pause() = Unit
                            override fun resume() = Unit
                            override fun setSpeed(multiplier: Int) = Unit
                            override fun toggleVoice() = Unit
                            override fun deviate() = Unit
                            override fun exit() = Unit
                        },
                    )
                }
            }
        }
        val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
        assertTrue(width > with(compose.density) { 700.dp.toPx() }, "the test needs a landscape screen, got $width px")
        val sideColumnRight = width * 0.45f
        val instruction = compose.onNodeWithText("Поверните налево").fetchSemanticsNode().boundsInRoot
        val exit = compose.onNodeWithText("Завершить").fetchSemanticsNode().boundsInRoot
        assertTrue(instruction.right <= sideColumnRight, "instruction $instruction should be in the side column")
        assertTrue(exit.right <= sideColumnRight, "«Завершить» $exit should be in the side column, not across the map")
    }

    @Test
    fun guidanceSaysHowFarTheRouteAndTheDestinationAre() {
        // Emulator QA: started 1,1 km from the nearest road, guidance said «Вы отклонились от маршрута»; at the end of a
        // route that stops short of the destination it said «Вы прибыли в пункт назначения».
        val route = testLRoute()
        val progress = RouteProgressTracker(route).update(route.geometry[2])
        var state by mutableStateOf(NavUiState(active = true, route = route, progress = progress, playing = true, deviating = true, toRouteMeters = 1_100.0))
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                NavigationOverlay(
                    state,
                    UnitSystem.METRIC,
                    object : NavigationActions {
                        override fun pause() = Unit
                        override fun resume() = Unit
                        override fun setSpeed(multiplier: Int) = Unit
                        override fun toggleVoice() = Unit
                        override fun deviate() = Unit
                        override fun exit() = Unit
                    },
                )
            }
        }
        compose.onNodeWithText("До маршрута 1,1 км: ближе дорог нет").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Вы отклонились от маршрута").fetchSemanticsNodes().size)
        state = state.copy(toRouteMeters = null)
        compose.onNodeWithText("Вы отклонились от маршрута").assertIsDisplayed()

        state = state.copy(deviating = false, arrived = true, playing = false, arrivedShortOfMeters = 1_100.0)
        compose.onNodeWithText("Конец маршрута: до точки назначения 1,1 км").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Вы прибыли в пункт назначения").fetchSemanticsNodes().size)
        state = state.copy(arrivedShortOfMeters = null)
        compose.onNodeWithText("Вы прибыли в пункт назначения").assertIsDisplayed()
    }

    @Test
    fun navigationPreviewIsClearlyASimulation() {
        val route = testLRoute()
        val progress = RouteProgressTracker(route).update(route.geometry[2])
        compose.setContent {
            // A phone width: next to «Сымитировать отклонение» the «Завершить» button used to get no room at all.
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(360.dp)) {
                RusMapTheme(darkTheme = false) {
                    NavigationOverlay(
                        NavUiState(active = true, route = route, progress = progress, playing = true),
                        UnitSystem.METRIC,
                        object : NavigationActions {
                            override fun pause() = Unit
                            override fun resume() = Unit
                            override fun setSpeed(multiplier: Int) = Unit
                            override fun toggleVoice() = Unit
                            override fun deviate() = Unit
                            override fun exit() = Unit
                        },
                    )
                }
            }
        }
        compose.onNodeWithText("СИМУЛЯЦИЯ МАРШРУТА — это предпросмотр, а не навигация по GPS").assertIsDisplayed()
        compose.onNodeWithText("Поверните налево").assertIsDisplayed()
        compose.onNodeWithText("Сымитировать отклонение").assertIsEnabled()
        compose.onNodeWithText("Завершить").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        // Emulator QA: sharing one row, the deviate button took the phone's width and «Завершить» got none. It has its
        // own row now (text metrics differ under Robolectric, so the layout itself is checked).
        val deviate = compose.onNodeWithText("Сымитировать отклонение").fetchSemanticsNode().boundsInRoot
        val exit = compose.onNodeWithText("Завершить").fetchSemanticsNode().boundsInRoot
        assertTrue(deviate.bottom <= exit.top, "deviate $deviate must be above exit $exit, not in the same row")
    }
}
