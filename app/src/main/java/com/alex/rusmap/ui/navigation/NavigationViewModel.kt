package com.alex.rusmap.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.format.RussianPlural
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteOptions
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.route.RerouteDecider
import com.alex.rusmap.core.domain.route.RouteProgress
import com.alex.rusmap.core.domain.route.RouteProgressTracker
import com.alex.rusmap.core.domain.route.RouteSelection
import com.alex.rusmap.core.domain.route.RouteSimulator
import com.alex.rusmap.core.domain.route.SimulatedFix
import com.alex.rusmap.core.domain.route.VoiceAvailability
import com.alex.rusmap.core.domain.route.VoiceGuide
import com.alex.rusmap.core.domain.util.MonotonicClock
import com.alex.rusmap.data.providers.ProviderSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToLong

sealed interface NavMessage {
    data object Rerouted : NavMessage
    data class RerouteFailed(val error: AppError) : NavMessage
}

data class NavUiState(
    val active: Boolean = false,
    val route: Route? = null,
    val destination: Waypoint? = null,
    val progress: RouteProgress? = null,
    val position: SimulatedFix? = null,
    val playing: Boolean = false,
    val speed: Int = 1,
    val voiceEnabled: Boolean = true,
    val voiceAvailability: VoiceAvailability = VoiceAvailability.NOT_INITIALIZED,
    val deviating: Boolean = false,
    val rerouting: Boolean = false,
    val rerouteCount: Int = 0,
    val arrived: Boolean = false,
    val message: NavMessage? = null,
)

/**
 * Navigation preview with a simulated vehicle (never presented as live GPS navigation): next-step card,
 * progress, Russian voice prompts through [VoiceGuide], and the reroute hook (off-route detection →
 * [RerouteDecider] → new route request) exercised by "simulate deviation".
 */
