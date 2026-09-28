package com.alex.rusmap.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LabelLanguage
import com.alex.rusmap.core.domain.model.MapStyleChoice
import com.alex.rusmap.core.domain.model.ProviderEndpoints
import com.alex.rusmap.core.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Settings in Preferences DataStore. Unknown/corrupt values fall back to defaults. */
class DataStoreSettingsRepository(private val store: DataStore<Preferences>) : SettingsRepository {

    private object Keys {
        val theme = stringPreferencesKey("theme")
        val units = stringPreferencesKey("units")
        val coordinateFormat = stringPreferencesKey("coordinate_format")
        val mapStyle = stringPreferencesKey("map_style")
        val labelLanguage = stringPreferencesKey("label_language")
        val buildings3d = booleanPreferencesKey("buildings_3d")
        val centerCoordinates = booleanPreferencesKey("center_coordinates")
        val demoMode = booleanPreferencesKey("demo_mode")
        val saveSearchHistory = booleanPreferencesKey("save_search_history")
        val saveRouteHistory = booleanPreferencesKey("save_route_history")
        val voiceGuidance = booleanPreferencesKey("voice_guidance")
        val poiSource = stringPreferencesKey("poi_source")
        val styleBaseUrl = stringPreferencesKey("endpoint_style")
        val nominatimUrl = stringPreferencesKey("endpoint_nominatim")
        val osrmCarUrl = stringPreferencesKey("endpoint_osrm_car")
        val osrmBikeUrl = stringPreferencesKey("endpoint_osrm_bike")
        val osrmFootUrl = stringPreferencesKey("endpoint_osrm_foot")
        val overpassUrl = stringPreferencesKey("endpoint_overpass")
        val autocompleteUrl = stringPreferencesKey("endpoint_autocomplete")
        val mapCacheSizeMb = intPreferencesKey("map_cache_mb")
        val onboardingCompleted = booleanPreferencesKey("onboarding_completed")
        val trafficSignals = booleanPreferencesKey("traffic_signals")
        val signalDailyLimit = intPreferencesKey("signal_daily_limit")
        val cameraLat = doublePreferencesKey("camera_lat")
        val cameraLon = doublePreferencesKey("camera_lon")
        val cameraZoom = doublePreferencesKey("camera_zoom")
        val cameraBearing = doublePreferencesKey("camera_bearing")
        val cameraTilt = doublePreferencesKey("camera_tilt")
    }

