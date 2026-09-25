package com.alex.rusmap.core.domain.error

/**
 * Structured, provider-agnostic error model. UI maps each case to a Russian message; adapters never
 * leak raw exception text to users.
 */
sealed interface AppError {
    /** Device has no usable network (or the host could not be reached). */
    data object Network : AppError

    /** The request took longer than the configured timeout. */
    data object Timeout : AppError

    /**
     * The provider (HTTP 429) or our own client-side limiter refused the request.
     * [retryAfterSeconds] is known when the server sent `Retry-After` or the limiter computed it.
     */
    data class RateLimited(val retryAfterSeconds: Long?) : AppError

    /** Unexpected HTTP status from the provider. */
    data class Http(val code: Int) : AppError

    /** The routing provider could not connect the points. */
    data object NoRoute : AppError

    /** A point is too far from the provider's road network. */
    data object PointNotRoutable : AppError

    /** Input rejected before or by the provider (e.g. malformed coordinates, too many waypoints). */
    data class InvalidInput(val reason: String) : AppError

    /** The feature needs a licensed/live data provider that is not configured. */
    data class ProviderRequired(val feature: String) : AppError

    /** The provider answered with data we could not understand. */
    data object Parse : AppError

    /** Anything else; [detail] is for diagnostics only and must not contain user location. */
    data class Unexpected(val detail: String?) : AppError
}

/** Thrown inside adapters to short-circuit into an [AppError]; converted by [outcomeOf]. */
class AppErrorException(val error: AppError) : RuntimeException(error.toString())