class NavigationViewModel(
    private val providerSource: ProviderSource,
    private val voiceGuide: VoiceGuide,
    private val settingsRepository: SettingsRepository,
    private val clock: MonotonicClock = MonotonicClock.SYSTEM,
) : ViewModel() {

    private val _state = MutableStateFlow(NavUiState())
    val state: StateFlow<NavUiState> = _state.asStateFlow()

    private var tracker: RouteProgressTracker? = null
    private var simulationJob: Job? = null
    private var rerouteJob: Job? = null
    private var rerouteDecider = RerouteDecider()
    private var distanceAlong = 0.0
    private var announcedStep = -1
    private var announcedFar = false
    private var announcedNear = false

    init {
        viewModelScope.launch {
            voiceGuide.availability.collect { availability -> _state.update { it.copy(voiceAvailability = availability) } }
        }
    }

    fun start(route: Route, destination: Waypoint) {
        stopSimulation()
        rerouteJob?.cancel()
        tracker = RouteProgressTracker(route)
        rerouteDecider = RerouteDecider()
        distanceAlong = 0.0
        resetAnnouncements()
        _state.value = NavUiState(
            active = true,
            route = route,
            destination = destination,
            playing = true,
            voiceEnabled = _state.value.voiceEnabled,
            voiceAvailability = voiceGuide.availability.value,
        )
        viewModelScope.launch {
            if (settingsRepository.settings.first().voiceGuidance && _state.value.voiceEnabled) {
                voiceGuide.prepare()
            } else {
                _state.update { it.copy(voiceEnabled = false) }
            }
            val first = route.steps.firstOrNull()?.spokenInstruction
            speak(listOfNotNull(START_SPEECH, first).joinToString(" "))
        }
        runSimulation()
    }

    fun pause() {
        stopSimulation()
        _state.update { it.copy(playing = false) }
    }

    fun resume() {
        val s = _state.value
        if (!s.active || s.arrived || s.playing) return
        _state.update { it.copy(playing = true) }
        runSimulation()
    }

    fun setSpeed(multiplier: Int) {
        _state.update { it.copy(speed = multiplier.coerceIn(1, MAX_SPEED)) }
    }

    fun toggleVoice() {
        val enabled = !_state.value.voiceEnabled
        _state.update { it.copy(voiceEnabled = enabled) }
        if (enabled) voiceGuide.prepare() else voiceGuide.stop()
    }

    /** Moves the simulated vehicle off the route so the reroute hook can be observed. */
    fun simulateDeviation() {
        if (!_state.value.active || _state.value.arrived) return
        _state.update { it.copy(deviating = true) }
    }

    fun stop() {
        stopSimulation()
        rerouteJob?.cancel()
        voiceGuide.stop()
        tracker = null
        _state.value = NavUiState(voiceEnabled = _state.value.voiceEnabled, voiceAvailability = _state.value.voiceAvailability)
    }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    override fun onCleared() {
        voiceGuide.stop()
    }

    private fun stopSimulation() {
        simulationJob?.cancel()
        simulationJob = null
    }

    private fun runSimulation() {
        val route = _state.value.route ?: return
        val simulator = RouteSimulator(route.geometry, route.mode.simulationSpeedMps)
        stopSimulation()
        simulationJob = viewModelScope.launch {
            simulator.run(distanceAlong) { _state.value.speed.toDouble() }.collect { fix -> onFix(fix) }
        }
    }

    private fun onFix(rawFix: SimulatedFix) {
        val activeTracker = tracker ?: return
        if (_state.value.rerouting) return
        distanceAlong = rawFix.distanceAlongMeters
        val fix = if (_state.value.deviating) {
            rawFix.copy(position = GeoMath.destination(rawFix.position, rawFix.bearing + 90.0, DEVIATION_METERS))
        } else {
            rawFix
        }
        val progress = activeTracker.update(fix.position)
        _state.update { it.copy(position = fix, progress = progress) }
        announce(progress)
        if (rerouteDecider.onProgress(progress.offRoute, clock.nowMillis())) {
            // Runs outside the simulation coroutine, which reroute() cancels before requesting a new route.
            _state.update { it.copy(rerouting = true) }
            rerouteJob = viewModelScope.launch { reroute(fix.position) }
            return
        }
        if (progress.arrived) {
            speak(ARRIVED_SPEECH)
            _state.update { it.copy(arrived = true, playing = false) }
            stopSimulation()
        }
    }

    private suspend fun reroute(from: GeoPoint) {
        val s = _state.value
        stopSimulation()
        val destination = s.destination
        val route = s.route
        if (destination == null || route == null) {
            _state.update { it.copy(rerouting = false) }
            return
        }
        val request = RouteRequest(
            origin = Waypoint(from, CURRENT_POSITION_LABEL),
            destination = destination,
            mode = route.mode,
            options = RouteOptions(alternatives = false),
        )
        val result = providerSource.current().routes.route(request)
        val newRoute = (result as? Outcome.Success)?.value?.let(RouteSelection::normalize)?.firstOrNull()
        if (newRoute != null) {
            tracker = RouteProgressTracker(newRoute)
            distanceAlong = 0.0
            resetAnnouncements()
            _state.update {
                it.copy(route = newRoute, rerouting = false, deviating = false, rerouteCount = it.rerouteCount + 1, message = NavMessage.Rerouted)
            }
            speak(REROUTED_SPEECH)
        } else {
            val error = (result as? Outcome.Failure)?.error ?: AppError.NoRoute
            // The simulated vehicle "returns" to the original route so the preview can continue.
            _state.update { it.copy(rerouting = false, deviating = false, message = NavMessage.RerouteFailed(error)) }
        }
        if (_state.value.playing) runSimulation()
    }

    private fun resetAnnouncements() {
        announcedStep = -1
        announcedFar = false
        announcedNear = false
    }

    private fun announce(progress: RouteProgress) {
        val next = progress.nextStep ?: return
        val stepIndex = progress.currentStepIndex + 1
        if (stepIndex != announcedStep) {
            announcedStep = stepIndex
            announcedFar = false
            announcedNear = false
        }
        val mode = _state.value.route?.mode ?: TravelMode.CAR
        val far = if (mode == TravelMode.CAR) FAR_CAR_METERS else FAR_SLOW_METERS
        val near = if (mode == TravelMode.CAR) NEAR_CAR_METERS else NEAR_SLOW_METERS
        val distance = progress.distanceToNextManeuverMeters
        when {
            distance <= near && !announcedNear -> {
                announcedNear = true
                announcedFar = true
                speak(next.spokenInstruction)
            }
            distance <= far && distance > near && !announcedFar -> {
                announcedFar = true
                speak("Через ${spokenDistance(distance)} ${next.spokenInstruction.replaceFirstChar { it.lowercaseChar() }}")
            }
        }
    }

    private fun speak(text: String) {
        val s = _state.value
        if (s.voiceEnabled && s.voiceAvailability == VoiceAvailability.READY) voiceGuide.speak(text)
    }

    companion object {
        const val MAX_SPEED = 8
        const val DEVIATION_METERS = 120.0
        const val FAR_CAR_METERS = 300.0
        const val NEAR_CAR_METERS = 40.0
        const val FAR_SLOW_METERS = 100.0
        const val NEAR_SLOW_METERS = 15.0
        const val START_SPEECH = "Начинаем симуляцию маршрута."
        const val ARRIVED_SPEECH = "Вы прибыли в пункт назначения."
        const val REROUTED_SPEECH = "Маршрут перестроен."
        const val CURRENT_POSITION_LABEL = "Текущее положение"

        /** «300 метров», «1 километр», «1,5 километра». */
        fun spokenDistance(meters: Double): String {
            if (meters < 1000) {
                val rounded = maxOf(10L, ((meters / 50).roundToLong() * 50))
                return RussianPlural.format(rounded, "метр", "метра", "метров")
            }
            val tenths = (meters / 100).roundToLong()
            return if (tenths % 10 == 0L) {
                RussianPlural.format(tenths / 10, "километр", "километра", "километров")
            } else {
                String.format(Locale.forLanguageTag("ru-RU"), "%.1f километра", tenths / 10.0)
            }
        }
    }
}
