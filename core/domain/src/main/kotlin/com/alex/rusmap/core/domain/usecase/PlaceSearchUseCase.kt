package com.alex.rusmap.core.domain.usecase

import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.provider.Geocoder
import com.alex.rusmap.core.domain.provider.SearchRequest
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round

/** Where the places of a [PlaceSearchResult] were looked for. */
enum class SearchScope {
    /** Only around the visible map area (see [PlaceSearchUseCase.nearbyArea]). */
    NEARBY,

    /** Anywhere; the visible area, if known, only ranks results. */
    EVERYWHERE,
}

data class PlaceSearchResult(
    val places: List<Place>,
    val scope: SearchScope,
    /** A nearby search ran first and found nothing, so these places come from elsewhere. */
    val nothingNearby: Boolean = false,
)

/**
 * Explicit (submit-only) place search, nearby first.
 *
 * A geocoder like Nominatim treats a focus area without `bounded` only as a weak ranking hint: generic words
 * («кафе», «аптека», "cafe") are then matched as place *names* anywhere on Earth, so a user in Seoul got «Кафе» in
 * Belgrade and Vladivostok. Restricted to the area, the same query finds the cafés on screen (Nominatim resolves
 * category words only inside a bounded box). So the area around the visible map is searched first and its places are
 * listed nearest first; only when it holds nothing does a second, worldwide request follow. [everywhere]
 * skips the nearby step when the user asks for it. At most two requests per explicit search, both rate-limited by
 * the provider adapter.
 */
class PlaceSearchUseCase(private val geocoder: () -> Geocoder) {

    /**
     * [reference] is where distances are shown from (the user, else the map centre): nearby places are listed from it
     * when it lies in the searched area, otherwise from the area's centre.
     */
    suspend operator fun invoke(
        query: String,
        visibleArea: BoundingBox?,
        everywhere: Boolean = false,
        reference: GeoPoint? = null,
    ): Outcome<PlaceSearchResult> {
        val provider = geocoder()
        val nearby = if (everywhere) null else visibleArea?.let(::nearbyArea)
        if (nearby != null && visibleArea != null) {
            when (val local = provider.search(SearchRequest(query, focusArea = nearby, bounded = true))) {
                is Outcome.Failure -> return local
                is Outcome.Success -> if (local.value.isNotEmpty()) {
                    val from = reference?.takeIf { it in nearby } ?: visibleArea.center
                    val places = local.value.distinctBy { it.id }.sortedBy { GeoMath.distanceMeters(from, it.location) }
                    return Outcome.Success(PlaceSearchResult(places, SearchScope.NEARBY), local.origin)
                }
            }
        }
        return when (val global = provider.search(SearchRequest(query, focusArea = visibleArea))) {
            is Outcome.Failure -> global
            is Outcome.Success -> Outcome.Success(
                PlaceSearchResult(global.value.distinctBy { it.id }, SearchScope.EVERYWHERE, nothingNearby = nearby != null),
                global.origin,
            )
        }
    }

    companion object {
        /** A zoomed-in map (a few hundred metres) still searches the neighbourhood. */
        const val MIN_NEARBY_SIDE_METERS = 3_000.0

        /** A zoomed-out map searches around its centre instead of a whole region. */
        const val MAX_NEARBY_SIDE_METERS = 50_000.0

        private const val METERS_PER_DEGREE_LATITUDE = 111_320.0

        /** The smallest nearby area around [centre] (e.g. a point handed over by another app). */
        fun nearbyArea(centre: GeoPoint): BoundingBox =
            nearbyArea(BoundingBox(centre.latitude, centre.longitude, centre.latitude, centre.longitude))

        /** Each side is rounded up to 3 km × 2^(n / [SIDE_STEPS_PER_DOUBLING]), i.e. to steps about 19 % apart. */
        const val SIDE_STEPS_PER_DOUBLING = 4

        /** The centre is snapped to 1/[CENTRE_STEPS_PER_SIDE] of a side: at most 1/16 of a side away from the visible one. */
        const val CENTRE_STEPS_PER_SIDE = 8

        /**
         * The visible area resized around its centre so that each side is within [MIN_NEARBY_SIDE_METERS]..
         * [MAX_NEARBY_SIDE_METERS], then snapped to a grid: nearby maps (a small pan or zoom) give exactly the same area,
         * so a repeated search is answered from the cache — also offline — instead of asking Nominatim again (its usage
         * policy asks clients to cache). A side only grows (by less than a step) and the visible centre stays at least
         * 7/16 of a side from every edge, so no other region is searched. Snapping an already snapped area changes nothing.
         */
        fun nearbyArea(visible: BoundingBox): BoundingBox {
            val centre = visible.center
            val height = snapSide((visible.north - visible.south) * METERS_PER_DEGREE_LATITUDE)
            val width = snapSide((visible.east - visible.west) * metersPerDegreeLongitude(centre.latitude))
            val latitude = snap(centre.latitude, height / CENTRE_STEPS_PER_SIDE / METERS_PER_DEGREE_LATITUDE)
            // The longitude grid follows the snapped latitude, so it does not shift with every pan.
            val lonMeters = metersPerDegreeLongitude(latitude)
            val longitude = snap(centre.longitude, width / CENTRE_STEPS_PER_SIDE / lonMeters)
            val halfHeight = height / 2 / METERS_PER_DEGREE_LATITUDE
            val halfWidth = width / 2 / lonMeters
            return BoundingBox(
                south = (latitude - halfHeight).coerceAtLeast(-90.0),
                west = (longitude - halfWidth).coerceAtLeast(-180.0),
                north = (latitude + halfHeight).coerceAtMost(90.0),
                east = (longitude + halfWidth).coerceAtMost(180.0),
            )
        }

        private fun snapSide(meters: Double): Double {
            if (meters <= MIN_NEARBY_SIDE_METERS) return MIN_NEARBY_SIDE_METERS
            // The tolerance keeps an already snapped side (recomputed from degrees) on its own step.
            val steps = ceil(SIDE_STEPS_PER_DOUBLING * log2(meters / MIN_NEARBY_SIDE_METERS) - 1e-6)
            return minOf(MIN_NEARBY_SIDE_METERS * 2.0.pow(steps / SIDE_STEPS_PER_DOUBLING), MAX_NEARBY_SIDE_METERS)
        }

        private fun snap(value: Double, step: Double): Double = round(value / step) * step

        private fun metersPerDegreeLongitude(latitude: Double): Double =
            METERS_PER_DEGREE_LATITUDE * cos(Math.toRadians(latitude)).coerceAtLeast(0.01)
    }
}
