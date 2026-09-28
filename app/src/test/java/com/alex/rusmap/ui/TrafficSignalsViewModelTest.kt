package com.alex.rusmap.ui

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.signal.SignalFreshness
import com.alex.rusmap.core.domain.testing.FakeSettingsRepository
import com.alex.rusmap.testing.FakeProviderSource
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.testing.testProviders
import com.alex.rusmap.ui.signals.SignalsUiState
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
        /** What a request that [plan] does not answer fails with. */
        var failure: AppError = AppError.Network
        val signalCalls = mutableListOf<Long>()

        override suspend fun sitesNear(center: GeoPoint, radiusMeters: Double): Outcome<List<SignalSite>> = Outcome.Success(sites)

        override suspend fun signals(sites: List<SignalSite>): Outcome<SignalSnapshot> {
            val now = clock()
            signalCalls += now - wall0
            val (phase, remaining) = plan(now) ?: return Outcome.Failure(failure)
            val indications = sites.map { SignalIndication(it.id, it.location, 0.0, SignalMovement.STRAIGHT, phase, remaining, observedAtMillis = now) }
            return Outcome.Success(SignalSnapshot(indications, providerNowMillis = now))
        }
    }

    private fun TestScope.vm(source: TrafficSignalProvider?): TrafficSignalsViewModel {
        val providers = FakeProviderSource(if (source == null) testProviders() else testProviders().copy(trafficSignals = source))
        if (source is ScriptedSignals) source.clock = { wall0 + testScheduler.currentTime }
        return TrafficSignalsViewModel(providers, settings, elapsedRealtimeClock = { testScheduler.currentTime }) { wall0 + testScheduler.currentTime }
    }

    /** Driving north at 10 m/s: a reliable course. */
    private fun TestScope.driving(at: GeoPoint = user, speed: Float = 10f) =
        LocationFix(at, 5f, bearingDegrees = 0f, speedMetersPerSecond = speed, timeMillis = wall0 + testScheduler.currentTime, elapsedRealtimeMillis = testScheduler.currentTime)

    private fun TrafficSignalsViewModel.shown() = state.value.markers.map { it.phase to it.secondsLeft }

    @Test
    fun `without a live source nothing is asked and nothing is shown`() = runTest(main.dispatcher) {
        val vm = vm(null)
        vm.onForeground()
        vm.onMapInputs(driving(), zoom = 17.0, routeBearing = null)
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
        vm.onMapInputs(driving(), 17.0, null)
        runCurrent()
        assertEquals(listOf(SignalPhase.RED to 4), vm.shown(), "3,5 s left reads 4")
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
        vm.onMapInputs(driving(), 17.0, null)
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
        vm.onMapInputs(driving(), 17.0, null)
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
        vm.onMapInputs(driving(), 17.0, null)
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
        vm.onMapInputs(driving(), 17.0, null)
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
        vm.onMapInputs(driving(), 17.0, null)
        advanceTimeBy(10_000)
        assertTrue(source.signalCalls.isEmpty(), "not in the foreground")

        vm.onForeground()
        vm.onMapInputs(driving(), 13.0, null)
        advanceTimeBy(10_000)
        assertTrue(source.signalCalls.isEmpty(), "zoomed out: no markers, no requests")

        vm.onMapInputs(driving(), 17.0, null)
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

        // A pedestrian's slow fix has no reliable course: no direction, nothing asked.
        val walker = vm(ScriptedSignals().also { it.plan = { SignalPhase.RED to 30_000L } })
        walker.onForeground()
        walker.onMapInputs(driving(speed = 1f), 17.0, null)
        advanceTimeBy(10_000)
        assertTrue(walker.state.value.markers.isEmpty())
        walker.onBackground()
    }

    @Test
    fun `under guidance the route gives the direction while the car stands at the light`() = runTest(main.dispatcher) {
        val source = ScriptedSignals(pollIntervalMillis = 3_000)
        source.plan = { now -> SignalPhase.RED to (wall0 + 40_000 - now) }
        val vm = vm(source)
        vm.onForeground()
        vm.onMapInputs(driving(speed = 0f), 17.0, routeBearing = 2.0)
        runCurrent()
        assertEquals(listOf(SignalPhase.RED to 40), vm.shown())
        vm.onBackground()
    }
}
