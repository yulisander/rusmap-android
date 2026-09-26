package com.alex.rusmap.ui

import androidx.lifecycle.SavedStateHandle
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.Maneuver
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.RouteStep
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.provider.RouteProvider
import com.alex.rusmap.core.domain.route.RouteSimulator
import com.alex.rusmap.core.domain.testing.FakeRouteProvider
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.core.domain.testing.testLRoute
import com.alex.rusmap.testing.FakeLiveSessionStore
import com.alex.rusmap.testing.FakeLocationSource
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.FakeVoiceGuide
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.testing.testProviders
import com.alex.rusmap.ui.navigation.GpsSignal
import com.alex.rusmap.ui.navigation.InterruptedSession
import com.alex.rusmap.ui.navigation.NavMessage
import com.alex.rusmap.ui.navigation.NavMode
import com.alex.rusmap.ui.navigation.NavigationViewModel
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/**
 * Live GPS navigation driven by a fake location stream on virtual time (deterministic): permission handling, fix
 * screening, the signal watchdog, reroute policy, cancellation, lifecycle suspension and process-death restoration.
 */
class LiveNavigationViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val voice = FakeVoiceGuide()
    private val location = FakeLocationSource(permission = true)
    private val route = testLRoute()
    private val destination = Waypoint(route.geometry.last(), "Цель")
    private val along = RouteSimulator(route.geometry, speedMetersPerSecond = 10.0)
    private val routes = ScriptedRouteProvider()
    private val created = mutableListOf<NavigationViewModel>()

    /**
     * Runs a test and always stops every view model afterwards: live guidance keeps a watchdog ticking on the shared
     * virtual-time scheduler, which would otherwise keep runTest from finishing when an assertion fails.
     */
    private fun liveTest(body: suspend TestScope.() -> Unit) = runTest(main.dispatcher) {
        try {
            body()
        } finally {
            created.forEach { it.stop() }
        }
    }

    /** Records when routes were requested; can hold a request open to test cancellation. */
    private class ScriptedRouteProvider : RouteProvider {
        private val delegate = FakeRouteProvider()
        override val info get() = delegate.info
        var clock: () -> Long = { 0L }
        var result: Outcome<List<Route>> = Outcome.Success(listOf(testLRoute("rerouted")))

        /** Answers each request instead of [result] when set. */
        var answer: ((RouteRequest) -> Outcome<List<Route>>)? = null
        var gate: CompletableDeferred<Unit>? = null
        val requests = mutableListOf<RouteRequest>()
        val requestTimes = mutableListOf<Long>()
        override fun capabilities(mode: TravelMode) = delegate.capabilities(mode)
        override suspend fun route(request: RouteRequest): Outcome<List<Route>> {
            requests += request
            requestTimes += clock()
            gate?.await()
            return answer?.invoke(request) ?: result
        }
    }

    private fun TestScope.createVm(
        savedState: SavedStateHandle = SavedStateHandle(),
        sessionStore: FakeLiveSessionStore = FakeLiveSessionStore(),
    ): NavigationViewModel {
        routes.clock = { testScheduler.currentTime }
        return NavigationViewModel(
            FakeProviderSource(testProviders(routes = routes)),
            voice,
            FakeSettingsRepository(),
            location,
            savedState,
            sessionStore,
            clock = { testScheduler.currentTime },
            wallClock = { WALL_EPOCH + testScheduler.currentTime },
        ).also {
            created += it
            runCurrent()
        }
    }

    /** A fix [metersAlong] the test route, optionally [lateralMeters] to its right, delivered after one second. */
    private suspend fun TestScope.emitAt(
        metersAlong: Double,
        lateralMeters: Double = 0.0,
        accuracy: Float? = 5f,
        ageMillis: Long = 0L,
        advanceMillis: Long = 1_000L,
    ) {
        advanceTimeBy(advanceMillis)
        val onRoute = along.fixAt(metersAlong)
        val point = if (lateralMeters == 0.0) onRoute.position else GeoMath.destination(onRoute.position, onRoute.bearing + 90.0, lateralMeters)
        location.fixes.emit(fixAt(point, accuracy, ageMillis, bearing = onRoute.bearing.toFloat()))
        runCurrent()
    }

    private fun TestScope.fixAt(point: GeoPoint, accuracy: Float? = 5f, ageMillis: Long = 0L, bearing: Float? = null): LocationFix {
        val time = testScheduler.currentTime - ageMillis
        return LocationFix(point, accuracy, bearing, speedMetersPerSecond = 10f, timeMillis = WALL_EPOCH + time, elapsedRealtimeMillis = time)
    }

    private val subscribers get() = location.fixes.subscriptionCount.value

    @Test
    fun `live navigation needs the location permission and enabled location services`() = liveTest {
        location.permission = false
        val vm = createVm()
        assertFalse(vm.startLive(route, destination))
        assertFalse(vm.state.value.active)
        assertEquals(NavMessage.LocationPermissionRequired, vm.state.value.message)
        assertTrue(location.requests.isEmpty())

        location.permission = true
        location.enabled = false
        vm.onMessageShown()
        assertFalse(vm.startLive(route, destination))
        assertEquals(NavMessage.LocationDisabled, vm.state.value.message)
        assertEquals(0, subscribers)
    }

    @Test
    fun `live navigation needs precise location, the approximate one is not enough`() = liveTest {
        // Emulator QA: with only approximate location granted («Приблизительное» in the system dialog) live guidance
        // started and soon claimed «Сигнал GPS потерян»: the platform delivers approximate fixes every 10 minutes at
        // most, kilometres off. Starting or resuming asks for precise location instead.
        location.precise = false
        val vm = createVm()
        assertFalse(vm.startLive(route, destination))
        assertFalse(vm.state.value.active)
        assertEquals(NavMessage.PreciseLocationRequired, vm.state.value.message)
        assertTrue(location.requests.isEmpty())

        location.precise = true
        val handle = SavedStateHandle()
        val first = createVm(handle)
        first.startLive(route, destination)
        runCurrent()
        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        first.stop()
        location.precise = false
        val resumed = createVm(restored)
        resumed.resumeInterrupted()
        with(resumed.state.value) {
            assertEquals(NavMessage.PreciseLocationRequired, message)
            assertFalse(resuming)
            assertNotNull(interrupted, "the user can resume after allowing precise location")
        }
    }

    @Test
    fun `live fixes advance progress, announce manoeuvres and finish at the destination`() = liveTest {
        val vm = createVm()
        assertTrue(vm.startLive(route, destination))
        runCurrent()
        with(vm.state.value) {
            assertEquals(NavMode.LIVE, mode)
            assertEquals(GpsSignal.WAITING, signal)
            assertTrue(keepScreenOn)
        }
        assertEquals(NavigationViewModel.LIVE_INTERVAL_MS to true, location.requests.single())
        assertTrue(voice.spoken.first().startsWith(NavigationViewModel.START_LIVE_SPEECH))

        var previousRemaining = Double.MAX_VALUE
        var meters = 0.0
        while (!vm.state.value.arrived && meters <= 2_100.0) {
            emitAt(meters)
            val progress = assertNotNull(vm.state.value.progress)
            assertTrue(progress.distanceRemainingMeters <= previousRemaining + 1e-6)
            previousRemaining = progress.distanceRemainingMeters
            meters += 10.0
        }
        val state = vm.state.value
        assertTrue(state.arrived)
        assertFalse(state.playing)
        assertFalse(state.keepScreenOn)
        assertEquals(GpsSignal.GOOD, state.signal)
        assertTrue(meters >= 1_960.0, "arrival must not be announced early (at $meters m)")
        assertTrue(voice.spoken.contains("Через 300 метров поверните налево"), voice.spoken.toString())
        assertTrue(voice.spoken.contains("Поверните налево"))
        assertTrue(voice.spoken.any { it.startsWith("Через") && it.contains("вы прибудете в пункт назначения") }, voice.spoken.toString())
        assertEquals(NavigationViewModel.ARRIVED_SPEECH, voice.spoken.last())
        assertEquals(1, voice.spoken.count { it == NavigationViewModel.ARRIVED_SPEECH })
        assertEquals(0, subscribers, "location updates stop at the destination")
        assertTrue(routes.requests.isEmpty())
    }

    @Test
    fun `stale, inaccurate and coarse fixes never drive guidance decisions`() = liveTest {
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()

        emitAt(100.0, ageMillis = 60_000) // an old "last known" position
        assertNull(vm.state.value.progress)
        assertEquals(GpsSignal.WAITING, vm.state.value.signal)

        emitAt(110.0, accuracy = 250f)
        assertNull(vm.state.value.progress)
        assertEquals(GpsSignal.WEAK, vm.state.value.signal)

        emitAt(120.0)
        assertEquals(120.0, vm.state.value.progress!!.distanceTravelledMeters, 2.0)
        assertEquals(GpsSignal.GOOD, vm.state.value.signal)

        // 200 m beside the route but with ±60 m accuracy: shown, yet not trusted to prove a departure.
        repeat(20) { i -> emitAt(130.0 + i * 10, lateralMeters = 200.0, accuracy = 60f) }
        assertEquals(GpsSignal.WEAK, vm.state.value.signal)
        assertFalse(vm.state.value.deviating)
        assertTrue(routes.requests.isEmpty())
        vm.stop()
    }

    @Test
    fun `signal watchdog reports a lost or disabled signal and its recovery`() = liveTest {
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(50.0)
        assertEquals(GpsSignal.GOOD, vm.state.value.signal)

        advanceTimeBy(NavigationViewModel.SIGNAL_LOST_MS + 1_500)
        assertEquals(GpsSignal.LOST, vm.state.value.signal)
        advanceTimeBy(30_000)
        assertEquals(1, voice.spoken.count { it == NavigationViewModel.SIGNAL_LOST_SPEECH })
        assertTrue(vm.state.value.keepScreenOn, "guidance keeps running while waiting for the signal")

        emitAt(60.0)
        assertEquals(GpsSignal.GOOD, vm.state.value.signal)

        location.enabled = false
        advanceTimeBy(NavigationViewModel.WATCHDOG_TICK_MS + 100)
        assertEquals(GpsSignal.DISABLED, vm.state.value.signal)
        vm.stop()
        runCurrent()
        assertEquals(0, subscribers)
    }

    @Test
    fun `no first fix is reported as a lost signal without a voice alarm`() = liveTest {
        val vm = createVm()
        vm.startLive(route, destination)
        advanceTimeBy(NavigationViewModel.FIRST_FIX_TIMEOUT_MS - 1_000)
        assertEquals(GpsSignal.WAITING, vm.state.value.signal)
        advanceTimeBy(3_000)
        assertEquals(GpsSignal.LOST, vm.state.value.signal)
        assertFalse(voice.spoken.contains(NavigationViewModel.SIGNAL_LOST_SPEECH))
        vm.stop()
    }

    @Test
    fun `a confirmed departure reroutes with cooldown and a storm cap`() = liveTest {
        // Every new route starts where the user is and heads north, while the user carries on east 150 m off the first
        // route: they leave each new route at once, and the policy alone limits the requests. (A new route that does
        // not start at the user is waited for instead: `a route that cannot start where the user is …`.)
        routes.answer = { request ->
            val start = request.origin.point
            Outcome.Success(listOf(testLRoute("rerouted").copy(geometry = listOf(start, GeoMath.destination(start, 0.0, 2_000.0), destination.point))))
        }
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(100.0)
        // Drift away from the route (plausible speed) and stay 150 m off it.
        var k = 1
        while (testScheduler.currentTime < 170_000) {
            emitAt(100.0 + k * 10, lateralMeters = minOf(30.0 * k, 150.0))
            k++
        }
        val times = routes.requestTimes
        assertTrue(times.first() >= 5_000, "departure must persist before the first reroute: $times")
        times.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 15_000, "reroutes too close: $times") }
        assertEquals(6, times.size, "at most 6 reroutes per 10 minutes: $times")
        assertEquals(6, vm.state.value.rerouteCount)
        assertEquals(destination, routes.requests.last().destination)
        assertEquals(NavigationViewModel.CURRENT_POSITION_LABEL, routes.requests.last().origin.label)
        assertTrue(voice.spoken.contains(NavigationViewModel.REROUTED_SPEECH))
        vm.stop()
    }

    @Test
    fun `failed reroutes back off and keep the user informed`() = liveTest {
        routes.result = Outcome.Failure(AppError.Network)
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(100.0)
        var k = 1
        while (testScheduler.currentTime < 120_000) {
            emitAt(100.0 + k * 10, lateralMeters = minOf(30.0 * k, 150.0))
            k++
        }
        val gaps = routes.requestTimes.zipWithNext { a, b -> b - a }
        assertTrue(gaps.isNotEmpty(), "${routes.requestTimes}")
        assertTrue(gaps[0] >= 30_000, "first retry after the doubled interval: $gaps")
        if (gaps.size > 1) assertTrue(gaps[1] >= 60_000, "second retry doubles again: $gaps")
        assertEquals(NavMessage.RerouteFailed(AppError.Network), vm.state.value.message)
        assertTrue(vm.state.value.deviating, "a live user stays off route after a failed reroute")
        assertTrue(vm.state.value.active && vm.state.value.playing)
        vm.stop()
    }

    @Test
    fun `stopping during a reroute cancels it and a reroute never cancels location updates`() = liveTest {
        val gate = CompletableDeferred<Unit>()
        routes.gate = gate
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(100.0)
        var k = 1
        while (!vm.state.value.rerouting) {
            emitAt(100.0 + k * 10, lateralMeters = minOf(30.0 * k, 150.0))
            k++
        }
        assertEquals(1, subscribers, "location updates continue while the new route is requested")
        val before = vm.state.value.position!!.point
        emitAt(100.0 + k * 10, lateralMeters = 150.0)
        assertTrue(vm.state.value.position!!.point != before, "the position keeps moving during a reroute")

        vm.stop()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        with(vm.state.value) {
            assertFalse(active)
            assertNull(route)
            assertEquals(0, rerouteCount)
            assertNull(message)
        }
        assertEquals(0, subscribers)
    }

    @Test
    fun `a completed reroute continues guidance on the new route`() = liveTest {
        val gate = CompletableDeferred<Unit>()
        routes.gate = gate
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(100.0)
        var k = 1
        while (!vm.state.value.rerouting) {
            emitAt(100.0 + k * 10, lateralMeters = minOf(30.0 * k, 150.0))
            k++
        }
        gate.complete(Unit)
        runCurrent()
        with(vm.state.value) {
            assertFalse(rerouting)
            assertEquals("rerouted", route?.id)
            assertEquals(1, rerouteCount)
            assertEquals(NavMessage.Rerouted, message)
            assertTrue(playing)
        }
        // Back on the route: the first fix is a jump for the fix filter, the second one confirms it.
        emitAt(100.0 + k * 10)
        emitAt(110.0 + k * 10)
        assertFalse(vm.state.value.deviating)
        assertEquals(110.0 + k * 10, vm.state.value.progress!!.distanceTravelledMeters, 5.0)
        assertEquals(1, subscribers)
        vm.stop()
    }

    @Test
    fun `location reduced to approximate in the background pauses live guidance`() = liveTest {
        // Review of QA-027: reducing RusMap to approximate location in the system settings keeps the process alive
        // (emulator: same location registration after `pm revoke … ACCESS_FINE_LOCATION`). Coming back restarted live
        // guidance on approximate fixes, which soon claimed «Сигнал GPS потерян».
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(100.0)
        vm.onBackground()
        runCurrent()
        location.precise = false
        vm.onForeground()
        runCurrent()
        with(vm.state.value) {
            assertTrue(active)
            assertFalse(playing, "paused, not waiting for fixes that come every 10 minutes")
            assertEquals(NavMessage.PreciseLocationRequired, message)
        }
        assertEquals(0, subscribers)
        vm.onMessageShown()
        vm.resume()
        assertFalse(vm.state.value.playing)
        assertEquals(NavMessage.PreciseLocationRequired, vm.state.value.message)

        location.precise = true
        vm.resume()
        runCurrent()
        assertTrue(vm.state.value.playing)
        assertEquals(1, subscribers)
    }

    @Test
    fun `precise location lost while guidance is on screen pauses it instead of reporting a lost signal`() = liveTest {
        // QA backlog: with RusMap still visible (split screen, a permission shortcut) the watchdog only checked that
        // location was on. Once only rare approximate fixes came, it announced «Сигнал GPS потерян» although precise
        // location was what was missing. (The Android 16 emulator kills the app on such a revoke; not every device does.)
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(100.0)
        location.precise = false
        advanceTimeBy(NavigationViewModel.SIGNAL_LOST_MS + 2 * NavigationViewModel.WATCHDOG_TICK_MS)
        runCurrent()
        with(vm.state.value) {
            assertTrue(active)
            assertFalse(playing, "paused with the requirement, not waiting for approximate fixes")
            assertEquals(NavMessage.PreciseLocationRequired, message)
            assertTrue(signal != GpsSignal.LOST, "not reported as a lost GPS signal")
        }
        assertFalse(voice.spoken.contains(NavigationViewModel.SIGNAL_LOST_SPEECH))
        assertEquals(0, subscribers, "no location registration while paused")

        location.precise = true
        vm.onMessageShown()
        vm.resume()
        runCurrent()
        assertTrue(vm.state.value.playing)
        assertEquals(1, subscribers)

        location.permission = false
        advanceTimeBy(2 * NavigationViewModel.WATCHDOG_TICK_MS)
        runCurrent()
        assertFalse(vm.state.value.playing)
        assertEquals(NavMessage.LocationPermissionRequired, vm.state.value.message)
        assertEquals(0, subscribers)
    }

    @Test
    fun `background suspends live guidance honestly and foreground resumes it`() = liveTest {
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(100.0)
        vm.onBackground()
        runCurrent()
        with(vm.state.value) {
            assertTrue(suspendedInBackground)
            assertFalse(keepScreenOn)
            assertTrue(active && playing)
        }
        assertEquals(0, subscribers, "no location updates in the background")
        val spokenBefore = voice.spoken.size

        advanceTimeBy(20_000)
        location.fixes.emit(fixAt(along.fixAt(300.0).position)) // nobody listens; kept as "last known"
        advanceTimeBy(15_000)
        assertEquals(100.0, vm.state.value.progress!!.distanceTravelledMeters, 2.0)
        assertEquals(spokenBefore, voice.spoken.size)

        vm.onForeground()
        runCurrent()
        with(vm.state.value) {
            assertFalse(suspendedInBackground)
            assertEquals(NavMessage.ResumedAfterBackground, message)
            assertEquals(GpsSignal.WAITING, signal)
            assertTrue(keepScreenOn)
        }
        assertEquals(1, subscribers)
        // The replayed position is 15 s old and must not be used.
        assertEquals(100.0, vm.state.value.progress!!.distanceTravelledMeters, 2.0)
        emitAt(600.0)
        assertEquals(600.0, vm.state.value.progress!!.distanceTravelledMeters, 2.0)
        assertEquals(GpsSignal.GOOD, vm.state.value.signal)
        vm.stop()
    }

    @Test
    fun `pause stops location updates and resume restarts them`() = liveTest {
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(100.0)
        vm.pause()
        runCurrent()
        assertFalse(vm.state.value.playing)
        assertFalse(vm.state.value.keepScreenOn)
        assertEquals(0, subscribers)
        advanceTimeBy(30_000)
        assertEquals(100.0, vm.state.value.progress!!.distanceTravelledMeters, 2.0)
        vm.resume()
        runCurrent()
        assertTrue(vm.state.value.playing)
        assertTrue(vm.state.value.keepScreenOn)
        // The replayed last fix is 30 s old by now: guidance waits for a fresh one.
        assertEquals(GpsSignal.WAITING, vm.state.value.signal)
        assertEquals(1, subscribers)
        emitAt(400.0)
        assertEquals(400.0, vm.state.value.progress!!.distanceTravelledMeters, 2.0)
        vm.stop()
    }

    @Test
    fun `an interrupted live session is restored after process death and resumed from the current position`() =
        liveTest {
            val handle = SavedStateHandle()
            val first = createVm(handle)
            first.startLive(route, destination)
            runCurrent()
            // Process death: Android persists the handle and gives its contents to a brand-new view model.
            val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
            first.stop()
            runCurrent()

            val second = createVm(restored)
            assertEquals(InterruptedSession(destination, TravelMode.CAR), second.state.value.interrupted)
            assertFalse(second.state.value.active)

            second.resumeInterrupted()
            runCurrent()
            assertTrue(second.state.value.resuming)
            val here = along.fixAt(40.0).position
            advanceTimeBy(2_000)
            location.fixes.emit(fixAt(here))
            runCurrent()

            with(second.state.value) {
                assertTrue(active)
                assertEquals(NavMode.LIVE, mode)
                assertEquals("rerouted", route?.id)
                assertNull(interrupted)
                assertFalse(resuming)
            }
            assertEquals(here, routes.requests.single().origin.point)
            assertEquals(destination, routes.requests.single().destination)
            second.stop()
            assertTrue(restored.keys().isEmpty(), "a finished session leaves nothing to restore")
        }

    @Test
    fun `restoration ignores corrupted state and dismissing forgets the session`() = liveTest {
        val corrupted = SavedStateHandle(
            mapOf(
                "nav.live.destination.lat" to 123.0,
                "nav.live.destination.lon" to 126.9,
                "nav.live.destination.label" to "X",
                "nav.live.mode" to "CAR",
            ),
        )
        assertNull(createVm(corrupted).state.value.interrupted)

        val handle = SavedStateHandle()
        val first = createVm(handle)
        first.startLive(route, destination)
        runCurrent()
        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        first.stop()
        val vm = createVm(restored)
        assertNotNull(vm.state.value.interrupted)
        vm.dismissInterrupted()
        assertNull(vm.state.value.interrupted)
        assertTrue(restored.keys().isEmpty())
    }

    @Test
    fun `resuming without any usable fix fails honestly`() = liveTest {
        val handle = SavedStateHandle()
        val first = createVm(handle)
        first.startLive(route, destination)
        runCurrent()
        val restored = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        first.stop()
        val vm = createVm(restored)
        vm.resumeInterrupted()
        advanceTimeBy(NavigationViewModel.RESUME_FIX_TIMEOUT_MS + 1_000)
        with(vm.state.value) {
            assertFalse(resuming)
            assertFalse(active)
            assertEquals(NavMessage.NoLocationFix, message)
            assertNotNull(interrupted, "the user can try again")
        }
        assertTrue(routes.requests.isEmpty())
    }

    @Test
    fun `simulation and live guidance are distinct modes`() = liveTest {
        val vm = createVm()
        vm.startSimulation(route, destination)
        runCurrent()
        assertEquals(NavMode.SIMULATION, vm.state.value.mode)
        assertTrue(location.requests.isEmpty(), "the simulation never reads the real location")
        vm.startLive(route, destination)
        runCurrent()
        assertEquals(NavMode.LIVE, vm.state.value.mode)
        vm.simulateDeviation()
        assertFalse(vm.state.value.simulatedOffset, "deviation can only be simulated in the preview")
        vm.stop()
    }

    private companion object {
        const val WALL_EPOCH = 1_758_790_800_000L
    }

    /** The L route with a stop at the corner: DEPART, intermediate ARRIVE, DEPART, final ARRIVE. */
    private fun routeWithStop(): Route {
        val start = route.geometry.first()
        val corner = route.geometry[10]
        fun step(type: ManeuverType, at: GeoPoint, text: String) = RouteStep(Maneuver(type, null, at), null, null, 1_000.0, 100.0, text, text)
        return route.copy(
            id = "with-stop",
            steps = listOf(
                step(ManeuverType.DEPART, start, "Двигайтесь на восток"),
                step(ManeuverType.ARRIVE, corner, "Вы прибыли в промежуточную точку"),
                step(ManeuverType.DEPART, corner, "Двигайтесь на север"),
                step(ManeuverType.ARRIVE, route.geometry.last(), "Вы прибыли в пункт назначения"),
            ),
        )
    }

    private val stop = Waypoint(route.geometry[10], "Остановка")

    @Test
    fun `a reroute keeps the stops that are still ahead`() = liveTest {
        val vm = createVm()
        vm.startLive(routeWithStop(), destination, listOf(stop))
        runCurrent()
        emitAt(100.0)
        var k = 1
        while (routes.requests.isEmpty()) {
            emitAt(100.0 + k * 10, lateralMeters = minOf(30.0 * k, 150.0))
            k++
        }
        assertEquals(listOf(stop), routes.requests.single().via, "the stop is not silently dropped")
        vm.stop()
    }

    @Test
    fun `a passed stop is no longer requested and is not restored`() = liveTest {
        val handle = SavedStateHandle()
        val vm = createVm(handle)
        vm.startLive(routeWithStop(), destination, listOf(stop))
        runCurrent()
        var meters = 800.0
        while (meters <= 1_100.0) {
            emitAt(meters)
            meters += 10.0
        }
        assertTrue(vm.state.value.via.isEmpty(), "the stop at the corner has been reached")
        val restored = createVm(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) }))
        assertEquals(emptyList(), restored.state.value.interrupted?.via)
        var k = 1
        while (routes.requests.isEmpty()) {
            emitAt(1_100.0 + k * 10, lateralMeters = minOf(30.0 * k, 150.0))
            k++
        }
        assertTrue(routes.requests.single().via.isEmpty())
        vm.stop()
    }

    @Test
    fun `an interrupted session with stops resumes through them`() = liveTest {
        val handle = SavedStateHandle()
        val first = createVm(handle)
        first.startLive(routeWithStop(), destination, listOf(stop))
        runCurrent()
        val restoredHandle = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        first.stop()
        val vm = createVm(restoredHandle)
        assertEquals(InterruptedSession(destination, TravelMode.CAR, listOf(stop)), vm.state.value.interrupted)
        vm.resumeInterrupted()
        runCurrent()
        advanceTimeBy(1_000)
        location.fixes.emit(fixAt(along.fixAt(20.0).position))
        runCurrent()
        assertEquals(listOf(stop), routes.requests.single().via)
        assertEquals(listOf(stop), vm.state.value.via)
        vm.stop()
    }

    @Test
    fun `a session Android ended on screen is offered again although no saved state was written`() = liveTest {
        // Emulator QA: live guidance on screen → precise location revoked → Android 16 killed RusMap at once (adj 0), and
        // the relaunch showed the plain map: the saved instance state is only written when RusMap leaves the screen.
        val disk = FakeLiveSessionStore()
        val first = createVm(sessionStore = disk)
        first.startLive(routeWithStop(), destination, listOf(stop))
        runCurrent()
        val recorded = assertNotNull(disk.saved, "the running session is kept on disk")
        assertEquals(InterruptedSession(destination, TravelMode.CAR, listOf(stop)), recorded)
        first.stop() // Only ends the old view model's jobs; its process is gone in the real case.

        val store = FakeLiveSessionStore(interruptedOnScreen = recorded)
        val handle = SavedStateHandle()
        val vm = createVm(handle, store)
        assertEquals(recorded, vm.state.value.interrupted)
        // Kept in both again: a later background kill, or another crash while the offer is shown, still has it.
        assertEquals(recorded, store.saved)
        assertEquals(recorded, createVm(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })).state.value.interrupted)

        vm.resumeInterrupted()
        runCurrent()
        advanceTimeBy(1_000)
        location.fixes.emit(fixAt(along.fixAt(20.0).position))
        runCurrent()
        assertTrue(vm.state.value.active)
        assertEquals(NavMode.LIVE, vm.state.value.mode)
        assertEquals(listOf(stop), routes.requests.single().via)
        vm.stop()
        assertNull(store.saved, "a finished session leaves nothing on disk")
    }

    @Test
    fun `sessions the user ended or finished leave nothing on disk`() = liveTest {
        val store = FakeLiveSessionStore()
        val vm = createVm(sessionStore = store)
        vm.startLive(route, destination)
        runCurrent()
        assertNotNull(store.saved)
        vm.stop() // «Завершить»
        assertNull(store.saved)

        vm.startLive(route, destination)
        runCurrent()
        vm.startSimulation(route, destination) // A preview replaces the live session.
        assertNull(store.saved)
        vm.stop()

        vm.startLive(route, destination)
        runCurrent()
        var meters = 0.0
        while (!vm.state.value.arrived && meters <= 2_100.0) {
            emitAt(meters)
            meters += 10.0
        }
        assertTrue(vm.state.value.arrived)
        assertNull(store.saved, "arrived: nothing to continue")

        val offered = FakeLiveSessionStore(interruptedOnScreen = InterruptedSession(destination, TravelMode.CAR))
        val next = createVm(sessionStore = offered)
        assertNotNull(next.state.value.interrupted)
        next.dismissInterrupted() // «Не нужно»
        assertNull(offered.saved)

        // The activity finished for good (not recreated): the view model is cleared and forgets the session.
        val cleared = FakeLiveSessionStore()
        val last = createVm(sessionStore = cleared)
        last.startLive(route, destination)
        runCurrent()
        val owner = androidx.lifecycle.ViewModelStore()
        val factory = object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = last as T
        }
        androidx.lifecycle.ViewModelProvider(owner, factory)[NavigationViewModel::class.java]
        owner.clear()
        assertNull(cleared.saved)
    }

    @Test
    fun `a route planned from my location is asked for again when guidance starts away from it`() = liveTest {
        // Emulator QA: planned from «Моё местоположение», walked ~340 m away, «Начать навигацию» → the old route's first
        // turn and «Вы отклонились от маршрута», and only after the departure was confirmed a route from there.
        val vm = createVm()
        assertTrue(vm.startLive(route, destination, fromMyLocation = true))
        runCurrent()
        emitAt(0.0, lateralMeters = 300.0)
        assertEquals(1, routes.requests.size, "the route is asked for from where the user is, at once")
        val request = routes.requests.single()
        assertEquals(GeoMath.destination(route.geometry.first(), 180.0, 300.0).latitude, request.origin.point.latitude, 1e-6)
        with(vm.state.value) {
            assertFalse(deviating, "not a departure from a route the user never took")
            assertEquals("rerouted", this.route?.id)
            assertEquals(NavMessage.RoutedFromHere, message)
            assertFalse(rerouting)
        }
        assertEquals(NavigationViewModel.START_LIVE_SPEECH, voice.spoken.first(), "no first turn of the old route")
        assertTrue(voice.spoken.last().startsWith(NavigationViewModel.ROUTED_FROM_HERE_SPEECH), voice.spoken.toString())
        vm.stop()
    }

    @Test
    fun `a route planned from my location starts as usual while the user is on it`() = liveTest {
        val vm = createVm()
        vm.startLive(route, destination, fromMyLocation = true)
        runCurrent()
        emitAt(20.0)
        assertTrue(routes.requests.isEmpty())
        assertTrue("Двигайтесь на восток" in voice.spoken, "the first turn once the route fits: ${voice.spoken}")
        assertNull(vm.state.value.message)
        assertEquals(20.0, vm.state.value.progress!!.distanceTravelledMeters, 2.0)
        vm.stop()
    }

    @Test
    fun `starting away from a route planned elsewhere is still a departure to confirm`() = liveTest {
        val vm = createVm()
        vm.startLive(route, destination)
        runCurrent()
        emitAt(0.0, lateralMeters = 300.0)
        assertTrue(vm.state.value.deviating)
        assertTrue(routes.requests.isEmpty(), "a departure is confirmed before a new route is asked for")
        vm.stop()
    }

    @Test
    fun `a route that cannot start where the user is waits for them instead of being asked for again`() = liveTest {
        // Emulator QA: guidance started on a mountain 1,1 km from the nearest road; the route from there begins at that
        // road again, and the screen said «Вы отклонились от маршрута» — with good GPS a reroute (and «Маршрут
        // перестроен») every 15 s, six times in ten minutes, each returning the same route.
        val vm = createVm()
        vm.startLive(route, destination, fromMyLocation = true)
        runCurrent()
        emitAt(0.0, lateralMeters = 400.0)
        assertEquals(1, routes.requests.size, "asked for from here; the rerouted test route starts at the same road")

        repeat(60) { emitAt(0.0, lateralMeters = 400.0 - it) }
        assertEquals(1, routes.requests.size, "the same route is not asked for again on the way to it")
        assertEquals(0, voice.spoken.count { it == NavigationViewModel.REROUTED_SPEECH })
        assertEquals(341.0, vm.state.value.toRouteMeters!!, 1.0, "«До маршрута 341 м» instead of «Вы отклонились от маршрута»")

        // On the route (the first fix is a jump for the fix filter, the second one confirms it).
        emitAt(20.0)
        emitAt(30.0)
        with(vm.state.value) {
            assertNull(toRouteMeters, "on the route: guidance as usual")
            assertFalse(deviating)
            assertEquals(30.0, progress!!.distanceTravelledMeters, 2.0)
        }
        repeat(20) { emitAt(40.0 + it, lateralMeters = 400.0) }
        assertEquals(2, routes.requests.size, "a real departure afterwards is rerouted as before (no reroute used up)")
        vm.stop()
    }

    @Test
    fun `a new route that starts a little way off is a usual departure, not a wait`() = liveTest {
        // Emulator QA: a departure into Seoul Station's rail yard was rerouted from a walkway 80 m away; «До маршрута
        // 80 м: ближе дорог нет» was wrong there, and holding reroutes after a bad city fix would delay the next one.
        val vm = createVm()
        vm.startLive(route, destination, fromMyLocation = true)
        runCurrent()
        emitAt(0.0, lateralMeters = 150.0)
        assertEquals(1, routes.requests.size)
        assertNull(vm.state.value.toRouteMeters)
        repeat(30) { emitAt(0.0, lateralMeters = 150.0) }
        assertTrue(vm.state.value.deviating, "«Вы отклонились от маршрута»")
        assertTrue(routes.requests.size > 1, "departures are rerouted as usual: ${routes.requests.size}")
        vm.stop()
    }

    @Test
    fun `going farther away from a route that could not start at the user asks for a new one`() = liveTest {
        val vm = createVm()
        vm.startLive(route, destination, fromMyLocation = true)
        runCurrent()
        emitAt(0.0, lateralMeters = 400.0)
        assertEquals(400.0, vm.state.value.toRouteMeters!!, 1.0)
        val farther = 400.0 + NavigationViewModel.JOIN_SLACK_METERS + 50.0
        emitAt(0.0, lateralMeters = farther)
        emitAt(0.0, lateralMeters = farther) // confirms the jump
        assertNull(vm.state.value.toRouteMeters, "no longer waiting for the user on the way to that route")
        assertTrue(vm.state.value.deviating)
        repeat(20) { emitAt(0.0, lateralMeters = farther) }
        assertEquals(2, routes.requests.size, "another road may now be nearer: asked for again from here")
        assertEquals(farther, vm.state.value.toRouteMeters!!, 1.0, "the test route starts at the same road again")
        vm.stop()
    }
}

