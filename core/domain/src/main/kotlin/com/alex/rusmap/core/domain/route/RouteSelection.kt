package com.alex.rusmap.core.domain.route

import com.alex.rusmap.core.domain.model.Route

/** Ordering and labelling of alternative routes. */
object RouteSelection {
    enum class Badge { FASTEST, SHORTEST }

    /** Sorts by duration (fastest first) and removes near-duplicates (same length and time within 1%). */
    fun normalize(routes: List<Route>): List<Route> {
        val sorted = routes.filter { it.geometry.size >= 2 }.sortedBy { it.durationSeconds }
        val result = mutableListOf<Route>()
        for (route in sorted) {
            val duplicate = result.any { kept ->
                kotlin.math.abs(kept.distanceMeters - route.distanceMeters) <= kept.distanceMeters * 0.01 &&
                    kotlin.math.abs(kept.durationSeconds - route.durationSeconds) <= kept.durationSeconds * 0.01
            }
            if (!duplicate) result += route
        }
        return result
    }

    fun badges(routes: List<Route>, route: Route): Set<Badge> {
        if (routes.size < 2) return emptySet()
        val badges = mutableSetOf<Badge>()
        if (route.durationSeconds <= routes.minOf { it.durationSeconds }) badges += Badge.FASTEST
        if (route.distanceMeters <= routes.minOf { it.distanceMeters }) badges += Badge.SHORTEST
        return badges
    }
}
