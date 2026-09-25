package com.alex.rusmap.core.domain.usecase

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.provider.PoiProvider

/** Category search limited to a reasonably small visible area (keeps public providers' load low). */
class NearbySearchUseCase(private val provider: () -> PoiProvider) {

    suspend operator fun invoke(category: PoiCategory, area: BoundingBox, reference: GeoPoint): Outcome<List<Place>> {
        val poi = provider()
        val diagonal = GeoMath.distanceMeters(GeoPoint(area.south, area.west), GeoPoint(area.north, area.east))
        if (diagonal > poi.maxAreaDiagonalMeters) {
            return Outcome.Failure(AppError.InvalidInput(AREA_TOO_LARGE))
        }
        return when (val result = poi.nearby(category, area)) {
            is Outcome.Success -> Outcome.Success(
                result.value
                    .distinctBy { it.id }
                    .sortedBy { GeoMath.distanceMeters(reference, it.location) },
                result.origin,
            )
            is Outcome.Failure -> result
        }
    }

    companion object {
        const val AREA_TOO_LARGE = "area-too-large"
    }
}