    private val safeData: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    override val settings: Flow<AppSettings> = safeData.map { it.toSettings() }.distinctUntilChanged()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.edit { prefs ->
            val updated = transform(prefs.toSettings())
            prefs[Keys.theme] = updated.themeMode.name
            prefs[Keys.units] = updated.unitSystem.name
            prefs[Keys.coordinateFormat] = updated.coordinateFormat.name
            prefs[Keys.mapStyle] = updated.mapStyle.key
            prefs[Keys.labelLanguage] = updated.labelLanguage.key
            prefs[Keys.buildings3d] = updated.buildings3d
            prefs[Keys.centerCoordinates] = updated.showCenterCoordinates
            prefs[Keys.demoMode] = updated.demoMode
            prefs[Keys.saveSearchHistory] = updated.saveSearchHistory
            prefs[Keys.saveRouteHistory] = updated.saveRouteHistory
            prefs[Keys.voiceGuidance] = updated.voiceGuidance
            prefs[Keys.poiSource] = updated.poiSource.name
            prefs[Keys.styleBaseUrl] = updated.endpoints.styleBaseUrl
            prefs[Keys.nominatimUrl] = updated.endpoints.nominatimUrl
            prefs[Keys.osrmCarUrl] = updated.endpoints.osrmCarUrl
            prefs[Keys.osrmBikeUrl] = updated.endpoints.osrmBikeUrl
            prefs[Keys.osrmFootUrl] = updated.endpoints.osrmFootUrl
            prefs[Keys.overpassUrl] = updated.endpoints.overpassUrl
            prefs[Keys.autocompleteUrl] = updated.endpoints.autocompleteUrl
            prefs[Keys.mapCacheSizeMb] = updated.mapCacheSizeMb
            prefs[Keys.onboardingCompleted] = updated.onboardingCompleted
            prefs[Keys.trafficSignals] = updated.trafficSignals
            prefs[Keys.signalDailyLimit] = updated.signalDailyLimit
        }
    }

    override suspend fun lastCamera(): CameraPosition? {
        val prefs = safeData.first()
        val lat = prefs[Keys.cameraLat] ?: return null
        val lon = prefs[Keys.cameraLon] ?: return null
        if (!GeoPoint.isValid(lat, lon)) return null
        return CameraPosition(
            target = GeoPoint(lat, lon),
            zoom = prefs[Keys.cameraZoom] ?: CameraPosition.DEFAULT.zoom,
            bearing = prefs[Keys.cameraBearing] ?: 0.0,
            tilt = prefs[Keys.cameraTilt] ?: 0.0,
        ).sanitized()
    }

    override suspend fun saveCamera(position: CameraPosition) {
        val p = position.sanitized()
        store.edit { prefs ->
            prefs[Keys.cameraLat] = p.target.latitude
            prefs[Keys.cameraLon] = p.target.longitude
            prefs[Keys.cameraZoom] = p.zoom
            prefs[Keys.cameraBearing] = p.bearing
            prefs[Keys.cameraTilt] = p.tilt
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        val e = ProviderEndpoints.DEFAULT
        return AppSettings(
            themeMode = enumOr(this[Keys.theme], d.themeMode),
            unitSystem = enumOr(this[Keys.units], d.unitSystem),
            coordinateFormat = enumOr(this[Keys.coordinateFormat], d.coordinateFormat),
            mapStyle = MapStyleChoice.fromKey(this[Keys.mapStyle]),
            labelLanguage = LabelLanguage.fromKey(this[Keys.labelLanguage]),
            buildings3d = this[Keys.buildings3d] ?: d.buildings3d,
            showCenterCoordinates = this[Keys.centerCoordinates] ?: d.showCenterCoordinates,
            demoMode = this[Keys.demoMode] ?: d.demoMode,
            saveSearchHistory = this[Keys.saveSearchHistory] ?: d.saveSearchHistory,
            saveRouteHistory = this[Keys.saveRouteHistory] ?: d.saveRouteHistory,
            voiceGuidance = this[Keys.voiceGuidance] ?: d.voiceGuidance,
            poiSource = enumOr(this[Keys.poiSource], d.poiSource),
            endpoints = ProviderEndpoints(
                styleBaseUrl = this[Keys.styleBaseUrl] ?: e.styleBaseUrl,
                nominatimUrl = this[Keys.nominatimUrl] ?: e.nominatimUrl,
                osrmCarUrl = this[Keys.osrmCarUrl] ?: e.osrmCarUrl,
                osrmBikeUrl = this[Keys.osrmBikeUrl] ?: e.osrmBikeUrl,
                osrmFootUrl = this[Keys.osrmFootUrl] ?: e.osrmFootUrl,
                overpassUrl = this[Keys.overpassUrl] ?: e.overpassUrl,
                autocompleteUrl = this[Keys.autocompleteUrl] ?: e.autocompleteUrl,
            ),
            mapCacheSizeMb = (this[Keys.mapCacheSizeMb] ?: d.mapCacheSizeMb)
                .takeIf { it in AppSettings.MAP_CACHE_CHOICES_MB } ?: AppSettings.DEFAULT_MAP_CACHE_MB,
            onboardingCompleted = this[Keys.onboardingCompleted] ?: d.onboardingCompleted,
            trafficSignals = this[Keys.trafficSignals] ?: d.trafficSignals,
            signalDailyLimit = (this[Keys.signalDailyLimit] ?: d.signalDailyLimit)
                .takeIf { it in AppSettings.SIGNAL_DAILY_LIMIT_CHOICES } ?: AppSettings.DEFAULT_SIGNAL_DAILY_LIMIT,
        )
    }

    private inline fun <reified T : Enum<T>> enumOr(value: String?, default: T): T =
        value?.let { v -> enumValues<T>().firstOrNull { it.name == v } } ?: default
}
