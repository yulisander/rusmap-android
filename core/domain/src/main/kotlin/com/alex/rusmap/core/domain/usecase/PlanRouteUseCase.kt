package com.alex.rusmap.core.domain.usecase

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteRequest
import com.alex.rusmap.core.domain.provider.RouteProvider
import com.alex.rusmap.core.domain.route.RouteSelection

/**
 * Validates a route request against the provider's declared capabilities before any network call,
 * so unsupported options are never silently dropped or faked.
 */
class PlanRouteUseCase(private val provider: () -> RouteProvider) {

    suspend operator fun invoke(request: RouteRequest): Outcome<List<Route>> {
        val routeProvider = provider()
        val caps = routeProvider.capabilities(request.mode)
        if (!caps.supported) {
            return Outcome.Failure(AppError.ProviderRequired(caps.limitationNote ?: request.mode.name))
        }
        if (request.via.size > caps.maxViaPoints) {
            return Outcome.Failure(AppError.InvalidInput("Максимум промежуточных точек: ${caps.maxViaPoints}"))
        }
        val unsupported = request.options.avoid - caps.supportedAvoidances
        if (unsupported.isNotEmpty()) {
            return Outcome.Failure(AppError.InvalidInput("Поставщик не поддерживает выбранные ограничения"))
        }
        val points = request.allWaypoints.map { it.point }
        if (points.zipWithNext().any { (a, b) -> GeoMath.distanceMeters(a, b) < MIN_LEG_METERS }) {
            return Outcome.Failure(AppError.InvalidInput("Точки маршрута совпадают"))
        }
        val effective = if (request.via.isNotEmpty() || !caps.supportsAlternatives) {
            request.copy(options = request.options.copy(alternatives = false))
        } else {
            request
        }
        return when (val result = routeProvider.route(effective)) {
            is Outcome.Success -> {
                val routes = RouteSelection.normalize(result.value)
                if (routes.isEmpty()) Outcome.Failure(AppError.NoRoute) else Outcome.Success(routes, result.origin)
            }
            is Outcome.Failure -> result
        }
    }

    companion object {
        const val MIN_LEG_METERS = 5.0
    }
}
