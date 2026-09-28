package com.alex.rusmap.ui

import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.signal.OverpassStaticSignalProvider
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.core.domain.provider.ProviderInfo
import com.alex.rusmap.core.domain.provider.StaticSignalProvider
import com.alex.rusmap.core.domain.provider.StaticSignalReport
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.signal.SignalFreshness
import com.alex.rusmap.core.domain.signal.StaticSignalPolicy
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.testing.testProviders
import com.alex.rusmap.ui.signals.SignalMapInputs
import com.alex.rusmap.ui.signals.SignalsUiState
import com.alex.rusmap.ui.signals.StaticLayerStatus
import com.alex.rusmap.ui.signals.TrafficSignalsViewModel
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class TrafficSignalsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val wall0 = 1_790_000_000_000L
    private val user = GeoPoint(37.5636, 126.9850)
    private val crossing = SignalSite("1175", "Тест", GeoMath.destination(user, 0.0, 150.0))
    private val settings = FakeSettingsRepository()

    /** A live source whose answers are computed from the test's virtual wall clock by [plan]. */
    private inner class ScriptedSignals(override val pollIntervalMillis: Long = 3_000L) : TrafficSignalProvider {
        override val status: SignalSourceStatus = SignalSourceStatus.Live("Тестовый источник")
        override val maxSitesPerPoll: Int = 1
        var sites = listOf(crossing)
        var clock: () -> Long = { wall0 }
        /** (phase, remaining ms) of the northbound straight-ahead signal at a wall time; null: the request fails. */
        var plan: (Long) -> Pair<SignalPhase, Long>? = { null }
        /** Every approach of an intersection at once (browsing): travel bearing → (phase, remaining ms). */
        var approaches: ((Long) -> Map<Double, Pair<SignalPhase, Long>>)? = null
        /** What a request that [plan] does not answer fails with. */
        var failure: AppError = AppError.Network
        val signalCalls = mutableListOf<Long>()
        val askedSites = mutableListOf<List<String>>()

        override suspend fun sitesNear(center: GeoPoint, radiusMeters: Double): Outcome<List<SignalSite>> = Outcome.Success(sites)

        override suspend fun signals(sites: List<SignalSite>): Outcome<SignalSnapshot> {
            val now = clock()
            signalCalls += now - wall0
            askedSites += sites.map { it.id }
            approaches?.let { all ->
                val indications = sites.flatMap { site ->
                    all(now).map { (travel, state) -> SignalIndication(site.id, site.location, travel, SignalMovement.STRAIGHT, state.first, state.second, now) }
                }
                return Outcome.Success(SignalSnapshot(indications, providerNowMillis = now))
            }
            val (phase, remaining) = plan(now) ?: return Outcome.Failure(failure)
            val indications = sites.map { SignalIndication(it.id, it.location, 0.0, SignalMovement.STRAIGHT, phase, remaining, observedAtMillis = now) }
            return Outcome.Success(SignalSnapshot(indications, providerNowMillis = now))
        }
    }

    /** OpenStreetMap lights: a fixed list, filtered to the asked area; records every area asked for. */
    private class FakeStaticSignals(var signals: List<StaticSignal> = emptyList()) : StaticSignalProvider {
        override val info: ProviderInfo = ProviderCatalog.OSM_TRAFFIC_SIGNALS
        val asked = mutableListOf<BoundingBox>()
        var failure: AppError? = null
        var origin = DataOrigin.LIVE
        override var lastReport: StaticSignalReport? = null
        override suspend fun signalsIn(area: BoundingBox): Outcome<List<StaticSignal>> {
            asked += area
            lastReport = StaticSignalReport(asked.size.toLong(), 1, 0, emptyList(), null, null, failure)
            failure?.let { return Outcome.Failure(it) }
            return Outcome.Success(signals.filter { it.location in area }, origin)
        }
    }

    private fun TestScope.vm(source: TrafficSignalProvider?, static: StaticSignalProvider? = null): TrafficSignalsViewModel {
        var providers = if (source == null) testProviders() else testProviders().copy(trafficSignals = source)
        if (static != null) providers = providers.copy(staticSignals = static)
        if (source is ScriptedSignals) source.clock = { wall0 + testScheduler.currentTime }
        return TrafficSignalsViewModel(FakeProviderSource(providers), settings, elapsedRealtimeClock = { testScheduler.currentTime }) { wall0 + testScheduler.currentTime }
    }

    /** Driving north at 10 m/s: a reliable course. */
    private fun TestScope.driving(at: GeoPoint = user, speed: Float = 10f) =
        LocationFix(at, 5f, bearingDegrees = 0f, speedMetersPerSecond = speed, timeMillis = wall0 + testScheduler.currentTime, elapsedRealtimeMillis = testScheduler.currentTime)

    /** Live guidance: the user, the map following them at street level. */
    private fun TestScope.guided(fix: LocationFix = driving(), zoom: Double = 17.0, routeBearing: Double? = null) =
        SignalMapInputs(fix, zoom, center = fix.point, visibleArea = GeoMath.boxAround(fix.point, 400.0), guidance = true, routeBearing = routeBearing)

    /** Browsing the map around [center]: no route, no position, no direction. */
    private fun browsing(center: GeoPoint = crossing.location, zoom: Double = 17.0) =
        SignalMapInputs(fix = null, zoom = zoom, center = center, visibleArea = GeoMath.boxAround(center, 300.0), guidance = false)

    private fun TrafficSignalsViewModel.shown() = state.value.markers.map { it.phase to it.secondsLeft }

    // --- Guidance: the user's own approach ahead (as before) ------------------------------------------------------

    @Test
    fun `without a live source nothing is asked and nothing is shown`() = runTest(main.dispatcher) {
        val vm = vm(null)
        vm.onForeground()
        vm.onMapInputs(guided())
        advanceTimeBy(10_000)
        assertTrue(vm.state.value.markers.isEmpty())
        assertIs<SignalSourceStatus.NotConfigured>(vm.state.value.status)
        assertEquals(SignalsUiState.NOT_CONFIGURED, (vm.state.value.status as SignalSourceStatus.NotConfigured).reason)
        vm.onBackground()
    }

    @Test
    fun `the countdown drops by one each second and disappears when the phase runs out`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 60_000)
        source.plan = { now -> SignalPhase.RED to (wall0 + 3_500 - now) }
        val vm = vm(source)
        vm.onForeground()
        vm.onMapInputs(guided())
        runCurrent()
        assertEquals(listOf(SignalPhase.RED to 4), vm.shown(), "3,5 s left reads 4")
        assertTrue(vm.state.value.markers.single().ahead)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(listOf(SignalPhase.RED to 3), vm.shown())
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(SignalPhase.RED to 2), vm.shown())
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(vm.shown().isEmpty(), "the phase is over: no guess about the next one")
        assertEquals(listOf(0L), source.signalCalls, "one request in all that time")
        vm.onBackground()
    }

    @Test
    fun `the colour changes when the source reports the next phase`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 3_000)
        source.plan = { now -> if (now < wall0 + 2_000) SignalPhase.RED to (wall0 + 2_000 - now) else SignalPhase.GREEN to (wall0 + 32_000 - now) }
        val vm = vm(source)
        vm.onForeground()
        vm.onMapInputs(guided())
        runCurrent()
        assertEquals(listOf(SignalPhase.RED to 2), vm.shown())
        advanceTimeBy(2_100)
        runCurrent()
        assertTrue(vm.shown().isEmpty(), "red ran out before the next answer")
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(SignalPhase.GREEN to 29), vm.shown(), "green as reported at 3 s")
        vm.onBackground()
    }

    @Test
    fun `data older than the TTL is hidden when the source stops answering`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 3_000)
        source.plan = { now -> if (now == wall0) SignalPhase.GREEN to 60_000L else null }
        val vm = vm(source)
        vm.onForeground()
        vm.onMapInputs(guided())
        runCurrent()
        assertEquals(listOf(SignalPhase.GREEN to 60), vm.shown())
        advanceTimeBy(SignalFreshness.TTL_MILLIS)
        runCurrent()
        assertEquals(listOf(SignalPhase.GREEN to 55), vm.shown(), "still within the TTL")
        advanceTimeBy(250)
        runCurrent()
        assertTrue(vm.shown().isEmpty(), "older than the TTL: gone, although the phase would still run")
        assertIs<AppError.Network>(vm.state.value.lastError)
        vm.onBackground()
    }

    @Test
    fun `failed requests back off`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 3_000)
        val vm = vm(source)
        vm.onForeground()
        vm.onMapInputs(guided())
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(listOf(0L, 6_000L, 18_000L), source.signalCalls, "3 s × 2, × 4 after each failure")
        vm.onBackground()
    }

    @Test
    fun `a used-up daily budget waits for its reset instead of retrying every minute`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 3_000)
        source.failure = AppError.RateLimited(retryAfterSeconds = 3_600)
        val vm = vm(source)
        vm.onForeground()
        vm.onMapInputs(guided())
        advanceTimeBy(3_599_000)
        assertEquals(listOf(0L), source.signalCalls)
        advanceTimeBy(2_000)
        assertEquals(listOf(0L, 3_600_000L), source.signalCalls, "asked again when the budget starts over")
        vm.onBackground()
    }

    @Test
    fun `nothing is asked in the background, zoomed out, with the layer off or without a direction`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 3_000)
        source.plan = { SignalPhase.RED to 30_000L }
        val vm = vm(source)
        vm.onMapInputs(guided())
        advanceTimeBy(10_000)
        assertTrue(source.signalCalls.isEmpty(), "not in the foreground")

        vm.onForeground()
        vm.onMapInputs(guided(zoom = 13.0))
        advanceTimeBy(10_000)
        assertTrue(source.signalCalls.isEmpty(), "zoomed out: no markers, no requests")

        vm.onMapInputs(guided())
        runCurrent()
        assertEquals(1, source.signalCalls.size)
        assertEquals(1, vm.state.value.markers.size)
        vm.setEnabled(false)
        runCurrent()
        assertTrue(vm.state.value.markers.isEmpty(), "the layer is off")
        advanceTimeBy(10_000)
        assertEquals(1, source.signalCalls.size)
        vm.setEnabled(true)
        runCurrent()
        vm.onBackground()
        val calls = source.signalCalls.size
        advanceTimeBy(10_000)
        assertEquals(calls, source.signalCalls.size, "stopped in the background")

        // Under guidance a pedestrian's slow fix has no reliable course (and no route direction is known): no direction,
        // nothing asked — and no fallback to showing every approach, which is for browsing only.
        val walker = ScriptedSignals().also { it.plan = { SignalPhase.RED to 30_000L } }
        val walking = vm(walker)
        walking.onForeground()
        walking.onMapInputs(guided(fix = driving(speed = 1f)))
        advanceTimeBy(10_000)
        assertTrue(walking.state.value.markers.isEmpty())
        assertTrue(walker.signalCalls.isEmpty())
        walking.onBackground()
    }

    @Test
    fun `under guidance the route gives the direction while the car stands at the light`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 3_000)
        source.plan = { now -> SignalPhase.RED to (wall0 + 40_000 - now) }
        val vm = vm(source)
        vm.onForeground()
        vm.onMapInputs(guided(fix = driving(speed = 0f), routeBearing = 2.0))
        runCurrent()
        assertEquals(listOf(SignalPhase.RED to 40), vm.shown())
        vm.onBackground()
    }

    @Test
    fun `under guidance only the approach ahead is shown, the other approaches are not`() = runTest(main.dispatcher) {
        // Regression of the guidance mode: the same intersection data as browsing, one marker — the user's own.
        val source = ScriptedSignals(pollIntervalMillis = 60_000)
        source.approaches = { now -> fourApproaches(now) }
        val vm = vm(source)
        vm.onForeground()
        vm.onMapInputs(guided())
        runCurrent()
        with(vm.state.value.markers.single()) {
            assertEquals(0.0, travelBearingDegrees, "northbound, like the user")
            assertEquals(SignalPhase.GREEN, phase)
            assertTrue(ahead)
        }
        vm.onBackground()
    }

    // --- Browsing the map: no route, no course, no key needed for OpenStreetMap lights --------------------------------

    private fun fourApproaches(now: Long) = mapOf(
        0.0 to (SignalPhase.GREEN to (wall0 + 21_000 - now)),
        180.0 to (SignalPhase.GREEN to (wall0 + 21_000 - now)),
        90.0 to (SignalPhase.RED to (wall0 + 25_000 - now)),
        270.0 to (SignalPhase.RED to (wall0 + 25_000 - now)),
    )

    @Test
    fun `browsing the map shows OpenStreetMap lights without a route, a position or a key`() = runTest(main.dispatcher) {
        val lights = listOf(StaticSignal("osm:N1", GeoMath.destination(crossing.location, 0.0, 30.0)), StaticSignal("osm:N2", GeoMath.destination(crossing.location, 90.0, 120.0)))
        val static = FakeStaticSignals(lights)
        val vm = vm(source = null, static = static)
        vm.onForeground()
        vm.onMapInputs(browsing())
        runCurrent()
        assertTrue(vm.state.value.staticSignals.isEmpty(), "the map must rest first")
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(listOf("osm:N1", "osm:N2"), vm.state.value.staticSignals.map { it.id })
        assertTrue(vm.state.value.markers.isEmpty(), "no key: no countdowns")
        assertIs<SignalSourceStatus.NotConfigured>(vm.state.value.status)

        vm.onMapInputs(browsing(zoom = 13.0))
        runCurrent()
        assertTrue(vm.state.value.staticSignals.isEmpty(), "zoomed out: none")
        vm.onBackground()
    }

    @Test
    fun `a moving map asks only for the area where it came to rest`() = runTest(main.dispatcher) {
        val static = FakeStaticSignals()
        val vm = vm(source = null, static = static)
        vm.onForeground()
        val a = GeoMath.destination(crossing.location, 90.0, 300.0)
        val b = GeoMath.destination(crossing.location, 90.0, 600.0)
        vm.onMapInputs(browsing(center = crossing.location))
        advanceTimeBy(200)
        vm.onMapInputs(browsing(center = a))
        advanceTimeBy(200)
        vm.onMapInputs(browsing(center = b))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(listOf(GeoMath.boxAround(b, 300.0)), static.asked, "debounced: one request, for the last area")
        vm.onBackground()
    }

    @Test
    fun `panning keeps the loaded lights in place and asks nothing until the map rests`() = runTest(main.dispatcher) {
        val beyond = StaticSignal("osm:N9", GeoMath.destination(crossing.location, 90.0, 500.0))
        val static = FakeStaticSignals(listOf(StaticSignal("osm:N1", crossing.location)))
        val vm = vm(source = null, static = static)
        vm.onForeground()
        vm.onMapInputs(browsing())
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(listOf("osm:N1"), vm.state.value.staticSignals.map { it.id })
        static.signals = static.signals + beyond
        // A finger moves the map east: the camera changes every frame, the rested area only at the end.
        repeat(30) { frame ->
            vm.onMapInputs(browsing().copy(center = GeoMath.destination(crossing.location, 90.0, 15.0 * frame)))
            advanceTimeBy(16)
        }
        runCurrent()
        assertEquals(listOf("osm:N1"), vm.state.value.staticSignals.map { it.id }, "the loaded lights stay while the map moves")
        assertEquals(1, static.asked.size, "nothing is asked while the map moves")
        vm.onMapInputs(browsing(center = GeoMath.destination(crossing.location, 90.0, 250.0)))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(2, static.asked.size)
        assertEquals(setOf("osm:N1", "osm:N9"), vm.state.value.staticSignals.map { it.id }.toSet())
        vm.onBackground()
    }

    @Test
    fun `a failed request keeps the lights already shown and asks again later`() = runTest(main.dispatcher) {
        val static = FakeStaticSignals(listOf(StaticSignal("osm:N1", crossing.location)))
        val vm = vm(source = null, static = static)
        vm.onForeground()
        vm.onMapInputs(browsing())
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(1, vm.state.value.staticSignals.size)

        static.failure = AppError.Timeout
        val moved = GeoMath.destination(crossing.location, 0.0, 50.0)
        vm.onMapInputs(browsing(center = moved))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(1, vm.state.value.staticSignals.size, "traffic lights do not move: what was shown stays")
        assertEquals(AppError.Timeout, vm.state.value.staticError)
        val asked = static.asked.size
        static.failure = null
        static.origin = DataOrigin.CACHED
        advanceTimeBy(TrafficSignalsViewModel.STATIC_RETRY_MS + 1)
        runCurrent()
        assertEquals(asked + 1, static.asked.size, "asked again")
        assertEquals(null, vm.state.value.staticError)
        assertEquals(DataOrigin.CACHED, vm.state.value.staticOrigin)
        vm.onBackground()
    }

    @Test
    fun `browsing with live data shows every approach on its own arm, none picked for the user`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 60_000)
        source.approaches = { now -> fourApproaches(now) }
        val lights = listOf(StaticSignal("osm:N1", GeoMath.destination(crossing.location, 0.0, 25.0)), StaticSignal("osm:N2", GeoMath.destination(crossing.location, 90.0, 200.0)))
        val vm = vm(source, FakeStaticSignals(lights))
        vm.onForeground()
        vm.onMapInputs(browsing())
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        val markers = vm.state.value.markers
        assertEquals(listOf(0.0, 90.0, 180.0, 270.0), markers.map { it.travelBearingDegrees }, "all four approaches")
        assertEquals(listOf(SignalPhase.GREEN, SignalPhase.RED, SignalPhase.GREEN, SignalPhase.RED), markers.map { it.phase })
        assertTrue(markers.none { it.ahead })
        assertEquals(listOf(listOf("1175")), source.askedSites, "the intersection on the map, without a route or a course")
        assertEquals(listOf("osm:N2"), vm.state.value.staticSignals.map { it.id }, "the static light at the live intersection gives way")

        // Zoomed out below street level: no live requests, the static lights of the area stay.
        vm.onMapInputs(browsing(zoom = 15.5))
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(vm.state.value.markers.isEmpty())
        assertEquals(setOf("osm:N1", "osm:N2"), vm.state.value.staticSignals.map { it.id }.toSet())
        vm.onBackground()
    }

    // --- Phase 3: the map says what the layer does --------------------------------------------------------------------

    private fun TrafficSignalsViewModel.status() = state.value.staticStatus

    @Test
    fun `the map always says what the traffic-light layer is doing, from zoom 12 on`() = runTest(main.dispatcher) {
        val static = FakeStaticSignals(listOf(StaticSignal("osm:N1", crossing.location)))
        val vm = vm(source = null, static = static)
        vm.onForeground()
        vm.onMapInputs(browsing(zoom = 11.9))
        runCurrent()
        assertEquals(StaticLayerStatus.Hidden, vm.status(), "far out: nothing to say")
        vm.onMapInputs(browsing(zoom = 13.0))
        runCurrent()
        assertEquals(StaticLayerStatus.ZoomIn, vm.status())
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertTrue(static.asked.isEmpty(), "nothing asked below zoom 14")
        vm.onMapInputs(browsing(zoom = 14.0))
        runCurrent()
        assertEquals(StaticLayerStatus.Loading, vm.status(), "the map must rest first")
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(StaticLayerStatus.Shown(1, cached = false), vm.status(), "zoom 14 is enough")
        assertEquals(listOf("osm:N1"), vm.state.value.staticSignals.map { it.id })
        assertEquals(1L, vm.state.value.staticReport?.atMillis, "the provider's report reaches the settings")

        // Switched off by the user: said on the map, the choice kept, nothing drawn or asked.
        vm.setEnabled(false)
        runCurrent()
        assertEquals(StaticLayerStatus.Off, vm.status())
        assertTrue(vm.state.value.staticSignals.isEmpty())
        vm.onMapInputs(browsing(center = GeoMath.destination(crossing.location, 90.0, 900.0), zoom = 15.0))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(1, static.asked.size, "off: nothing asked")
        assertEquals(StaticLayerStatus.Off, vm.status())
        vm.onMapInputs(browsing(zoom = 11.0))
        runCurrent()
        assertEquals(StaticLayerStatus.Hidden, vm.status(), "far out, even off: nothing said")
        vm.onBackground()
    }

    @Test
    fun `zoom 14 as the camera may report it counts, just below it does not`() = runTest(main.dispatcher) {
        val static = FakeStaticSignals(listOf(StaticSignal("osm:N1", crossing.location)))
        val vm = vm(source = null, static = static)
        vm.onForeground()
        vm.onMapInputs(browsing(zoom = 13.98))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertTrue(static.asked.isEmpty())
        assertEquals(StaticLayerStatus.ZoomIn, vm.status())
        vm.onMapInputs(browsing(zoom = 13.999999999999998))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(1, static.asked.size)
        assertEquals(StaticLayerStatus.Shown(1, cached = false), vm.status())
        vm.onBackground()
    }

    @Test
    fun `no mapped light, saved tiles and a map too wide are each said as such`() = runTest(main.dispatcher) {
        val static = FakeStaticSignals()
        val vm = vm(source = null, static = static)
        vm.onForeground()
        vm.onMapInputs(browsing(zoom = 15.0))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(StaticLayerStatus.NoneMapped(cached = false), vm.status(), "loaded, and OpenStreetMap has none here")

        static.signals = listOf(StaticSignal("osm:N1", crossing.location))
        static.origin = DataOrigin.CACHED
        vm.retryStatic()
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(StaticLayerStatus.Shown(1, cached = true), vm.status(), "servers silent: tiles saved earlier")

        static.failure = AppError.InvalidInput(OverpassStaticSignalProvider.AREA_TOO_LARGE)
        vm.onMapInputs(browsing(center = GeoMath.destination(crossing.location, 0.0, 5_000.0), zoom = 14.0))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(StaticLayerStatus.ZoomIn, vm.status(), "too many tiles (a large tablet at 14): zoom in")
        vm.onBackground()
    }

    @Test
    fun `a failure is said with a retry, and the retry asks at once`() = runTest(main.dispatcher) {
        val static = FakeStaticSignals(listOf(StaticSignal("osm:N1", crossing.location)))
        static.failure = AppError.Network
        val vm = vm(source = null, static = static)
        vm.onForeground()
        vm.onMapInputs(browsing(zoom = 15.0))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(StaticLayerStatus.Failed(AppError.Network, retrying = true), vm.status())
        // The automatic attempts run out (10, 20, 40 s): still said, no longer «retrying».
        advanceTimeBy(TrafficSignalsViewModel.STATIC_RETRY_MS * 7 + 1)
        runCurrent()
        assertEquals(TrafficSignalsViewModel.STATIC_RETRIES + 1, static.asked.size)
        assertEquals(StaticLayerStatus.Failed(AppError.Network, retrying = false), vm.status())
        // «Повторить»: asked again right away (after the usual short pause), and the lights come.
        static.failure = null
        vm.retryStatic()
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(TrafficSignalsViewModel.STATIC_RETRIES + 2, static.asked.size)
        assertEquals(StaticLayerStatus.Shown(1, cached = false), vm.status())
        vm.onBackground()
    }

    @Test
    fun `panning within the loaded tiles keeps the count, a new area loads`() = runTest(main.dispatcher) {
        val static = FakeStaticSignals(listOf(StaticSignal("osm:N1", crossing.location)))
        val vm = vm(source = null, static = static)
        vm.onForeground()
        vm.onMapInputs(browsing(zoom = 15.0))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(StaticLayerStatus.Shown(1, cached = false), vm.status())
        // A small pan, the map at rest again inside the same tile: no «loading» flicker.
        vm.onMapInputs(browsing(center = GeoMath.destination(crossing.location, 90.0, 40.0), zoom = 15.0))
        runCurrent()
        assertEquals(StaticLayerStatus.Shown(1, cached = false), vm.status())
        // Far away: the new area loads.
        vm.onMapInputs(browsing(center = GeoMath.destination(crossing.location, 90.0, 20_000.0), zoom = 15.0))
        runCurrent()
        assertEquals(StaticLayerStatus.Loading, vm.status())
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(StaticLayerStatus.NoneMapped(cached = false), vm.status())
        vm.onBackground()
    }

    @Test
    fun `signalised crossings show from zoom 16, those at a junction with mapped lights do not`() = runTest(main.dispatcher) {
        val lights = listOf(
            StaticSignal("osm:N1", crossing.location, StaticSignalKind.VEHICLE),
            StaticSignal("osm:N2", GeoMath.destination(crossing.location, 90.0, 12.0), StaticSignalKind.CROSSING),
            StaticSignal("osm:N3", GeoMath.destination(crossing.location, 0.0, 150.0), StaticSignalKind.CROSSING),
        )
        val vm = vm(source = null, static = FakeStaticSignals(lights))
        vm.onForeground()
        vm.onMapInputs(browsing(zoom = 15.0))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(listOf("osm:N1"), vm.state.value.staticSignals.map { it.id })
        vm.onMapInputs(browsing(zoom = 16.0))
        advanceTimeBy(StaticSignalPolicy.DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(listOf("osm:N1", "osm:N3"), vm.state.value.staticSignals.map { it.id })
        assertEquals(StaticLayerStatus.Shown(2, cached = false), vm.status())
        vm.onBackground()
    }
}

