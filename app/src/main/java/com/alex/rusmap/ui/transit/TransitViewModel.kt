package com.alex.rusmap.ui.transit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.ServiceAlert
import com.alex.rusmap.core.domain.model.TransitArrival
import com.alex.rusmap.core.domain.model.TransitStop
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.data.providers.ProviderSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StopWithArrivals(val stop: TransitStop, val distanceMeters: Double, val arrivals: List<TransitArrival>)

data class TransitUiState(
    val availability: FeatureAvailability = FeatureAvailability.ProviderRequired,
    val loading: Boolean = false,
    val stops: List<StopWithArrivals> = emptyList(),
    val alerts: List<ServiceAlert> = emptyList(),
    val error: AppError? = null,
)

/** Transit tab: stops/arrivals/alerts from the transit provider (demo fixtures or provider-required). */
class TransitViewModel(
    private val providerSource: ProviderSource,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(TransitUiState())
    val state: StateFlow<TransitUiState> = _state.asStateFlow()
    private var center: GeoPoint? = null
    private var job: Job? = null

    init {
        viewModelScope.launch {
            providerSource.providers.collect { providers ->
                _state.update { it.copy(availability = providers.transit.availability) }
                center?.let { refresh(it) }
            }
        }
    }

    fun refresh(point: GeoPoint) {
        center = point
        job?.cancel()
        if (_state.value.availability == FeatureAvailability.ProviderRequired) {
            _state.update { it.copy(loading = false, stops = emptyList(), alerts = emptyList(), error = null) }
            return
        }
        _state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            val transit = providerSource.current().transit
            val stops = when (val r = transit.nearbyStops(point, NEARBY_RADIUS_METERS)) {
                is Outcome.Success -> r.value
                is Outcome.Failure -> {
                    _state.update { it.copy(loading = false, error = r.error) }
                    return@launch
                }
            }
            val withArrivals = stops.map { stop ->
                val arrivals = (transit.arrivals(stop.id) as? Outcome.Success)?.value.orEmpty()
                StopWithArrivals(stop, GeoMath.distanceMeters(point, stop.location), arrivals)
            }
            val alerts = (transit.serviceAlerts() as? Outcome.Success)?.value.orEmpty()
            _state.update { it.copy(loading = false, stops = withArrivals, alerts = alerts) }
        }
    }

    fun enableDemoMode() {
        viewModelScope.launch { settingsRepository.update { it.copy(demoMode = true) } }
    }

    private companion object {
        const val NEARBY_RADIUS_METERS = 1_000
    }
}
