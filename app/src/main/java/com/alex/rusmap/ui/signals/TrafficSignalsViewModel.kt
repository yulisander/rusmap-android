package com.alex.rusmap.ui.signals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.Tiles
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.provider.StaticSignalProvider
import com.alex.rusmap.core.domain.provider.StaticSignalReport
import com.alex.rusmap.core.domain.provider.TrafficSignalProvider
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.signal.HeadingTracker
import com.alex.rusmap.core.domain.signal.SignalDisplayPolicy
import com.alex.rusmap.core.domain.signal.SignalFreshness
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.core.domain.signal.SignalPollPolicy
import com.alex.rusmap.core.domain.signal.StaticSignalPolicy
import com.alex.rusmap.core.domain.signal.TimedIndication
import com.alex.rusmap.core.domain.signal.ZoomThreshold
import com.alex.rusmap.core.domain.util.MonotonicClock
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.data.providers.ProviderSource
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Traffic lights on the map and the state of their sources (for the settings page). */
data class SignalsUiState(
    /** The map layer is switched on in the settings. */
    val enabled: Boolean = true,
    val status: SignalSourceStatus = SignalSourceStatus.NotConfigured(NOT_CONFIGURED),
    /** Live countdown markers to draw now; empty whenever nothing fresh and certain is known. */
    val markers: List<SignalMarker> = emptyList(),
    /** Traffic lights from OpenStreetMap to draw now: positions only (those at a live countdown are left out). */
    val staticSignals: List<StaticSignal> = emptyList(),
    /** Whether [staticSignals] came from an older copy (no answer from the servers). */
    val staticOrigin: DataOrigin = DataOrigin.LIVE,
    /** The last request for OpenStreetMap lights failed (settings page only). */
    val staticError: AppError? = null,
    /** What the map says about the OpenStreetMap layer: never silent about why no lights are drawn. */
    val staticStatus: StaticLayerStatus = StaticLayerStatus.Hidden,
    /** What the last request for OpenStreetMap lights did: servers asked, their answers, tiles from the cache. */
    val staticReport: StaticSignalReport? = null,
    /** The last request of the live source failed (told on the settings page, never over the map). */
    val lastError: AppError? = null,
    /** Wall-clock time of the last answer of the live source. */
    val lastAnswerMillis: Long? = null,
) {
    companion object {
        const val NOT_CONFIGURED = "no-key"
    }
}

/**
 * The state of the OpenStreetMap layer as the map says it (a small chip; see [TrafficSignalsViewModel]): whatever the
 * reason no light is drawn, it is said — switched off, too far out, still loading, none mapped here, or failed.
 */
sealed interface StaticLayerStatus {
    /** Nothing to say: the map is too far out for traffic lights to matter ([StaticSignalPolicy.STATUS_MIN_ZOOM]). */
    data object Hidden : StaticLayerStatus

    /** The user switched the layer off (kept as chosen; the chip offers to switch it on). */
    data object Off : StaticLayerStatus

    /** Lights need a closer map ([StaticSignalPolicy.MIN_ZOOM]), or the map covers too many tiles to ask for. */
    data object ZoomIn : StaticLayerStatus

    data object Loading : StaticLayerStatus

    /** [count] lights on the visible map; [cached]: from tiles saved earlier, the servers did not answer now. */
    data class Shown(val count: Int, val cached: Boolean) : StaticLayerStatus

    /** The area is loaded, and OpenStreetMap has no traffic light mapped in it. */
    data class NoneMapped(val cached: Boolean) : StaticLayerStatus

    /** Nothing could be loaded for this area; [retrying]: another attempt follows by itself. */
    data class Failed(val error: AppError, val retrying: Boolean) : StaticLayerStatus
}

/** What the map shows and where the user is: the signal layers work from these. */
data class SignalMapInputs(
    /** The user's current fix (null without a recent one). */
    val fix: LocationFix? = null,
    val zoom: Double = 0.0,
    /** The centre of the map. */
    val center: GeoPoint? = null,
    val visibleArea: BoundingBox? = null,
    /** Live guidance runs: countdowns only for the user's own approach ahead. */
    val guidance: Boolean = false,
    /** Under guidance, the direction of the route at the user's position (it decides the approach while the car waits). */
    val routeBearing: Double? = null,
)

