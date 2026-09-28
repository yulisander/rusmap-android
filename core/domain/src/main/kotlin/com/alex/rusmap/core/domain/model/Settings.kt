package com.alex.rusmap.core.domain.model

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class UnitSystem { METRIC, IMPERIAL }

enum class CoordinateFormat { DECIMAL, DMS }

/** Map style choice; [AUTO] follows the app theme (light → Liberty, dark → Dark). */
enum class MapStyleChoice(val key: String) {
    AUTO("auto"), LIBERTY("liberty"), BRIGHT("bright"), POSITRON("positron"), DARK("dark"), FIORD("fiord");

    companion object {
        fun fromKey(key: String?): MapStyleChoice = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/** How map labels are rendered (see StyleLocalizer). */
enum class LabelLanguage(val key: String) {
    /** Russian name when available, plus the local (e.g. Korean) name on a second line. */
    RUSSIAN_WITH_LOCAL("ru_local"),

    /** Local names only (as mapped in OSM). */
    LOCAL("local"),

    /** Provider default: Latin transliteration plus the non-Latin name. */
    LATIN("latin");

    companion object {
        fun fromKey(key: String?): LabelLanguage = entries.firstOrNull { it.key == key } ?: RUSSIAN_WITH_LOCAL
    }
}

enum class PoiSource { NOMINATIM, OVERPASS }

/** User-overridable provider endpoints (policy: services must be switchable without an app update). */
data class ProviderEndpoints(
    val styleBaseUrl: String,
    val nominatimUrl: String,
    val osrmCarUrl: String,
    val osrmBikeUrl: String,
    val osrmFootUrl: String,
    val overpassUrl: String,
    /** Optional Photon-compatible search-as-you-type service; empty = off (the default). Never Nominatim. */
    val autocompleteUrl: String = "",
) {
    companion object {
        val DEFAULT = ProviderEndpoints(
            styleBaseUrl = "https://tiles.openfreemap.org/styles/",
            nominatimUrl = "https://nominatim.openstreetmap.org/",
            osrmCarUrl = "https://routing.openstreetmap.de/routed-car/",
            osrmBikeUrl = "https://routing.openstreetmap.de/routed-bike/",
            osrmFootUrl = "https://routing.openstreetmap.de/routed-foot/",
            overpassUrl = "https://overpass-api.de/api/",
        )
    }
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val coordinateFormat: CoordinateFormat = CoordinateFormat.DECIMAL,
    val mapStyle: MapStyleChoice = MapStyleChoice.AUTO,
    val labelLanguage: LabelLanguage = LabelLanguage.RUSSIAN_WITH_LOCAL,
    val buildings3d: Boolean = true,
    val showCenterCoordinates: Boolean = false,
    val demoMode: Boolean = false,
    val saveSearchHistory: Boolean = true,
    val saveRouteHistory: Boolean = true,
    val voiceGuidance: Boolean = true,
    val poiSource: PoiSource = PoiSource.NOMINATIM,
    val endpoints: ProviderEndpoints = ProviderEndpoints.DEFAULT,
    val mapCacheSizeMb: Int = DEFAULT_MAP_CACHE_MB,
    val onboardingCompleted: Boolean = false,
    /** Countdowns of traffic signals on the map (only with a configured live source). */
    val trafficSignals: Boolean = true,
    /** Requests a day the signal source's key allows (a T-DATA development key: 1 000; an operating account: 100 000). */
    val signalDailyLimit: Int = DEFAULT_SIGNAL_DAILY_LIMIT,
) {
    companion object {
        const val DEFAULT_MAP_CACHE_MB = 100
        val MAP_CACHE_CHOICES_MB = listOf(50, 100, 250)
        const val DEFAULT_SIGNAL_DAILY_LIMIT = 1_000
        val SIGNAL_DAILY_LIMIT_CHOICES = listOf(1_000, 100_000)
    }
}
