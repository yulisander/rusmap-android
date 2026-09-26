package com.alex.rusmap.ui

import androidx.lifecycle.SavedStateHandle
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.testing.FakeHistoryRepository
import com.alex.rusmap.core.domain.testing.FakeRouteProvider
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.core.domain.testing.testLRoute
import com.alex.rusmap.testing.FakeLiveSessionStore
import com.alex.rusmap.testing.FakeLocationSource
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.FakeVoiceGuide
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.testing.testProviders
import com.alex.rusmap.ui.navigation.NavMessage
import com.alex.rusmap.ui.navigation.NavigationViewModel
import com.alex.rusmap.ui.route.MyLocationPoint
import com.alex.rusmap.ui.route.RouteMessage
import com.alex.rusmap.ui.route.RouteResult
import com.alex.rusmap.ui.route.RouteViewModel
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class RouteViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val routes = FakeRouteProvider(result = Outcome.Success(listOf(testLRoute("slow", 900.0), testLRoute("fast", 300.0))))
    private val history = FakeHistoryRepository()
    private val settings = FakeSettingsRepository()
    private val a = Waypoint(GeoPoint(37.55, 126.97), "Вокзал")
    private val b = Waypoint(GeoPoint(37.57, 126.99), "Мэрия")

    private fun TestScope.createVm(demo: Boolean = false, providers: FakeProviderSource = FakeProviderSource(testProviders(routes = routes, demo = demo))) =
        RouteViewModel(providers, history, settings, SavedStateHandle()) { 1_758_790_800_000L }.also { advanceUntilIdle() }

    @Test
    fun `the route plan survives process death and is computed again without a second history entry`() = runTest(main.dispatcher) {
        // Emulator QA: Android ended RusMap in the background (`am kill`) with a planned route; back in the app the route
        // tab showed «Откуда: Выберите точку», «Куда: Выберите точку» — points, stops and mode were gone.
        val providers = FakeProviderSource(testProviders(routes = routes))
        val handle = SavedStateHandle()
        val stop = Waypoint(GeoPoint(37.56, 126.98), "Остановка", placeId = "osm:N7")
        val pickedOnMap = Waypoint(GeoPoint(37.555, 126.975), "Точка на карте") // no place id
        val first = RouteViewModel(providers, history, settings, handle) { 1_758_790_800_000L }
        advanceUntilIdle()
        first.setMode(TravelMode.CAR)
        first.toggleAvoid(Avoidance.TOLLS)
        first.setOrigin(a)
        first.addVia(pickedOnMap)
        first.addVia(stop)
        first.setDestination(b)
        advanceUntilIdle()
        assertIs<RouteResult.Routes>(first.state.value.result)
        assertEquals(1, history.routes.value.size)
        val requestsBefore = routes.requests.size

        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        val second = RouteViewModel(providers, history, settings, restored) { 1_758_790_800_000L }
        advanceUntilIdle()
        with(second.state.value) {
            assertEquals(a, origin)
            assertEquals(b, destination)
            assertEquals(listOf(pickedOnMap, stop), via)
            assertEquals(TravelMode.CAR, mode)
            assertEquals(setOf(Avoidance.TOLLS), avoid)
            assertIs<RouteResult.Routes>(result, "the route is computed again")
        }
        assertEquals(requestsBefore + 1, routes.requests.size, "one request on return")
        assertEquals(1, history.routes.value.size, "the same route is not written to history twice")

        second.clear()
        advanceUntilIdle()
        val cleared = SavedStateHandle(restored.keys().associateWith { restored.get<Any>(it) })
        val third = RouteViewModel(providers, history, settings, cleared) { 1_758_790_800_000L }
        advanceUntilIdle()
        assertEquals(null, third.state.value.origin, "a cleared plan stays cleared")
        assertEquals(RouteResult.Idle, third.state.value.result)
    }

    @Test
    fun `choosing both points computes alternatives and saves history`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.setOrigin(a)
        advanceUntilIdle()
        assertEquals(RouteResult.Idle, vm.state.value.result)
        vm.setDestination(b)
        advanceUntilIdle()
        val result = assertIs<RouteResult.Routes>(vm.state.value.result)
        assertEquals(listOf("fast", "slow"), result.routes.map { it.id })
        assertEquals("fast", vm.state.value.selectedRoute?.id)
        assertEquals(listOf("slow"), vm.state.value.alternativeRoutes.map { it.id })
        val saved = history.routes.value.single()
        assertEquals("Мэрия", saved.destination.label)
        assertTrue(saved.geometryPolyline6!!.isNotEmpty())
        vm.selectRoute(1)
        assertEquals("slow", vm.state.value.selectedRoute?.id)
    }

    @Test
    fun `a route link replaces the plan instead of adding to it`() = runTest(main.dispatcher) {
        // Emulator QA: a link opened while another plan (with via points) was on screen kept the old via points,
        // and its own were dropped by the old mode's via limit.
        val vm = createVm()
        vm.setOrigin(a)
        vm.setDestination(b)
        vm.addVia(Waypoint(GeoPoint(37.56, 126.98), "Старая точка 1"))
        vm.addVia(Waypoint(GeoPoint(37.565, 126.985), "Старая точка 2"))
        vm.setMode(TravelMode.TRANSIT)
        advanceUntilIdle()
        routes.requests.clear()

        val via = Waypoint(GeoPoint(37.558, 126.975), "Через")
        val start = Waypoint(GeoPoint(37.551, 126.971), "Старт")
        vm.openLink(start, listOf(via), b, TravelMode.WALK)
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals(start, s.origin)
        assertEquals(listOf(via), s.via)
        assertEquals(TravelMode.WALK, s.mode)
        val request = routes.requests.single()
        assertEquals(listOf(via), request.via)
        assertEquals(TravelMode.WALK, request.mode)
        assertIs<RouteResult.Routes>(s.result)
    }

    @Test
    fun `a route link without a start clears the previous start`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.setOrigin(a)
        vm.setDestination(b)
        advanceUntilIdle()
        routes.requests.clear()
        vm.openLink(null, emptyList(), a, TravelMode.CAR)
        advanceUntilIdle()
        assertEquals(null, vm.state.value.origin)
        assertEquals(a, vm.state.value.destination)
        assertEquals(RouteResult.Idle, vm.state.value.result)
        assertTrue(routes.requests.isEmpty(), "no route from a stale start")
    }

    @Test
    fun `unsupported avoidances cannot be toggled`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.setMode(TravelMode.WALK)
        vm.toggleAvoid(Avoidance.TOLLS)
        assertTrue(vm.state.value.avoid.isEmpty(), "walking has no supported avoidances in the fake")
        vm.setMode(TravelMode.CAR)
        vm.toggleAvoid(Avoidance.TOLLS)
        assertEquals(setOf(Avoidance.TOLLS), vm.state.value.avoid)
        vm.toggleAvoid(Avoidance.FERRIES)
        assertEquals(setOf(Avoidance.TOLLS), vm.state.value.avoid)
    }

    @Test
    fun `transit needs a provider unless demo mode is on`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.setOrigin(a)
        vm.setDestination(Waypoint(GeoMath.destination(a.point, 30.0, 5000.0), "Далеко"))
        vm.setMode(TravelMode.TRANSIT)
        advanceUntilIdle()
        assertIs<AppError.ProviderRequired>((vm.state.value.result as RouteResult.Error).error)

        val demoVm = createVm(demo = true)
        demoVm.setOrigin(a)
        demoVm.setDestination(Waypoint(GeoMath.destination(a.point, 30.0, 5000.0), "Далеко"))
        demoVm.setMode(TravelMode.TRANSIT)
        advanceUntilIdle()
        val transit = assertIs<RouteResult.Transit>(demoVm.state.value.result)
        assertEquals(DataOrigin.DEMO, transit.origin)
        assertTrue(transit.itineraries.all { it.origin == DataOrigin.DEMO })
    }

    @Test
    fun `history routes are shown offline when recalculation fails`() = runTest(main.dispatcher) {
        routes.result = Outcome.Failure(AppError.Network)
        val vm = createVm()
        val entry = RouteHistoryEntry(7, a, b, emptyList(), TravelMode.BIKE, 1500.0, 400.0, null, 1L)
        vm.openFromHistory(entry)
        advanceUntilIdle()
        val saved = assertIs<RouteResult.SavedOffline>(vm.state.value.result)
        assertEquals(AppError.Network, saved.error)
        assertEquals(TravelMode.BIKE, vm.state.value.mode)
    }

    @Test
    fun `my location as origin requires a known fix`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.setOriginToMyLocation(null, "Моё местоположение")
        assertEquals(RouteMessage.MyLocationUnknown, vm.state.value.message)
        vm.setOriginToMyLocation(LocationFix(GeoPoint(37.5, 127.0), 10f, null, null, 0), "Моё местоположение")
        assertEquals("Моё местоположение", vm.state.value.origin?.label)
    }

    @Test
    fun `demo traffic is shown along the selected route only when enabled`() = runTest(main.dispatcher) {
        val vm = createVm(demo = true)
        vm.setOrigin(a)
        vm.setDestination(b)
        advanceUntilIdle()
        assertTrue(vm.state.value.traffic.isEmpty())
        vm.setTrafficEnabled(true)
        advanceUntilIdle()
        assertTrue(vm.state.value.traffic.isNotEmpty())
        assertTrue(vm.state.value.traffic.all { it.origin == DataOrigin.DEMO })
    }
}