/**
 * Traffic lights on the map, in two layers:
 *
 * - **OpenStreetMap lights** (positions only, no colour or time): asked for the visible area once the map has rested
 *   ([StaticSignalPolicy.DEBOUNCE_MILLIS]) from [StaticSignalPolicy.MIN_ZOOM], a newer area cancelling an older request;
 *   tiles are cached by the provider, whose answer reaches a little beyond the map (whole tiles); failures keep what was
 *   shown and retry with back-off, or at once on [retryStatic]. [SignalsUiState.staticStatus] says on the map what the
 *   layer is doing.
 * - **Live countdowns** (Seoul T-DATA with the user's key): under guidance only the user's own approach ahead (as
 *   before); when browsing the map, every approach of the intersections nearest to its centre, each on its own arm —
 *   none is picked for the user. Requests follow the source's interval and back off; indications are pinned to the
 *   monotonic clock and re-evaluated four times a second; what is older than the TTL or has run out disappears, and
 *   nothing is ever extrapolated into a next phase.
 *
 * Nothing is asked in the background or with the layer switched off.
 */
@OptIn(FlowPreview::class)
class TrafficSignalsViewModel(
    private val providers: ProviderSource,
    private val settingsRepository: SettingsRepository,
    /** Same time base as [LocationFix.elapsedRealtimeMillis] (Android `elapsedRealtime`). */
    private val elapsedRealtimeClock: MonotonicClock,
    private val wallClock: WallClock,
) : ViewModel() {

    private data class Inputs(val map: SignalMapInputs = SignalMapInputs(), val heading: Double? = null) {
        /** Guidance with a known direction: countdowns for the user's approach ahead only. */
        val guided: Boolean get() = map.guidance && map.fix != null && heading != null

        /** Whether live data could be shown now, and in which of the two ways. */
        val live: LiveMode?
            get() = when {
                map.guidance -> LiveMode.GUIDANCE.takeIf { guided && ZoomThreshold.reached(map.zoom, SignalDisplayPolicy.MIN_ZOOM) }
                map.center != null && ZoomThreshold.reached(map.zoom, SignalDisplayPolicy.BROWSE_MIN_ZOOM) -> LiveMode.BROWSE
                else -> null
            }
    }

    private enum class LiveMode { GUIDANCE, BROWSE }

    /** Where the requests for OpenStreetMap lights stand. */
    private sealed interface StaticLoad {
        data object Idle : StaticLoad
        data class Loading(val area: BoundingBox) : StaticLoad

        /** [covered]: the whole tiles of [area], which the answer holds (a map moved within them needs nothing new). */
        data class Loaded(val area: BoundingBox, val covered: BoundingBox, val origin: DataOrigin) : StaticLoad
        data class Failed(val area: BoundingBox, val error: AppError, val retrying: Boolean) : StaticLoad
        data class TooLarge(val area: BoundingBox) : StaticLoad
    }

    private data class StaticRequest(val active: Boolean, val area: BoundingBox?, val provider: StaticSignalProvider, val retry: Int)

    /**
     * What the OpenStreetMap layer depends on: the rested area, and the zoom only as far as its thresholds go (so that a
     * pinch recomputes nothing between them). [zoom] is the lowest zoom of the band.
     */
    private data class MapView(val zoom: Double, val area: BoundingBox?)

    private fun bandOf(zoom: Double): Double = when {
        !ZoomThreshold.reached(zoom, StaticSignalPolicy.STATUS_MIN_ZOOM) -> 0.0
        !ZoomThreshold.reached(zoom, StaticSignalPolicy.MIN_ZOOM) -> StaticSignalPolicy.STATUS_MIN_ZOOM
        !ZoomThreshold.reached(zoom, StaticSignalPolicy.CROSSING_MIN_ZOOM) -> StaticSignalPolicy.MIN_ZOOM
        else -> StaticSignalPolicy.CROSSING_MIN_ZOOM
    }

    private val inputs = MutableStateFlow(Inputs())
    private val foreground = MutableStateFlow(false)
    private val pinned = MutableStateFlow<List<TimedIndication>>(emptyList())
    private val liveMarkers = MutableStateFlow<List<SignalMarker>>(emptyList())
    private val staticLoaded = MutableStateFlow<List<StaticSignal>>(emptyList())
    private val staticLoad = MutableStateFlow<StaticLoad>(StaticLoad.Idle)
    private val staticRetry = MutableStateFlow(0)
    private val headingTracker = HeadingTracker()

    private val _state = MutableStateFlow(SignalsUiState())
    val state: StateFlow<SignalsUiState> = _state.asStateFlow()

    init {
        val enabled = settingsRepository.settings.map { it.trafficSignals }.distinctUntilChanged()
        viewModelScope.launch { enabled.collect { on -> _state.update { it.copy(enabled = on) } } }
        viewModelScope.launch {
            providers.providers.map { it.trafficSignals }.distinctUntilChanged().collect { provider ->
                _state.update { it.copy(status = provider.status, lastError = null, lastAnswerMillis = null) }
            }
        }
        // Live countdowns: polling while a mode applies.
        viewModelScope.launch {
            combine(
                enabled,
                providers.providers.map { it.trafficSignals }.distinctUntilChanged(),
                foreground,
                inputs.map { it.live }.distinctUntilChanged(),
            ) { on, provider, inFront, mode ->
                provider.takeIf { on && inFront && mode != null && provider.status !is SignalSourceStatus.NotConfigured }?.let { it to mode }
            }.distinctUntilChanged().collectLatest { active ->
                if (active == null) pinned.value = emptyList() else poll(active.first)
            }
        }
        viewModelScope.launch {
            combine(pinned, inputs) { list, input -> list to input }.collectLatest { (list, input) ->
                while (true) {
                    val now = elapsedRealtimeClock.nowMillis()
                    liveMarkers.value = when (input.live) {
                        LiveMode.GUIDANCE -> SignalDisplayPolicy.markers(list, input.map.fix?.point, input.heading, input.map.zoom, now)
                        LiveMode.BROWSE -> SignalDisplayPolicy.approachMarkers(list, input.map.center!!, input.map.visibleArea, input.map.zoom, now)
                        null -> emptyList()
                    }
                    // Everything expired: nothing to count down until the next answer.
                    if (list.none { SignalFreshness.isFresh(it, now) }) break
                    delay(TICK_MS)
                }
            }
        }
        // OpenStreetMap lights: the visible area from MIN_ZOOM, once the map has rested (or at once when asked again).
        viewModelScope.launch {
            combine(
                enabled,
                foreground,
                inputs.map { i -> i.map.visibleArea?.takeIf { ZoomThreshold.reached(i.map.zoom, StaticSignalPolicy.MIN_ZOOM) } }.distinctUntilChanged(),
                providers.providers.map { it.staticSignals }.distinctUntilChanged(),
                staticRetry,
            ) { on, inFront, area, provider, retry -> StaticRequest(on && inFront, area, provider, retry) }
                .debounce(StaticSignalPolicy.DEBOUNCE_MILLIS)
                .collectLatest { request -> if (request.active && request.area != null) loadStatic(request.provider, request.area) }
        }
        viewModelScope.launch {
            // The zoom and the rested area matter here (the loaded lights reach a little beyond the map): a pan in between
            // changes nothing.
            val view = inputs.map { MapView(bandOf(it.map.zoom), it.map.visibleArea) }.distinctUntilChanged()
            combine(enabled, staticLoaded, liveMarkers, view, staticLoad) { on, loaded, live, v, load ->
                val static = if (on) StaticSignalPolicy.visible(loaded, v.zoom, live) else emptyList()
                Triple(if (on) live else emptyList(), static, staticStatus(on, v.zoom, v.area, load, static))
            }.collect { (live, static, status) -> _state.update { it.copy(markers = live, staticSignals = static, staticStatus = status) } }
        }
    }

    private suspend fun loadStatic(provider: StaticSignalProvider, area: BoundingBox) {
        var failures = 0
        while (true) {
            staticLoad.value = StaticLoad.Loading(area)
            val answer = provider.signalsIn(area)
            _state.update { it.copy(staticReport = provider.lastReport ?: it.staticReport) }
            when (answer) {
                is Outcome.Success -> {
                    staticLoaded.value = StaticSignalPolicy.withoutJunctionCrossings(answer.value)
                    staticLoad.value = StaticLoad.Loaded(area, coveredBy(area), answer.origin)
                    _state.update { it.copy(staticOrigin = answer.origin, staticError = null) }
                    return
                }
                is Outcome.Failure -> {
                    // What was shown stays (traffic lights do not move); the same area is asked again a little later.
                    _state.update { it.copy(staticError = answer.error) }
                    if (answer.error is AppError.InvalidInput) {
                        staticLoad.value = StaticLoad.TooLarge(area)
                        return
                    }
                    val retrying = ++failures <= STATIC_RETRIES
                    staticLoad.value = StaticLoad.Failed(area, answer.error, retrying)
                    if (!retrying) return
                    delay(STATIC_RETRY_MS shl (failures - 1))
                }
            }
        }
    }

    /** What the map says about the OpenStreetMap layer for [area] at [zoom], given where the requests stand. */
    private fun staticStatus(enabled: Boolean, zoom: Double, area: BoundingBox?, load: StaticLoad, shown: List<StaticSignal>): StaticLayerStatus =
        when {
            !ZoomThreshold.reached(zoom, StaticSignalPolicy.STATUS_MIN_ZOOM) -> StaticLayerStatus.Hidden
            !enabled -> StaticLayerStatus.Off
            !ZoomThreshold.reached(zoom, StaticSignalPolicy.MIN_ZOOM) -> StaticLayerStatus.ZoomIn
            area == null -> StaticLayerStatus.Hidden
            load is StaticLoad.TooLarge && load.area == area -> StaticLayerStatus.ZoomIn
            load is StaticLoad.Failed && load.area == area -> StaticLayerStatus.Failed(load.error, load.retrying)
            load is StaticLoad.Loaded && area in load.covered -> {
                val count = shown.count { it.location in area }
                val cached = load.origin == DataOrigin.CACHED
                if (count > 0) StaticLayerStatus.Shown(count, cached) else StaticLayerStatus.NoneMapped(cached)
            }
            // A new area waits for its request (the map has just moved), or the request runs.
            else -> StaticLayerStatus.Loading
        }

    /** The whole tiles of [area] (what the provider's answer holds). */
    private fun coveredBy(area: BoundingBox): BoundingBox =
        Tiles.covering(area, StaticSignalPolicy.TILE_ZOOM).map { it.bounds }.reduce { a, b ->
            BoundingBox(minOf(a.south, b.south), minOf(a.west, b.west), maxOf(a.north, b.north), maxOf(a.east, b.east))
        }

    /** Asks for the OpenStreetMap lights of the map again now (the map's «Повторить»). */
    fun retryStatic() {
        staticRetry.update { it + 1 }
    }

    private suspend fun poll(provider: TrafficSignalProvider) {
        val policy = SignalPollPolicy(provider.pollIntervalMillis)
        var failures = 0
        var sites: List<SignalSite> = emptyList()
        var sitesCenter: GeoPoint? = null
        while (true) {
            val input = inputs.value
            val mode = input.live ?: return
            // Under guidance the list is kept around the user, when browsing around the centre of the map.
            val anchor = (if (mode == LiveMode.GUIDANCE) input.map.fix?.point else input.map.center) ?: return
            var error: AppError? = null
            // The source's intersections around it (a list cached by the source: no request while it is fresh).
            if (policy.movedAway(sitesCenter, anchor)) {
                when (val found = provider.sitesNear(anchor, SITES_RADIUS_METERS)) {
                    is Outcome.Success -> {
                        sites = found.value
                        sitesCenter = anchor
                    }
                    is Outcome.Failure -> error = found.error
                }
            }
            if (error == null) {
                val targets = when (mode) {
                    LiveMode.GUIDANCE -> SignalDisplayPolicy.targets(sites, anchor, input.heading!!, provider.maxSitesPerPoll)
                    LiveMode.BROWSE -> SignalDisplayPolicy.browseTargets(sites, anchor, input.map.visibleArea, provider.maxSitesPerPoll)
                }
                if (targets.isEmpty()) {
                    // No covered intersection ahead or on the map: nothing is asked and nothing is shown.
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

    fun onMapInputs(map: SignalMapInputs) {
        val now = elapsedRealtimeClock.nowMillis()
        val fix = map.fix
        val heading = when {
            fix == null -> null
            fix != inputs.value.map.fix || map.routeBearing != null -> headingTracker.onFix(fix, now, map.routeBearing)
            else -> headingTracker.heading(fix.point, now)
        }
        inputs.value = Inputs(map, heading)
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update { it.copy(trafficSignals = enabled) } }
    }

    companion object {
        /** The part of the source's intersection list kept around the user or the map (polls ask about a few of them). */
        const val SITES_RADIUS_METERS = 1_000.0

        const val TICK_MS = 250L

        /** OpenStreetMap lights: a failed area is asked again after 10 s, 20 s, 40 s, then left until the map moves. */
        const val STATIC_RETRY_MS = 10_000L
        const val STATIC_RETRIES = 3
    }
}
