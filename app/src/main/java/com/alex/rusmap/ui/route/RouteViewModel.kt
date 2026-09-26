package com.alex.rusmap.ui.route

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.geo.PolylineCodec
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteCapabilities
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.RouteOptions
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.model.TrafficSegment
import com.alex.rusmap.core.domain.model.TransitItinerary
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.repository.HistoryRepository
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.usecase.PlanRouteUseCase
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.data.providers.ProviderSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

sealed interface RouteResult {
    data object Idle : RouteResult
    data object Loading : RouteResult
    data class Routes(val routes: List<Route>, val selected: Int, val origin: DataOrigin) : RouteResult {
        val selectedRoute: Route get() = routes[selected]
    }
    data class Transit(val itineraries: List<TransitItinerary>, val origin: DataOrigin) : RouteResult

    /** A route from history shown offline after a failed recalculation. */
    data class SavedOffline(val entry: RouteHistoryEntry, val error: AppError) : RouteResult
    data class Error(val error: AppError) : RouteResult
}

sealed interface RouteMessage {
    data object MyLocationUnknown : RouteMessage
}

data class RouteUiState(
    val origin: Waypoint? = null,
    val destination: Waypoint? = null,
    val via: List<Waypoint> = emptyList(),
    val mode: TravelMode = TravelMode.CAR,
    val avoid: Set<Avoidance> = emptySet(),
    val capabilities: RouteCapabilities? = null,
    val transitAvailability: FeatureAvailability = FeatureAvailability.ProviderRequired,
    val result: RouteResult = RouteResult.Idle,
    val traffic: List<TrafficSegment> = emptyList(),
    val trafficEnabled: Boolean = false,
    val message: RouteMessage? = null,
) {
    val ready: Boolean get() = origin != null && destination != null
    val selectedRoute: Route? get() = (result as? RouteResult.Routes)?.selectedRoute
    val alternativeRoutes: List<Route>
        get() = (result as? RouteResult.Routes)?.let { r -> r.routes.filterIndexed { i, _ -> i != r.selected } }.orEmpty()

    /**
     * How far from the chosen origin the selected route starts, when that is worth telling ([FAR_FROM_ROUTE_METERS] or
     * more): a router takes a point away from its roads to the nearest one — a point in the sea was «reached» on an
     * island 45 km away, with «Вы прибыли в пункт назначения».
     */
    val farStartMeters: Double? get() = farFrom(origin, selectedRoute?.geometry?.firstOrNull())

    /** Like [farStartMeters], for the destination and the end of the route. */
    val farEndMeters: Double? get() = farFrom(destination, selectedRoute?.geometry?.lastOrNull())

    private fun farFrom(chosen: Waypoint?, routeEnd: GeoPoint?): Double? {
        if (chosen == null || routeEnd == null) return null
        return GeoMath.distanceMeters(chosen.point, routeEnd).takeIf { it >= FAR_FROM_ROUTE_METERS }
    }

    companion object {
        /** A route end this far from the chosen point (or farther) is mentioned; nearer, it is the usual way to a door. */
        const val FAR_FROM_ROUTE_METERS = 300.0
    }
}

/**
 * Route planner: origin/destination/via selection, travel modes, provider-capability-aware options,
 * alternatives, public transport through the (demo or provider-required) transit provider, and history.
 *
 * The plan (points, mode, avoided road types) survives process death in [savedState] and is computed again on return.
 */
