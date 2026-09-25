package com.alex.rusmap.core.domain.model

/**
 * Where a piece of data came from. The UI must render [DEMO] data with an explicit «ДЕМО» badge and
 * never present it as live information.
 */
enum class DataOrigin {
    /** Fresh answer from a real provider. */
    LIVE,

    /** Previously fetched answer served from a local cache (e.g. while offline). */
    CACHED,

    /** Deterministic, fictional fixture data shown only when the user enabled demo mode. */
    DEMO,
}

/** Availability of a provider-dependent feature (transit, traffic, panoramas, indoor maps). */
sealed interface FeatureAvailability {
    /** A real provider is configured. */
    data class Live(val providerName: String) : FeatureAvailability

    /** Only fictional demo fixtures are available (demo mode is on). */
    data object DemoOnly : FeatureAvailability

    /** No lawful data source is configured: the UI must say «Требуется поставщик данных». */
    data object ProviderRequired : FeatureAvailability
}