class MyLocationPointTest {
    @Test
    fun `my location is recognised by its tag, or by its label on points without a place id`() {
        // Review (qa15h3 pass 3): the label alone also matched a favourite that someone named «Моё местоположение».
        val label = "Моё местоположение"
        val here = GeoPoint(37.55, 126.97)
        assertTrue(MyLocationPoint.matches(MyLocationPoint.waypoint(here, label), label))
        assertTrue(MyLocationPoint.matches(Waypoint(here, label), label), "a route history entry keeps no place id")
        assertFalse(MyLocationPoint.matches(Waypoint(here, label, "fav:12"), label), "a favourite of that name is a fixed point")
        assertFalse(MyLocationPoint.matches(Waypoint(here, "Seoul"), label))
        assertFalse(MyLocationPoint.matches(null, label))
    }
}

class NavigationViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val voice = FakeVoiceGuide()
    private val reroutes = FakeRouteProvider(result = Outcome.Success(listOf(testLRoute("rerouted", 200.0))))
    private val destination = Waypoint(GeoPoint(37.57, 126.98), "Цель")

    private fun TestScope.createVm() = NavigationViewModel(
        FakeProviderSource(testProviders(routes = reroutes)), voice, FakeSettingsRepository(), FakeLocationSource(), SavedStateHandle(),
        FakeLiveSessionStore(), clock = { testScheduler.currentTime },
    ).also { advanceUntilIdle() }

    @Test
    fun `simulation advances, announces manoeuvres and arrives`() = runTest(main.dispatcher) {
        val vm = createVm()
        val route = testLRoute()
        vm.start(route, destination)
        advanceTimeBy(1_000)
        assertTrue(vm.state.value.active && vm.state.value.playing)
        assertTrue(voice.spoken.first().startsWith(NavigationViewModel.START_SPEECH))
        vm.setSpeed(8)
        advanceUntilIdle()
        assertTrue(vm.state.value.arrived)
        assertFalse(vm.state.value.playing)
        assertTrue(voice.spoken.any { it.startsWith("Через") && it.contains("поверните налево") })
        assertEquals(NavigationViewModel.ARRIVED_SPEECH, voice.spoken.last())
    }

    @Test
    fun `a route that stops short of the destination does not end in it`() = runTest(main.dispatcher) {
        // Emulator QA: a destination in the sea was «reached» at the end of a road 43 km away, with «Вы прибыли в пункт
        // назначения» (the planner already says «Маршрут заканчивается в 43 км от точки назначения»).
        val vm = createVm()
        val route = testLRoute()
        val offshore = Waypoint(GeoMath.destination(route.geometry.last(), 0.0, 1_100.0), "Море")
        vm.start(route, offshore)
        assertEquals("Конец маршрута", vm.state.value.route?.steps?.last()?.instruction, "the last step as shown on the way")
        vm.setSpeed(8)
        advanceUntilIdle()
        with(vm.state.value) {
            assertTrue(arrived)
            assertEquals(1_100.0, arrivedShortOfMeters!!, 1.0)
        }
        assertEquals("Маршрут закончился: ближе дорог нет. До точки назначения 1,1 километра.", voice.spoken.last())
        assertFalse(NavigationViewModel.ARRIVED_SPEECH in voice.spoken)
        assertTrue(voice.spoken.any { it.startsWith("Через") && it.endsWith("маршрут закончится") }, voice.spoken.toString())
        assertFalse(voice.spoken.any { "прибудете" in it }, voice.spoken.toString())
    }

    @Test
    fun `pause keeps position and resume continues`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.start(testLRoute(), destination)
        advanceTimeBy(5_500)
        vm.pause()
        val paused = vm.state.value.progress!!.distanceTravelledMeters
        advanceTimeBy(10_000)
        assertEquals(paused, vm.state.value.progress!!.distanceTravelledMeters)
        vm.resume()
        advanceTimeBy(3_000)
        assertTrue(vm.state.value.progress!!.distanceTravelledMeters > paused)
        vm.stop()
        assertFalse(vm.state.value.active)
    }

    @Test
    fun `deviation triggers the reroute hook`() = runTest(main.dispatcher) {
        val vm = createVm()
        vm.start(testLRoute(), destination)
        advanceTimeBy(3_000)
        vm.simulateDeviation()
        advanceTimeBy(6_000)
        assertEquals(1, vm.state.value.rerouteCount)
        assertEquals("rerouted", vm.state.value.route?.id)
        assertEquals(destination, reroutes.requests.single().destination)
        assertEquals(NavMessage.Rerouted, vm.state.value.message)
        assertTrue(voice.spoken.contains(NavigationViewModel.REROUTED_SPEECH))
        vm.stop()
    }

    @Test
    fun `failed reroute is reported and the preview continues`() = runTest(main.dispatcher) {
        reroutes.result = Outcome.Failure(AppError.RateLimited(5))
        val vm = createVm()
        vm.start(testLRoute(), destination)
        advanceTimeBy(2_000)
        vm.simulateDeviation()
        advanceTimeBy(6_000)
        assertEquals(NavMessage.RerouteFailed(AppError.RateLimited(5)), vm.state.value.message)
        assertFalse(vm.state.value.deviating)
        assertTrue(vm.state.value.playing)
        vm.stop()
    }

    @Test
    fun `spoken distances use russian plural forms`() {
        assertEquals("300 метров", NavigationViewModel.spokenDistance(310.0))
        assertEquals("50 метров", NavigationViewModel.spokenDistance(40.0))
        assertEquals("1 километр", NavigationViewModel.spokenDistance(1020.0))
        assertEquals("2 километра", NavigationViewModel.spokenDistance(2000.0))
        assertEquals("1,5 километра", NavigationViewModel.spokenDistance(1540.0))
    }
}
