package com.alex.rusmap.core.domain.usecase

import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.provider.PoiProvider

/**
 * Category search around one point — the user's position, else the centre of the map — within [RADIUS_METERS].
 *
 * The provider is asked for places around the point, but only places at most [RADIUS_METERS] from it (great-circle,
 * Haversine distance) are kept, whatever it answers: a query by a box also returns places in the box's corners, up to
 * 2,8 km away. They are listed nearest first.
 */
class NearbySearchUseCase(private val provider: () -> PoiProvider) {

    suspend operator fun invoke(category: PoiCategory, center: GeoPoint): Outcome<List<Place>> =
        when (val result = provider().nearby(category, center, RADIUS_METERS)) {
            is Outcome.Success -> Outcome.Success(withinRadius(result.value, center), result.origin)
            is Outcome.Failure -> result
        }

    companion object {
        /** Quick category buttons look for places within 2 km. */
        const val RADIUS_METERS = 2_000.0

        /** Distances are compared to the millimetre: a place exactly [RADIUS_METERS] away is in. */
        private const val TOLERANCE_METERS = 0.001

        /** The distinct places of [places] at most [radiusMeters] from [center], nearest first. */
        fun withinRadius(places: List<Place>, center: GeoPoint, radiusMeters: Double = RADIUS_METERS): List<Place> =
            places.distinctBy { it.id }
                .map { it to GeoMath.distanceMeters(center, it.location) }
                .filter { (_, meters) -> meters <= radiusMeters + TOLERANCE_METERS }
                .sortedBy { (_, meters) -> meters }
                .map { (place, _) -> place }
    }
}