class RouteViewModel(
    private val providerSource: ProviderSource,
    private val historyRepository: HistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val savedState: SavedStateHandle,
    private val wallClock: WallClock,
) : ViewModel() {

    private val _state = MutableStateFlow(restorePlan())
    val state: StateFlow<RouteUiState> = _state.asStateFlow()
    private var computeJob: Job? = null
    private var trafficJob: Job? = null

    /** Key of the last route written to history; kept with the plan so a recomputation after process death is not saved twice. */
    private var lastSavedKey: String? = savedState[KEY_HISTORY_KEY]

    init {
        // Android may end the process while RusMap is in the background: the planner must not come back empty.
        viewModelScope.launch {
            _state.map { PlanSnapshot(it.origin, it.destination, it.via, it.mode, it.avoid) }
                .distinctUntilChanged()
                .collect(::savePlan)
        }
        if (_state.value.ready && _state.value.mode != TravelMode.TRANSIT) compute()
        viewModelScope.launch {
            providerSource.providers.collect { providers ->
                _state.update {
                    it.copy(
                        capabilities = providers.routes.capabilities(it.mode),
                        transitAvailability = providers.transit.availability,
                    )
                }
                if (_state.value.mode == TravelMode.TRANSIT && _state.value.ready) compute()
                refreshTraffic()
            }
        }
    }

    fun setOrigin(waypoint: Waypoint) = changePoints { it.copy(origin = waypoint) }

    fun setDestination(waypoint: Waypoint) = changePoints { it.copy(destination = waypoint) }

    /** Uses the current fix as origin; asks the UI to explain when the fix is not known yet. */
    fun setOriginToMyLocation(fix: LocationFix?, label: String) {
        if (fix == null) {
            _state.update { it.copy(message = RouteMessage.MyLocationUnknown) }
            return
        }
        setOrigin(MyLocationPoint.waypoint(fix.point, label))
    }

    fun addVia(waypoint: Waypoint) {
        val max = _state.value.capabilities?.maxViaPoints ?: 0
        if (_state.value.via.size >= max) return
        changePoints { it.copy(via = it.via + waypoint) }
    }

    fun setVia(index: Int, waypoint: Waypoint) = changePoints { s ->
        s.copy(via = s.via.mapIndexed { i, w -> if (i == index) waypoint else w })
    }

    fun removeVia(index: Int) = changePoints { s -> s.copy(via = s.via.filterIndexed { i, _ -> i != index }) }

    fun swap() = changePoints { it.copy(origin = it.destination, destination = it.origin, via = it.via.reversed()) }

    /**
     * A route link (another app, a shared RusMap link) replaces the whole plan at once: the mode is applied first so
     * its via-point limit counts, earlier via points are dropped rather than kept, and the route is computed once.
     * Without [origin] (no start in the link and no location fix) the start is left for the user to choose instead of
     * silently reusing the previous plan's start.
     */
    fun openLink(origin: Waypoint?, via: List<Waypoint>, destination: Waypoint, mode: TravelMode) {
        val caps = providerSource.current().routes.capabilities(mode)
        changePoints { s ->
            s.copy(
                origin = origin,
                via = via.take(caps.maxViaPoints),
                destination = destination,
                mode = mode,
                capabilities = caps,
                avoid = s.avoid.intersect(caps.supportedAvoidances),
            )
        }
    }

    fun setMode(mode: TravelMode) {
        val caps = providerSource.current().routes.capabilities(mode)
        _state.update { s -> s.copy(mode = mode, capabilities = caps, avoid = s.avoid.intersect(caps.supportedAvoidances)) }
        if (_state.value.ready) compute()
    }

    /** Only avoidances the provider declares are accepted; others stay visibly disabled in the UI. */
    fun toggleAvoid(avoidance: Avoidance) {
        val caps = _state.value.capabilities ?: return
        if (avoidance !in caps.supportedAvoidances) return
        _state.update { s -> s.copy(avoid = if (avoidance in s.avoid) s.avoid - avoidance else s.avoid + avoidance) }
        if (_state.value.ready) compute()
    }

    fun selectRoute(index: Int) {
        _state.update { s ->
            val routes = s.result as? RouteResult.Routes ?: return@update s
            if (index !in routes.routes.indices) s else s.copy(result = routes.copy(selected = index))
        }
        refreshTraffic()
    }

    fun clear() {
        computeJob?.cancel()
        _state.update { it.copy(origin = null, destination = null, via = emptyList(), result = RouteResult.Idle, traffic = emptyList()) }
    }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    fun setTrafficEnabled(enabled: Boolean) {
        _state.update { it.copy(trafficEnabled = enabled) }
        refreshTraffic()
    }

    /** Opens a route from history; if recalculation fails (e.g. offline) the saved summary is shown. */
    fun openFromHistory(entry: RouteHistoryEntry) {
        _state.update {
            it.copy(
                origin = entry.origin,
                destination = entry.destination,
                via = entry.via,
                mode = entry.mode,
                capabilities = providerSource.current().routes.capabilities(entry.mode),
            )
        }
        compute(fallback = entry)
    }

    fun retry() = compute()

    private fun changePoints(transform: (RouteUiState) -> RouteUiState) {
        _state.update(transform)
        if (_state.value.ready) compute() else _state.update { it.copy(result = RouteResult.Idle, traffic = emptyList()) }
    }

    private fun compute(fallback: RouteHistoryEntry? = null) {
        val s = _state.value
        val origin = s.origin ?: return
        val destination = s.destination ?: return
        computeJob?.cancel()
        _state.update { it.copy(result = RouteResult.Loading, traffic = emptyList()) }
        computeJob = viewModelScope.launch {
            val providers = providerSource.current()
            val result = if (s.mode == TravelMode.TRANSIT) {
                when (val r = providers.transit.planItineraries(origin.point, destination.point, Instant.ofEpochMilli(wallClock.nowMillis()))) {
                    is Outcome.Success -> RouteResult.Transit(r.value, r.origin)
                    is Outcome.Failure -> RouteResult.Error(r.error)
                }
            } else {
                val request = RouteRequest(origin, destination, s.via, s.mode, RouteOptions(avoid = s.avoid, alternatives = true))
                when (val r = PlanRouteUseCase { providers.routes }(request)) {
                    is Outcome.Success -> RouteResult.Routes(r.value, 0, r.origin)
                    is Outcome.Failure -> if (fallback != null) RouteResult.SavedOffline(fallback, r.error) else RouteResult.Error(r.error)
                }
            }
            _state.update { it.copy(result = result) }
            if (result is RouteResult.Routes) {
                saveHistory(origin, destination, s.via, s.mode, result.selectedRoute)
                refreshTraffic()
            }
        }
    }

    private fun refreshTraffic() {
        trafficJob?.cancel()
        val s = _state.value
        val route = s.selectedRoute
        if (!s.trafficEnabled || route == null) {
            _state.update { it.copy(traffic = emptyList()) }
            return
        }
        trafficJob = viewModelScope.launch {
            val segments = (providerSource.current().traffic.trafficAlong(route) as? Outcome.Success)?.value.orEmpty()
            _state.update { it.copy(traffic = segments) }
        }
    }

    private suspend fun saveHistory(origin: Waypoint, destination: Waypoint, via: List<Waypoint>, mode: TravelMode, route: Route) {
        if (!settingsRepository.settings.first().saveRouteHistory) return
        val key = listOf(origin.point, destination.point, via.map { it.point }, mode).toString()
        if (key == lastSavedKey) return
        lastSavedKey = key
        savedState[KEY_HISTORY_KEY] = key
        historyRepository.addRoute(
            RouteHistoryEntry(
                id = 0,
                origin = origin,
                destination = destination,
                via = via,
                mode = mode,
                distanceMeters = route.distanceMeters,
                durationSeconds = route.durationSeconds,
                geometryPolyline6 = PolylineCodec.encode(route.geometry, 6).takeIf { it.length <= MAX_SAVED_GEOMETRY },
                createdAt = wallClock.nowMillis(),
            ),
        )
    }

    private data class PlanSnapshot(
        val origin: Waypoint?,
        val destination: Waypoint?,
        val via: List<Waypoint>,
        val mode: TravelMode,
        val avoid: Set<Avoidance>,
    )

    private fun savePlan(plan: PlanSnapshot) {
        saveWaypoint(KEY_ORIGIN, plan.origin)
        saveWaypoint(KEY_DESTINATION, plan.destination)
        savedState[KEY_VIA_LAT] = plan.via.map { it.point.latitude }.toDoubleArray()
        savedState[KEY_VIA_LON] = plan.via.map { it.point.longitude }.toDoubleArray()
        savedState[KEY_VIA_LABELS] = ArrayList(plan.via.map { it.label.take(MAX_LABEL_LENGTH) })
        // Only non-null elements, like every other list in the saved state ("" = no place id).
        savedState[KEY_VIA_PLACES] = ArrayList(plan.via.map { it.placeId.orEmpty() })
        savedState[KEY_MODE] = plan.mode.name
        savedState[KEY_AVOID] = ArrayList(plan.avoid.map { it.name })
    }

    private fun saveWaypoint(key: String, waypoint: Waypoint?) {
        savedState["$key.lat"] = waypoint?.point?.latitude
        savedState["$key.lon"] = waypoint?.point?.longitude
        savedState["$key.label"] = waypoint?.label?.take(MAX_LABEL_LENGTH)
        savedState["$key.place"] = waypoint?.placeId
    }

    private fun restoreWaypoint(key: String): Waypoint? {
        val lat = savedState.get<Double>("$key.lat") ?: return null
        val lon = savedState.get<Double>("$key.lon") ?: return null
        val label = savedState.get<String>("$key.label") ?: return null
        if (!GeoPoint.isValid(lat, lon)) return null
        return Waypoint(GeoPoint(lat, lon), label.take(MAX_LABEL_LENGTH), savedState.get<String>("$key.place"))
    }

    /** The plan saved before process death (anything malformed is dropped rather than half-restored). */
    private fun restorePlan(): RouteUiState {
        val mode = savedState.get<String>(KEY_MODE)?.let { name -> TravelMode.entries.firstOrNull { it.name == name } }
            ?: return RouteUiState()
        val viaLat = savedState.get<DoubleArray>(KEY_VIA_LAT) ?: DoubleArray(0)
        val viaLon = savedState.get<DoubleArray>(KEY_VIA_LON) ?: DoubleArray(0)
        val viaLabels = savedState.get<ArrayList<String>>(KEY_VIA_LABELS) ?: arrayListOf()
        val viaPlaces = savedState.get<ArrayList<String>>(KEY_VIA_PLACES)
        val via = if (viaLat.size == viaLon.size && viaLat.size == viaLabels.size) {
            viaLat.indices.filter { GeoPoint.isValid(viaLat[it], viaLon[it]) }.map {
                Waypoint(GeoPoint(viaLat[it], viaLon[it]), viaLabels[it].take(MAX_LABEL_LENGTH), viaPlaces?.getOrNull(it)?.ifEmpty { null })
            }
        } else {
            emptyList()
        }
        val avoid = savedState.get<ArrayList<String>>(KEY_AVOID).orEmpty()
            .mapNotNull { name -> Avoidance.entries.firstOrNull { it.name == name } }.toSet()
        val caps = providerSource.current().routes.capabilities(mode)
        return RouteUiState(
            origin = restoreWaypoint(KEY_ORIGIN),
            destination = restoreWaypoint(KEY_DESTINATION),
            via = via.take(caps.maxViaPoints),
            mode = mode,
            avoid = avoid.intersect(caps.supportedAvoidances),
            capabilities = caps,
        )
    }

    private companion object {
        const val MAX_SAVED_GEOMETRY = 100_000
        const val MAX_LABEL_LENGTH = 200
        const val KEY_ORIGIN = "route.plan.origin"
        const val KEY_DESTINATION = "route.plan.destination"
        const val KEY_VIA_LAT = "route.plan.via.lat"
        const val KEY_VIA_LON = "route.plan.via.lon"
        const val KEY_VIA_LABELS = "route.plan.via.labels"
        const val KEY_VIA_PLACES = "route.plan.via.places"
        const val KEY_MODE = "route.plan.mode"
        const val KEY_AVOID = "route.plan.avoid"
        const val KEY_HISTORY_KEY = "route.plan.history-key"
    }
}

/** «Моё местоположение» as a route point, tagged so that it is recognised later (e.g. when guidance starts). */
object MyLocationPoint {
    /** Kept with the plan across process death; route history keeps no place ids, so there the label counts. */
    const val PLACE_ID = "my-location"

    fun waypoint(point: GeoPoint, label: String) = Waypoint(point, label, PLACE_ID)

    /** A place of that name (e.g. a favourite called «Моё местоположение») has an id of its own and is a fixed point. */
    fun matches(waypoint: Waypoint?, label: String): Boolean =
        waypoint != null && (waypoint.placeId == PLACE_ID || (waypoint.placeId == null && waypoint.label == label))
}
