package com.alex.rusmap.ui.navigation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteOptions
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.route.FixAssessor
import com.alex.rusmap.core.domain.route.FixQuality
import com.alex.rusmap.core.domain.route.FixRejection
import com.alex.rusmap.core.domain.route.FixVerdict
import com.alex.rusmap.core.domain.route.GuidanceAnnouncer
import com.alex.rusmap.core.domain.route.GuidanceConfig
import com.alex.rusmap.core.domain.route.GuidanceEngine
import com.alex.rusmap.core.domain.route.GuidanceUpdate
import com.alex.rusmap.core.domain.route.RouteProgress
import com.alex.rusmap.core.domain.route.RouteSelection
import com.alex.rusmap.core.domain.route.RouteSimulator
import com.alex.rusmap.core.domain.route.SimulatedFix
import com.alex.rusmap.core.domain.route.VoiceAvailability
import com.alex.rusmap.core.domain.route.VoiceGuide
import com.alex.rusmap.core.domain.util.MonotonicClock
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.data.location.LocationSource
import com.alex.rusmap.data.providers.ProviderSource
import com.alex.rusmap.ui.route.RouteUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface NavMessage {
    data object Rerouted : NavMessage
    /** Guidance started away from a route planned from «Моё местоположение»: it was asked for again from there. */
    data object RoutedFromHere : NavMessage
    data class RerouteFailed(val error: AppError) : NavMessage
    data object LocationPermissionRequired : NavMessage
    /** Only approximate location is granted: its fixes come too rarely and too far off for live guidance. */
    data object PreciseLocationRequired : NavMessage
    data object LocationDisabled : NavMessage
    /** Live guidance was suspended while the app was not visible and has now resumed. */
    data object ResumedAfterBackground : NavMessage
    /** No usable location fix arrived in time to resume an interrupted session. */
    data object NoLocationFix : NavMessage
}

/** Live GPS guidance vs. the simulated preview (which is never presented as real navigation). */
enum class NavMode { SIMULATION, LIVE }

/** Location signal as shown to the user during live guidance (the simulation always reports [GOOD]). */
enum class GpsSignal { WAITING, GOOD, WEAK, LOST, DISABLED }

/** Where the user (or the simulated vehicle) is. */
data class NavPosition(
    /** Raw position: the accepted GPS fix or the simulated point. */
    val point: GeoPoint,
    /** Position projected onto the route while on it; the camera follows this to avoid GPS jitter. */
    val snapped: GeoPoint?,
    /** Travel direction for the camera. */
    val bearing: Double?,
    val accuracyMeters: Float?,
)

/** A live session that Android ended (process death) and that can be resumed from the current position. */
data class InterruptedSession(val destination: Waypoint, val mode: TravelMode, val via: List<Waypoint> = emptyList())

data class NavUiState(
    val active: Boolean = false,
    val mode: NavMode = NavMode.SIMULATION,
    val route: Route? = null,
    val destination: Waypoint? = null,
    /** Intermediate stops not reached yet; kept when the route is recalculated. */
    val via: List<Waypoint> = emptyList(),
    val progress: RouteProgress? = null,
    val position: NavPosition? = null,
    /** Guidance is running: the simulated vehicle moves / live location updates are consumed. */
    val playing: Boolean = false,
    val speed: Int = 1,
    val voiceEnabled: Boolean = true,
    val voiceAvailability: VoiceAvailability = VoiceAvailability.NOT_INITIALIZED,
    /** The position is off the route (with hysteresis). */
    val deviating: Boolean = false,
    /**
     * Live only: the route could not start where the user is (the router's nearest road is this far, metres): shown
     * instead of «Вы отклонились от маршрута» until the user reaches the route.
     */
    val toRouteMeters: Double? = null,
    /** Simulation only: the user asked to move the simulated vehicle off the route. */
    val simulatedOffset: Boolean = false,
    val rerouting: Boolean = false,
    val rerouteCount: Int = 0,
    val arrived: Boolean = false,
    /**
     * The route ended this far (metres) from the chosen destination: no road goes nearer (a point in the sea or the
     * taiga), so this is not «Вы прибыли в пункт назначения». Null when the route ends at the destination.
     */
    val arrivedShortOfMeters: Double? = null,
    val signal: GpsSignal = GpsSignal.GOOD,
    /** Guidance stopped because the app is not visible (there is no background navigation). */
    val suspendedInBackground: Boolean = false,
    val interrupted: InterruptedSession? = null,
    val resuming: Boolean = false,
    val message: NavMessage? = null,
) {
    /** The screen is kept on only while guidance is actually running. */
    val keepScreenOn: Boolean get() = active && playing && !arrived && !suspendedInBackground
}

