package com.alex.rusmap.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.data.http.EndpointValidator
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.CoordinateFormat
import com.alex.rusmap.core.domain.model.PoiSource
import com.alex.rusmap.core.domain.model.ProviderEndpoints
import com.alex.rusmap.core.domain.model.ThemeMode
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.repository.HistoryRepository
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.repository.UserDataRepository
import com.alex.rusmap.data.cache.CacheControl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class EndpointField { STYLE, NOMINATIM, OSRM_CAR, OSRM_BIKE, OSRM_FOOT, OVERPASS, AUTOCOMPLETE }

sealed interface SettingsMessage {
    data object Cleared : SettingsMessage
    data object CacheCleared : SettingsMessage
    data object CacheFailed : SettingsMessage
    data object EndpointsSaved : SettingsMessage
    data object EndpointsInvalid : SettingsMessage
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val loaded: Boolean = false,
    val endpointDraft: Map<EndpointField, String> = emptyMap(),
    val endpointErrors: Map<EndpointField, String> = emptyMap(),
    val apiCacheBytes: Long? = null,
    val message: SettingsMessage? = null,
)

/** Settings, privacy controls (history/cache clearing), provider endpoints and demo mode. */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val historyRepository: HistoryRepository,
    private val userDataRepository: UserDataRepository,
    private val cacheControl: CacheControl,
) : ViewModel() {
    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _state.update { s ->
                    s.copy(
                        settings = settings,
                        loaded = true,
                        endpointDraft = if (s.loaded) s.endpointDraft else settings.endpoints.toDraft(),
                    )
                }
            }
        }
    }

    private fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }

    fun setTheme(mode: ThemeMode) = update { it.copy(themeMode = mode) }
    fun setUnits(units: UnitSystem) = update { it.copy(unitSystem = units) }
    fun setCoordinateFormat(format: CoordinateFormat) = update { it.copy(coordinateFormat = format) }
    fun setDemoMode(enabled: Boolean) = update { it.copy(demoMode = enabled) }
    fun setVoiceGuidance(enabled: Boolean) = update { it.copy(voiceGuidance = enabled) }

    /** How many requests a day the traffic-signal key allows (only the documented T-DATA limits are accepted). */
    fun setSignalDailyLimit(limit: Int) {
        if (limit in AppSettings.SIGNAL_DAILY_LIMIT_CHOICES) update { it.copy(signalDailyLimit = limit) }
    }
    fun setSaveSearchHistory(enabled: Boolean) = update { it.copy(saveSearchHistory = enabled) }
    fun setSaveRouteHistory(enabled: Boolean) = update { it.copy(saveRouteHistory = enabled) }
    fun setPoiSource(source: PoiSource) = update { it.copy(poiSource = source) }
    fun completeOnboarding() = update { it.copy(onboardingCompleted = true) }

    fun clearSearchHistory() = launchWithMessage(SettingsMessage.Cleared) { historyRepository.clearSearchHistory() }
    fun clearRouteHistory() = launchWithMessage(SettingsMessage.Cleared) { historyRepository.clearRouteHistory() }
    fun clearAllUserData() = launchWithMessage(SettingsMessage.Cleared) { userDataRepository.clearAll() }

    fun refreshCacheSize() {
        viewModelScope.launch { _state.update { it.copy(apiCacheBytes = cacheControl.apiCacheBytes()) } }
    }

    fun clearApiCache() {
        viewModelScope.launch {
            cacheControl.clearApiCache()
            _state.update { it.copy(apiCacheBytes = cacheControl.apiCacheBytes(), message = SettingsMessage.CacheCleared) }
        }
    }

    fun clearMapCache() {
        viewModelScope.launch {
            val ok = cacheControl.clearMapCache()
            _state.update { it.copy(message = if (ok) SettingsMessage.CacheCleared else SettingsMessage.CacheFailed) }
        }
    }

    fun setMapCacheLimit(megabytes: Int) {
        if (megabytes !in AppSettings.MAP_CACHE_CHOICES_MB) return
        viewModelScope.launch {
            settingsRepository.update { it.copy(mapCacheSizeMb = megabytes) }
            cacheControl.setMapCacheLimitMb(megabytes)
        }
    }

    fun editEndpoint(field: EndpointField, value: String) {
        _state.update { it.copy(endpointDraft = it.endpointDraft + (field to value), endpointErrors = it.endpointErrors - field) }
    }

    fun saveEndpoints() {
        val draft = _state.value.endpointDraft
        val normalized = mutableMapOf<EndpointField, String>()
        val errors = mutableMapOf<EndpointField, String>()
        EndpointField.entries.forEach { field ->
            val value = draft[field].orEmpty()
            val check = if (field == EndpointField.AUTOCOMPLETE) {
                EndpointValidator.validateAutocomplete(value, draft[EndpointField.NOMINATIM].orEmpty())
            } else {
                EndpointValidator.validate(value)
            }
            when (val result = check) {
                is EndpointValidator.Result.Valid -> normalized[field] = result.normalized
                is EndpointValidator.Result.Invalid -> errors[field] = result.reason
            }
        }
        if (errors.isNotEmpty()) {
            _state.update { it.copy(endpointErrors = errors, message = SettingsMessage.EndpointsInvalid) }
            return
        }
        val endpoints = ProviderEndpoints(
            styleBaseUrl = normalized.getValue(EndpointField.STYLE),
            nominatimUrl = normalized.getValue(EndpointField.NOMINATIM),
            osrmCarUrl = normalized.getValue(EndpointField.OSRM_CAR),
            osrmBikeUrl = normalized.getValue(EndpointField.OSRM_BIKE),
            osrmFootUrl = normalized.getValue(EndpointField.OSRM_FOOT),
            overpassUrl = normalized.getValue(EndpointField.OVERPASS),
            autocompleteUrl = normalized.getValue(EndpointField.AUTOCOMPLETE),
        )
        _state.update { it.copy(endpointDraft = endpoints.toDraft(), endpointErrors = emptyMap(), message = SettingsMessage.EndpointsSaved) }
        update { it.copy(endpoints = endpoints) }
    }

    fun resetEndpoints() {
        _state.update { it.copy(endpointDraft = ProviderEndpoints.DEFAULT.toDraft(), endpointErrors = emptyMap(), message = SettingsMessage.EndpointsSaved) }
        update { it.copy(endpoints = ProviderEndpoints.DEFAULT) }
    }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    private fun launchWithMessage(message: SettingsMessage, block: suspend () -> Unit) {
        viewModelScope.launch {
            block()
            _state.update { it.copy(message = message) }
        }
    }

    companion object {
        fun ProviderEndpoints.toDraft(): Map<EndpointField, String> = mapOf(
            EndpointField.STYLE to styleBaseUrl,
            EndpointField.NOMINATIM to nominatimUrl,
            EndpointField.OSRM_CAR to osrmCarUrl,
            EndpointField.OSRM_BIKE to osrmBikeUrl,
            EndpointField.OSRM_FOOT to osrmFootUrl,
            EndpointField.OVERPASS to overpassUrl,
            EndpointField.AUTOCOMPLETE to autocompleteUrl,
        )
    }
}
