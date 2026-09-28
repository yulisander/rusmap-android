package com.alex.rusmap.ui.signals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.signal.HeadingTracker
import com.alex.rusmap.core.domain.signal.SignalDisplayPolicy
import com.alex.rusmap.core.domain.signal.SignalFreshness
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.core.domain.signal.SignalPollPolicy
import com.alex.rusmap.core.domain.signal.TimedIndication
import com.alex.rusmap.core.domain.util.MonotonicClock
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.data.providers.ProviderSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Traffic signal countdowns on the map and the state of their source (for the settings page). */
data class SignalsUiState(
    /** The map layer is switched on in the settings. */
    val enabled: Boolean = true,
    val status: SignalSourceStatus = SignalSourceStatus.NotConfigured(NOT_CONFIGURED),
    /** Markers to draw now; empty whenever nothing fresh and certain is known. */
    val markers: List<SignalMarker> = emptyList(),
    /** The last request failed (told on the settings page, never over the map). */
    val lastError: AppError? = null,
    /** Wall-clock time of the last answer of the source. */
    val lastAnswerMillis: Long? = null,
) {
    companion object {
        const val NOT_CONFIGURED = "no-key"
    }
}

/**
 * Asks the configured live signal source (SPaT) for the area around the user and turns its answers into countdown
 * markers. Only in the foreground, with the layer switched on, a source configured, a current fix with a known direction
 * of travel and a street-level map; otherwise it asks nothing and shows nothing. Requests follow the source's interval,
 * back off after failures and always ask about the area around the current position. Received indications are pinned to
 * the monotonic clock and re-evaluated four times a second (the number changes once a second); what is older than the
 * TTL or has run out disappears, and nothing is ever extrapolated into a next phase.
 */
class TrafficSignalsViewModel(
    private val providers: ProviderSource,
    private val settingsRepository: SettingsRepository,
    /** Same time base as [LocationFix.elapsedRealtimeMillis] (Android `elapsedRealtime`). */
    private val elapsedRealtimeClock: MonotonicClock,
    private val wallClock: WallClock,
) : ViewModel() {

    private data class Inputs(val fix: LocationFix? = null, val zoom: Double = 0.0, val heading: Double? = null)

    private val inputs = MutableStateFlow(Inputs())
    private val foreground = MutableStateFlow(false)
    private val pinned = MutableStateFlow<List<TimedIndication>>(emptyList())
    private val headingTracker = HeadingTracker()

    private val _state = MutableStateFlow(SignalsUiState())
    val state: StateFlow<SignalsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.map { it.trafficSignals }.distinctUntilChanged().collect { on -> _state.update { it.copy(enabled = on) } }
        }
        viewModelScope.launch {
            providers.providers.map { it.trafficSignals }.distinctUntilChanged().collect { provider ->
                _state.update { it.copy(status = provider.status, lastError = null, lastAnswerMillis = null) }
            }
        }
        viewModelScope.launch {
            val wanted = inputs.map { it.fix != null && it.heading != null && it.zoom >= SignalDisplayPolicy.MIN_ZOOM }.distinctUntilChanged()
            combine(
                settingsRepository.settings.map { it.trafficSignals }.distinctUntilChanged(),
                providers.providers.map { it.trafficSignals }.distinctUntilChanged(),
                foreground,
                wanted,
            ) { on, provider, visible, useful ->
                provider.takeIf { on && visible && useful && provider.status !is SignalSourceStatus.NotConfigured }
            }.distinctUntilChanged().collectLatest { provider ->
                if (provider == null) pinned.value = emptyList() else poll(provider)
            }
        }
        viewModelScope.launch {
            combine(pinned, inputs) { list, input -> list to input }.collectLatest { (list, input) ->
                while (true) {
                    val now = elapsedRealtimeClock.nowMillis()
                    val markers = SignalDisplayPolicy.markers(list, input.fix?.point, input.heading, input.zoom, now)
                    _state.update { it.copy(markers = markers) }
                    // Everything expired: nothing to count down until the next answer.
                    if (list.none { SignalFreshness.isFresh(it, now) }) break
                    delay(TICK_MS)
                }
            }
        }
    }

    private suspend fun poll(provider: TrafficSignalProvider) {
        val policy = SignalPollPolicy(provider.pollIntervalMillis)
        var failures = 0
        var sites: List<SignalSite> = emptyList()
        var sitesCenter: GeoPoint? = null
        while (true) {
            val input = inputs.value
            val fix = input.fix ?: return
            val heading = input.heading ?: return
            var error: AppError? = null
            // The source's intersections around the user (a list cached by the source: no request while it is fresh).
            if (policy.movedAway(sitesCenter, fix.point)) {
                when (val found = provider.sitesNear(fix.point, SITES_RADIUS_METERS)) {
                    is Outcome.Success -> {
                        sites = found.value
                        sitesCenter = fix.point
                    }
                    is Outcome.Failure -> error = found.error
                }
            }
            if (error == null) {
                val targets = SignalDisplayPolicy.targets(sites, fix.point, heading, provider.maxSitesPerPoll)
                if (targets.isEmpty()) {
                    // No covered intersection ahead: nothing is asked and nothing is shown.
                    pinned.value = emptyList()
                } else {
                    when (val answer = provider.signals(targets)) {
                        is Outcome.Success -> {
                            pinned.value = SignalFreshness.pin(answer.value, elapsedRealtimeClock.nowMillis(), wallClock.nowMillis())
                            _state.update { it.copy(lastAnswerMillis = wallClock.nowMillis()) }
                        }
                        // What arrived before expires by itself: nothing is kept alive or continued.
                        is Outcome.Failure -> error = answer.error
                    }
                }
            }
            failures = if (error == null) 0 else failures + 1
            _state.update { it.copy(lastError = error) }
            // A refused request (the key's daily budget) says when to ask again: not before, however the back-off runs.
            val retryAfter = (error as? AppError.RateLimited)?.retryAfterSeconds?.times(1_000)
            delay(maxOf(policy.delayAfter(failures), retryAfter ?: 0L))
        }
    }

    fun onForeground() {
        foreground.value = true
    }

    fun onBackground() {
        foreground.value = false
    }

    /**
     * The user's current fix (null without a recent one), the map zoom and, during live guidance, the direction of the
     * route at the user's position (it decides the approach even while the car stands still).
     */
    fun onMapInputs(fix: LocationFix?, zoom: Double, routeBearing: Double?) {
        val now = elapsedRealtimeClock.nowMillis()
        val heading = when {
            fix == null -> null
            fix != inputs.value.fix || routeBearing != null -> headingTracker.onFix(fix, now, routeBearing)
            else -> headingTracker.heading(fix.point, now)
        }
        inputs.value = Inputs(fix, zoom, heading)
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update { it.copy(trafficSignals = enabled) } }
    }

    companion object {
        /** The part of the source's intersection list kept around the user (polls ask about those ahead within 500 m). */
        const val SITES_RADIUS_METERS = 1_000.0

        const val TICK_MS = 250L
    }
}