/**
 * Turn-by-turn guidance in two clearly separated modes, both driven by [GuidanceEngine]:
 * - [NavMode.LIVE]: real device location ([LocationSource]) screened by [FixAssessor]; only while the app is on screen
 *   (no background navigation), with a signal watchdog, reroute on a confirmed departure and Russian voice prompts.
 * - [NavMode.SIMULATION]: a simulated vehicle for previewing a route, including a "simulate deviation" hook.
 *
 * A running live session survives process death as a small [SavedStateHandle] record (destination, remaining stops
 * and mode only) and can be resumed: the route is then requested again from the current position. The saved state is
 * only written once RusMap leaves the screen, so [sessionStore] keeps the same record on disk for a process that Android
 * ends while RusMap is on screen (a revoked permission, a crash).
 */
class NavigationViewModel(
    private val providerSource: ProviderSource,
    private val voiceGuide: VoiceGuide,
    private val settingsRepository: SettingsRepository,
    private val locationSource: LocationSource,
    private val savedState: SavedStateHandle,
    private val sessionStore: LiveSessionStore,
    /**
     * Must share its time base with [LocationFix.elapsedRealtimeMillis] (Android: `SystemClock.elapsedRealtime`). No default:
     * [MonotonicClock.SYSTEM] stops during deep sleep and would misjudge the age of every fix.
     */
    private val clock: MonotonicClock,
    private val wallClock: WallClock = WallClock.SYSTEM,
) : ViewModel() {

    private val _state = MutableStateFlow(NavUiState(interrupted = interruptedSession()))
    val state: StateFlow<NavUiState> = _state.asStateFlow()

    private var engine: GuidanceEngine? = null
    private val assessor = FixAssessor()
    private var simulationJob: Job? = null
    private var locationJob: Job? = null
    private var watchdogJob: Job? = null
    private var rerouteJob: Job? = null
    private var resumeJob: Job? = null
    private var distanceAlong = 0.0

    /** Incremented by every start/stop so that late results of an old session are ignored. */
    private var session = 0L
    private var liveStartedAt = 0L
    private var lastAcceptedAt: Long? = null
    private var lostAnnounced = false
    private var lastBearing: Double? = null
    private var foreground = true

    /** The route was planned from «Моё местоположение»: the first fix decides whether it still starts where the user is. */
    private var checkStartPosition = false

    /**
     * How far the user was from a new route that could not start where they are (the nearest road the router knows is
     * [JOIN_MIN_METERS] or more away — a park, a field, a lake). Asking again from about the same place returns the
     * same route, so no reroute is asked for until the user reaches the route or has gone [JOIN_SLACK_METERS] farther
     * away; null otherwise.
     */
    private var joiningFromMeters: Double? = null

    init {
        viewModelScope.launch {
            voiceGuide.availability.collect { availability -> _state.update { it.copy(voiceAvailability = availability) } }
        }
    }

    // --- Simulated preview ---------------------------------------------------------------------------

    /** Starts the simulated preview (kept under this name for existing callers). */
    fun start(route: Route, destination: Waypoint) = startSimulation(route, destination)

    fun startSimulation(planned: Route, destination: Waypoint, via: List<Waypoint> = emptyList()) {
        val route = planned.endingFor(destination)
        beginSession()
        engine = GuidanceEngine(route, GuidanceConfig.SIMULATION)
        clearSavedSession()
        _state.value = NavUiState(
            active = true,
            mode = NavMode.SIMULATION,
            route = route,
            destination = destination,
            via = via,
            playing = true,
            voiceEnabled = _state.value.voiceEnabled,
            voiceAvailability = voiceGuide.availability.value,
        )
        prepareVoice(START_SPEECH, route)
        if (foreground) runSimulation() else _state.update { it.copy(suspendedInBackground = true) }
    }

    fun setSpeed(multiplier: Int) {
        _state.update { it.copy(speed = multiplier.coerceIn(1, MAX_SPEED)) }
    }

    /** Moves the simulated vehicle off the route so the reroute hook can be observed (simulation only). */
    fun simulateDeviation() {
        val s = _state.value
        if (!s.active || s.arrived || s.mode != NavMode.SIMULATION) return
        _state.update { it.copy(simulatedOffset = true) }
    }

    // --- Live GPS guidance --------------------------------------------------------------------------

    /**
     * Starts live guidance along [route]. Requires the location permission and enabled location services (the UI asks
     * for them in context first); returns false and posts a message otherwise.
     *
     * @param fromMyLocation the route was planned from «Моё местоположение». If the user has moved off it since, it is
     *   asked for again from the first fix at once, instead of announcing its first turn and «Вы отклонились от маршрута»
     *   for a route they never took.
     */
    fun startLive(planned: Route, destination: Waypoint, via: List<Waypoint> = emptyList(), fromMyLocation: Boolean = false): Boolean {
        val route = planned.endingFor(destination)
        if (!locationSource.hasPermission()) {
            showMessage(NavMessage.LocationPermissionRequired)
            return false
        }
        if (!locationSource.hasPrecisePermission()) {
            showMessage(NavMessage.PreciseLocationRequired)
            return false
        }
        if (!locationSource.isLocationEnabled()) {
            showMessage(NavMessage.LocationDisabled)
            return false
        }
        beginSession()
        checkStartPosition = fromMyLocation
        engine = GuidanceEngine(route, GuidanceConfig.LIVE)
        saveSession(destination, via, route.mode)
        _state.value = NavUiState(
            active = true,
            mode = NavMode.LIVE,
            route = route,
            destination = destination,
            via = via,
            playing = true,
            voiceEnabled = _state.value.voiceEnabled,
            voiceAvailability = voiceGuide.availability.value,
            signal = GpsSignal.WAITING,
        )
        // From «Моё местоположение» the first turn is announced once the first fix shows the route still fits.
        prepareVoice(START_LIVE_SPEECH, route.takeUnless { fromMyLocation })
        if (foreground) startLocation() else _state.update { it.copy(suspendedInBackground = true) }
        return true
    }

    /** Continues an interrupted live session: waits for a fresh fix, requests a route from there and starts guidance. */
    fun resumeInterrupted() {
        val interrupted = _state.value.interrupted ?: return
        if (!locationSource.hasPermission()) {
            showMessage(NavMessage.LocationPermissionRequired)
            return
        }
        if (!locationSource.hasPrecisePermission()) {
            showMessage(NavMessage.PreciseLocationRequired)
            return
        }
        if (!locationSource.isLocationEnabled()) {
            showMessage(NavMessage.LocationDisabled)
            return
        }
        resumeJob?.cancel()
        _state.update { it.copy(resuming = true) }
        resumeJob = viewModelScope.launch {
            val checker = FixAssessor()
            val fix = withTimeoutOrNull(RESUME_FIX_TIMEOUT_MS) {
                locationSource.updates(LIVE_INTERVAL_MS, highAccuracy = true).first { candidate ->
                    checker.assess(candidate, ageOf(candidate)) is FixVerdict.Accepted
                }
            }
            if (fix == null) {
                _state.update { it.copy(resuming = false, message = NavMessage.NoLocationFix) }
                return@launch
            }
            val request = RouteRequest(
                origin = Waypoint(fix.point, CURRENT_POSITION_LABEL),
                destination = interrupted.destination,
                via = interrupted.via,
                mode = interrupted.mode,
                options = RouteOptions(alternatives = false),
            )
            val result = providerSource.current().routes.route(request)
            val route = (result as? Outcome.Success)?.value?.let(RouteSelection::normalize)?.firstOrNull()
            if (route == null) {
                val error = (result as? Outcome.Failure)?.error ?: AppError.NoRoute
                _state.update { it.copy(resuming = false, message = NavMessage.RerouteFailed(error)) }
                return@launch
            }
            _state.update { it.copy(resuming = false, interrupted = null) }
            startLive(route, interrupted.destination, interrupted.via)
        }
    }

    fun dismissInterrupted() {
        resumeJob?.cancel()
        clearSavedSession()
        _state.update { it.copy(interrupted = null, resuming = false) }
    }

    // --- Common controls ----------------------------------------------------------------------------

    fun pause() {
        val s = _state.value
        if (!s.active || !s.playing) return
        when (s.mode) {
            NavMode.SIMULATION -> stopSimulation()
            NavMode.LIVE -> {
                stopLocation()
                voiceGuide.stop()
            }
        }
        _state.update { it.copy(playing = false) }
    }

    fun resume() {
        val s = _state.value
        if (!s.active || s.arrived || s.playing) return
        if (s.mode == NavMode.LIVE && !locationSource.hasPrecisePermission()) {
            showMessage(missingLocationPermission())
            return
        }
        _state.update { it.copy(playing = true) }
        if (!foreground) {
            _state.update { it.copy(suspendedInBackground = true) }
            return
        }
        when (s.mode) {
            NavMode.SIMULATION -> runSimulation()
            NavMode.LIVE -> restartLive()
        }
    }

    fun toggleVoice() {
        val enabled = !_state.value.voiceEnabled
        _state.update { it.copy(voiceEnabled = enabled) }
        if (enabled) voiceGuide.prepare() else voiceGuide.stop()
    }

    fun stop() {
        stopJobs()
        resumeJob?.cancel()
        session++
        voiceGuide.stop()
        engine = null
        clearSavedSession()
        _state.value = NavUiState(voiceEnabled = _state.value.voiceEnabled, voiceAvailability = _state.value.voiceAvailability)
    }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    private fun missingLocationPermission(): NavMessage =
        if (locationSource.hasPermission()) NavMessage.PreciseLocationRequired else NavMessage.LocationPermissionRequired

    // --- Lifecycle ------------------------------------------------------------------------------------

    /** The app became visible again: resume guidance that was suspended in the background. */
    fun onForeground() {
        foreground = true
        val s = _state.value
        if (!s.active || !s.suspendedInBackground) return
        _state.update { it.copy(suspendedInBackground = false) }
        if (!s.playing || s.arrived) return
        when (s.mode) {
            NavMode.SIMULATION -> runSimulation()
            NavMode.LIVE -> {
                if (!locationSource.hasPrecisePermission()) {
                    // Location access was reduced to approximate (or removed) in the system settings meanwhile; the
                    // process survives that. Pause instead of restarting on rare, rough fixes and reporting a lost signal.
                    _state.update { it.copy(playing = false) }
                    showMessage(missingLocationPermission())
                    return
                }
                restartLive()
                // A reroute result that arrived in the background is not overwritten.
                if (_state.value.message == null) showMessage(NavMessage.ResumedAfterBackground)
            }
        }
    }

    /** The app is no longer visible: RusMap has no background navigation, so guidance is suspended honestly. */
    fun onBackground() {
        foreground = false
        val s = _state.value
        if (!s.active || s.arrived || !s.playing) return
        stopSimulation()
        stopLocation()
        voiceGuide.stop()
        _state.update { it.copy(suspendedInBackground = true) }
    }

    override fun onCleared() {
        voiceGuide.stop()
        // The activity was finished for good (not recreated): nothing is left to continue.
        sessionStore.clear()
    }

    // --- Internals ------------------------------------------------------------------------------------

    private fun beginSession() {
        stopJobs()
        resumeJob = null
        session++
        distanceAlong = 0.0
        assessor.reset()
        lastAcceptedAt = null
        lostAnnounced = false
        lastBearing = null
        checkStartPosition = false
        joiningFromMeters = null
    }

    private fun stopJobs() {
        stopSimulation()
        stopLocation()
        rerouteJob?.cancel()
        rerouteJob = null
    }

    private fun prepareVoice(startPhrase: String, route: Route?) {
        viewModelScope.launch {
            if (settingsRepository.settings.first().voiceGuidance && _state.value.voiceEnabled) {
                voiceGuide.prepare()
            } else {
                _state.update { it.copy(voiceEnabled = false) }
            }
            val first = route?.steps?.firstOrNull()?.spokenInstruction
            speak(listOfNotNull(startPhrase, first).joinToString(" "))
        }
    }

    private fun stopSimulation() {
        simulationJob?.cancel()
        simulationJob = null
    }

    private fun runSimulation() {
        val route = _state.value.route ?: return
        val simulator = RouteSimulator(route.geometry, route.mode.simulationSpeedMps)
        stopSimulation()
        val token = session
        simulationJob = viewModelScope.launch {
            simulator.run(distanceAlong) { _state.value.speed.toDouble() }.collect { fix -> if (token == session) onSimulatedFix(fix) }
        }
    }

    private fun onSimulatedFix(raw: SimulatedFix) {
        val activeEngine = engine ?: return
        if (_state.value.rerouting) return
        distanceAlong = raw.distanceAlongMeters
        val point = if (_state.value.simulatedOffset) {
            GeoMath.destination(raw.position, raw.bearing + 90.0, DEVIATION_METERS)
        } else {
            raw.position
        }
        val update = activeEngine.update(point, clock.nowMillis(), headingDegrees = raw.bearing)
        applyUpdate(update, NavPosition(point, update.progress.snapped.takeUnless { update.deviating }, raw.bearing, null), GpsSignal.GOOD)
    }

    private fun restartLive() {
        // The user may have moved anywhere while guidance was suspended: start the fix history afresh.
        assessor.reset()
        lastAcceptedAt = null
        lostAnnounced = false
        _state.update { it.copy(signal = GpsSignal.WAITING) }
        startLocation()
    }

    private fun startLocation() {
        stopLocation()
        val token = session
        liveStartedAt = clock.nowMillis()
        locationJob = viewModelScope.launch {
            locationSource.updates(LIVE_INTERVAL_MS, highAccuracy = true).collect { fix -> if (token == session) onLiveFix(fix) }
        }
        watchdogJob = viewModelScope.launch {
            while (isActive) {
                delay(WATCHDOG_TICK_MS)
                if (token == session) checkSignal()
            }
        }
    }

    private fun stopLocation() {
        locationJob?.cancel()
        locationJob = null
        watchdogJob?.cancel()
        watchdogJob = null
    }

    private fun ageOf(fix: LocationFix): Long = fix.ageMillis(clock.nowMillis(), wallClock.nowMillis())

    private fun onLiveFix(fix: LocationFix) {
        val activeEngine = engine ?: return
        val s = _state.value
        if (!s.active || s.mode != NavMode.LIVE || !s.playing || s.arrived) return
        val now = clock.nowMillis()
        when (val verdict = assessor.assess(fix, ageOf(fix))) {
            is FixVerdict.Rejected -> {
                // Inaccurate fixes are reported; stale/duplicate/jumping ones are ignored and the watchdog reports a
                // lost signal if nothing usable follows.
                if (verdict.reason == FixRejection.INACCURATE && s.signal != GpsSignal.DISABLED) {
                    _state.update { it.copy(signal = GpsSignal.WEAK, position = it.position?.copy(accuracyMeters = fix.accuracyMeters)) }
                }
            }
            is FixVerdict.Accepted -> {
                lastAcceptedAt = now
                lostAnnounced = false
                val signal = if (verdict.quality == FixQuality.GOOD) GpsSignal.GOOD else GpsSignal.WEAK
                val heading = fix.bearingDegrees
                    ?.takeIf { (fix.speedMetersPerSecond ?: 0f) >= HEADING_MIN_SPEED_MPS }
                    ?.toDouble()
                if (s.rerouting) {
                    _state.update { it.copy(position = NavPosition(fix.point, null, heading ?: lastBearing, fix.accuracyMeters), signal = signal) }
                    return
                }
                if (checkStartPosition) {
                    checkStartPosition = false
                    // Same threshold as the engine's «off route» (with the same allowance for the fix's accuracy).
                    val allowance = (fix.accuracyMeters ?: 0f).toDouble().coerceIn(0.0, GuidanceConfig.LIVE.maxAccuracyAllowanceMeters)
                    val away = GeoMath.distanceToPathMeters(fix.point, activeEngine.route.geometry)
                    if (away > GuidanceConfig.LIVE.offRouteEnterMeters + allowance) {
                        _state.update { it.copy(position = NavPosition(fix.point, null, heading ?: lastBearing, fix.accuracyMeters), signal = signal) }
                        requestReroute(fix.point, fromHere = true)
                        return
                    }
                    activeEngine.route.steps.firstOrNull()?.spokenInstruction?.let(::speak)
                }
                val joining = joiningFromMeters
                val update = activeEngine.update(
                    position = fix.point,
                    nowMillis = now,
                    accuracyMeters = fix.accuracyMeters?.toDouble(),
                    headingDegrees = heading,
                    trusted = verdict.quality == FixQuality.GOOD,
                    mayReroute = joining == null,
                )
                if (joining != null) {
                    // On the route at last, or gone elsewhere (another road may now be nearer): guidance as usual.
                    val allowance = (fix.accuracyMeters ?: 0f).toDouble().coerceIn(0.0, GuidanceConfig.LIVE.maxAccuracyAllowanceMeters)
                    val away = update.progress.distanceFromRouteMeters
                    if (away <= GuidanceConfig.LIVE.offRouteEnterMeters + allowance || away > joining + JOIN_SLACK_METERS) {
                        joiningFromMeters = null
                        _state.update { it.copy(toRouteMeters = null) }
                    } else {
                        _state.update { it.copy(toRouteMeters = away) }
                    }
                }
                val bearing = heading
                    ?: activeEngine.routeBearingAt(update.progress.distanceTravelledMeters).takeUnless { update.deviating }
                    ?: lastBearing
                lastBearing = bearing
                applyUpdate(
                    update,
                    NavPosition(fix.point, update.progress.snapped.takeUnless { update.deviating }, bearing, fix.accuracyMeters),
                    signal,
                )
            }
        }
    }

    /**
     * Runs every [WATCHDOG_TICK_MS] while live guidance consumes location: detects a lost or disabled signal and a
     * location permission reduced while the app is on screen.
     */
    private fun checkSignal() {
        val s = _state.value
        if (!s.active || s.mode != NavMode.LIVE || !s.playing || s.arrived) return
        if (!locationSource.hasPrecisePermission()) {
            // Location access was reduced to approximate (or removed) while RusMap stayed on screen: approximate fixes
            // come minutes apart and kilometres off. Pause and name the requirement instead of reporting a lost signal.
            pause()
            showMessage(missingLocationPermission())
            return
        }
        val now = clock.nowMillis()
        val last = lastAcceptedAt
        // The watchdog only escalates (lost/disabled) or clears "disabled"; fixes themselves report GOOD/WEAK.
        val signal = when {
            !locationSource.isLocationEnabled() -> GpsSignal.DISABLED
            last != null && now - last > SIGNAL_LOST_MS -> GpsSignal.LOST
            last == null && now - liveStartedAt > FIRST_FIX_TIMEOUT_MS -> GpsSignal.LOST
            s.signal == GpsSignal.DISABLED -> GpsSignal.WAITING
            else -> return
        }
        if (signal == s.signal) return
        _state.update { it.copy(signal = signal) }
        if ((signal == GpsSignal.LOST || signal == GpsSignal.DISABLED) && last != null && !lostAnnounced) {
            lostAnnounced = true
            speak(SIGNAL_LOST_SPEECH)
        }
    }

    private fun applyUpdate(update: GuidanceUpdate, position: NavPosition, signal: GpsSignal) {
        val before = _state.value
        val via = remainingVia(before.route, update.progress, before.via)
        _state.update { it.copy(position = position, progress = update.progress, deviating = update.deviating, signal = signal, via = via) }
        if (via != before.via && before.mode == NavMode.LIVE) before.destination?.let { saveSession(it, via, before.route?.mode ?: TravelMode.CAR) }
        val shortOf = if (update.arrivedNow) before.shortOfDestinationMeters() else null
        update.speech.forEach { speak(if (shortOf != null && it == ARRIVED_SPEECH) endOfRouteSpeech(shortOf) else it) }
        if (update.requestReroute) {
            requestReroute(position.point)
            return
        }
        if (update.arrivedNow) {
            _state.update { it.copy(arrived = true, playing = false, arrivedShortOfMeters = shortOf) }
            stopSimulation()
            stopLocation()
            clearSavedSession()
        }
    }

    /**
     * A route that stops short of the destination (see [NavUiState.arrivedShortOfMeters]) does not end «in the
     * destination»: its last step reads «Конец маршрута», announced as «Через 300 метров маршрут закончится».
     */
    private fun Route.endingFor(destination: Waypoint): Route {
        val end = geometry.lastOrNull() ?: return this
        val last = steps.lastOrNull()?.takeIf { it.maneuver.type == ManeuverType.ARRIVE } ?: return this
        if (GeoMath.distanceMeters(end, destination.point) < RouteUiState.FAR_FROM_ROUTE_METERS) return this
        return copy(steps = steps.dropLast(1) + last.copy(instruction = END_OF_ROUTE_TEXT, spokenInstruction = END_OF_ROUTE_SPOKEN))
    }

    /** How far the destination lies beyond the end of the route, when that is worth telling (see [arrivedShortOfMeters]). */
    private fun NavUiState.shortOfDestinationMeters(): Double? {
        val end = route?.geometry?.lastOrNull() ?: return null
        val target = destination ?: return null
        return GeoMath.distanceMeters(end, target.point).takeIf { it >= RouteUiState.FAR_FROM_ROUTE_METERS }
    }

    /** [fromHere]: the first route of a session planned from «Моё местоположение», not a departure from the route. */
    private fun requestReroute(from: GeoPoint, fromHere: Boolean = false) {
        _state.update { it.copy(rerouting = true) }
        val token = session
        // Runs outside the simulation/location coroutines, which a reroute must not cancel from within itself.
        rerouteJob = viewModelScope.launch { reroute(from, token, fromHere) }
    }

    private suspend fun reroute(from: GeoPoint, token: Long, fromHere: Boolean = false) {
        val s = _state.value
        if (s.mode == NavMode.SIMULATION) stopSimulation()
        val destination = s.destination
        val route = s.route
        if (destination == null || route == null) {
            _state.update { it.copy(rerouting = false) }
            return
        }
        val request = RouteRequest(
            origin = Waypoint(from, CURRENT_POSITION_LABEL),
            destination = destination,
            via = s.via,
            mode = route.mode,
            options = RouteOptions(alternatives = false),
        )
        val result = providerSource.current().routes.route(request)
        if (token != session) return // stopped or restarted while the request was running
        val newRoute = (result as? Outcome.Success)?.value?.let(RouteSelection::normalize)?.firstOrNull()?.endingFor(destination)
        if (newRoute != null) {
            engine?.replaceRoute(newRoute)
            distanceAlong = 0.0
            joiningFromMeters = GeoMath.distanceToPathMeters(from, newRoute.geometry)
                .takeIf { s.mode == NavMode.LIVE && it >= JOIN_MIN_METERS }
            _state.update {
                it.copy(
                    route = newRoute,
                    rerouting = false,
                    deviating = false,
                    toRouteMeters = joiningFromMeters,
                    simulatedOffset = false,
                    rerouteCount = it.rerouteCount + 1,
                    message = if (fromHere) NavMessage.RoutedFromHere else NavMessage.Rerouted,
                )
            }
            speak(if (fromHere) listOfNotNull(ROUTED_FROM_HERE_SPEECH, newRoute.steps.firstOrNull()?.spokenInstruction).joinToString(" ") else REROUTED_SPEECH)
        } else {
            val error = (result as? Outcome.Failure)?.error ?: AppError.NoRoute
            engine?.onRerouteFailed()
            // The simulated vehicle "returns" to the original route; a live user stays off route until the GPS says
            // otherwise, and the next attempt waits for the (backed-off) cooldown.
            _state.update {
                it.copy(
                    rerouting = false,
                    deviating = if (it.mode == NavMode.SIMULATION) false else it.deviating,
                    simulatedOffset = false,
                    message = NavMessage.RerouteFailed(error),
                )
            }
        }
        val now = _state.value
        if (now.mode == NavMode.SIMULATION && now.playing && foreground) runSimulation()
    }

    private fun speak(text: String) {
        val s = _state.value
        if (foreground && s.voiceEnabled && s.voiceAvailability == VoiceAvailability.READY) voiceGuide.speak(text)
    }

    private fun showMessage(message: NavMessage) = _state.update { it.copy(message = message) }

    /**
     * Stops already reached: the route has one intermediate ARRIVE step per stop, and a stop counts as passed once the
     * current step (whose manoeuvre is behind the user) is at or after its ARRIVE step.
     */
    private fun remainingVia(route: Route?, progress: RouteProgress, via: List<Waypoint>): List<Waypoint> {
        if (route == null || via.isEmpty()) return via
        val stops = route.steps.withIndex().filter { (index, step) -> step.maneuver.type == ManeuverType.ARRIVE && index < route.steps.lastIndex }
        val passed = stops.count { it.index <= progress.currentStepIndex }
        return via.drop(passed.coerceAtMost(via.size))
    }

    /**
     * A live session to offer again: from the saved state when Android ended RusMap after it left the screen, else from
     * [sessionStore] when Android ended it on screen for a reason the user did not choose. It is kept in both again.
     */
    private fun interruptedSession(): InterruptedSession? {
        // Always asked: it also forgets the record of a session that must not come back (e.g. a swipe from recents).
        val onScreen = sessionStore.takeInterruptedOnScreen()
        val session = restoreInterrupted() ?: onScreen?.let(::sanitized) ?: return null
        saveSession(session.destination, session.via, session.mode)
        return session
    }

    private fun restoreInterrupted(): InterruptedSession? {
        val lat = savedState.get<Double>(KEY_LAT) ?: return null
        val lon = savedState.get<Double>(KEY_LON) ?: return null
        val label = savedState.get<String>(KEY_LABEL) ?: return null
        val mode = savedState.get<String>(KEY_MODE)?.let { name -> TravelMode.entries.firstOrNull { it.name == name } } ?: return null
        if (!GeoPoint.isValid(lat, lon)) return null
        val viaLat = savedState.get<DoubleArray>(KEY_VIA_LAT) ?: DoubleArray(0)
        val viaLon = savedState.get<DoubleArray>(KEY_VIA_LON) ?: DoubleArray(0)
        val viaLabels = savedState.get<ArrayList<String>>(KEY_VIA_LABELS) ?: arrayListOf()
        if (viaLat.size != viaLon.size || viaLat.size != viaLabels.size) return null
        val via = viaLat.indices.map { i ->
            if (!GeoPoint.isValid(viaLat[i], viaLon[i])) return null
            Waypoint(GeoPoint(viaLat[i], viaLon[i]), viaLabels[i])
        }
        return sanitized(InterruptedSession(Waypoint(GeoPoint(lat, lon), label), mode, via))
    }

    /** Only what a live session can be: not transit, at most [MAX_VIA] stops, labels of bounded length. */
    private fun sanitized(session: InterruptedSession): InterruptedSession? {
        if (session.mode == TravelMode.TRANSIT || session.via.size > MAX_VIA) return null
        return InterruptedSession(session.destination.bounded(), session.mode, session.via.map { it.bounded() })
    }

    private fun Waypoint.bounded() = Waypoint(point, label.take(MAX_LABEL_LENGTH))

    private fun saveSession(destination: Waypoint, via: List<Waypoint>, mode: TravelMode) {
        savedState[KEY_LAT] = destination.point.latitude
        savedState[KEY_LON] = destination.point.longitude
        savedState[KEY_LABEL] = destination.label.take(MAX_LABEL_LENGTH)
        savedState[KEY_MODE] = mode.name
        savedState[KEY_VIA_LAT] = via.map { it.point.latitude }.toDoubleArray()
        savedState[KEY_VIA_LON] = via.map { it.point.longitude }.toDoubleArray()
        savedState[KEY_VIA_LABELS] = ArrayList(via.map { it.label.take(MAX_LABEL_LENGTH) })
        sessionStore.save(InterruptedSession(destination.bounded(), mode, via.map { it.bounded() }))
    }

    private fun clearSavedSession() {
        listOf(KEY_LAT, KEY_LON, KEY_LABEL, KEY_MODE, KEY_VIA_LAT, KEY_VIA_LON, KEY_VIA_LABELS).forEach { savedState.remove<Any>(it) }
        sessionStore.clear()
    }

    companion object {
        const val MAX_SPEED = 8
        const val DEVIATION_METERS = 120.0
        const val LIVE_INTERVAL_MS = 1_000L
        const val WATCHDOG_TICK_MS = 1_000L
        const val SIGNAL_LOST_MS = 10_000L
        const val FIRST_FIX_TIMEOUT_MS = 30_000L
        const val RESUME_FIX_TIMEOUT_MS = 60_000L
        const val HEADING_MIN_SPEED_MPS = 1.5f

        /**
         * A new route that stays this far from where it was asked for could not start there (as the route planner
         * says from 300 m on). Nearer, in a city it is mostly the fix (emulator QA: a departure into Seoul Station's
         * rail yard was rerouted from a walkway 80 m away): the usual departure handling stays.
         */
        const val JOIN_MIN_METERS = 300.0

        /** On the way to a route that could not start at the user, this much farther away ends the wait for them. */
        const val JOIN_SLACK_METERS = 300.0
        const val MAX_LABEL_LENGTH = 200
        const val START_SPEECH = "Начинаем симуляцию маршрута."
        const val START_LIVE_SPEECH = "Начинаем навигацию."
        const val ARRIVED_SPEECH = GuidanceEngine.ARRIVED_SPEECH

        /** The last step of a route that stops short of the destination: shown, and announced ahead. */
        const val END_OF_ROUTE_TEXT = "Конец маршрута"
        const val END_OF_ROUTE_SPOKEN = "маршрут закончится"

        /** Instead of [ARRIVED_SPEECH] at the end of a route that stops short of the destination. */
        fun endOfRouteSpeech(shortOfMeters: Double) =
            "Маршрут закончился: ближе дорог нет. До точки назначения ${GuidanceAnnouncer.spokenDistance(shortOfMeters)}."
        const val REROUTED_SPEECH = "Маршрут перестроен."
        const val ROUTED_FROM_HERE_SPEECH = "Маршрут построен от вашего местоположения."
        const val SIGNAL_LOST_SPEECH = "Сигнал GPS потерян."
        const val CURRENT_POSITION_LABEL = "Текущее положение"

        private const val KEY_LAT = "nav.live.destination.lat"
        private const val KEY_LON = "nav.live.destination.lon"
        private const val KEY_LABEL = "nav.live.destination.label"
        private const val KEY_MODE = "nav.live.mode"
        private const val KEY_VIA_LAT = "nav.live.via.lat"
        private const val KEY_VIA_LON = "nav.live.via.lon"
        private const val KEY_VIA_LABELS = "nav.live.via.labels"
        private const val MAX_VIA = 3

        /** «300 метров», «1 километр», «1,5 километра». */
        fun spokenDistance(meters: Double): String = GuidanceAnnouncer.spokenDistance(meters)
    }
}
