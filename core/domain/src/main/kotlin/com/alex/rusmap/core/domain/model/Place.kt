package com.alex.rusmap.core.domain.model

/**
 * All names known for a place. Korean (or other local) names are preserved exactly as the provider
 * returned them; Russian/Latin alternatives are shown alongside when available.
 */
data class PlaceNames(
    /** Name in the local language (OSM `name`), e.g. «서울역». */
    val local: String? = null,
    /** Russian name (`name:ru`). */
    val russian: String? = null,
    /** English name (`name:en`). */
    val english: String? = null,
    /** Korean name when tagged separately (`name:ko`). */
    val korean: String? = null,
    /** Romanised name (`name:ko-Latn` or `name:latin`). */
    val latin: String? = null,
) {
    /** Primary label for a Russian-speaking user: Russian → local → English → Latin. */
    val primary: String?
        get() = russian.nonBlank() ?: local.nonBlank() ?: english.nonBlank() ?: latin.nonBlank() ?: korean.nonBlank()

    /** Distinct alternative names (excluding [primary]), e.g. the original Korean name under a Russian one. */
    val alternatives: List<String>
        get() {
            val main = primary
            return listOfNotNull(local, korean, russian, latin, english)
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != main }
                .distinct()
        }

    val isEmpty: Boolean get() = primary == null

    private fun String?.nonBlank(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}

data class Address(
    val houseNumber: String? = null,
    val road: String? = null,
    val neighbourhood: String? = null,
    val district: String? = null,
    val city: String? = null,
    val region: String? = null,
    val postcode: String? = null,
    val country: String? = null,
    val countryCode: String? = null,
    /** Provider-formatted single line (already localised by the provider when possible). */
    val formatted: String? = null,
) {
    /** Short one-line representation without the country. */
    fun shortLine(): String? {
        val street = listOfNotNull(road, houseNumber).joinToString(", ").ifBlank { null }
        val parts = listOfNotNull(street, district ?: neighbourhood, city).distinct()
        return parts.joinToString(", ").ifBlank { null } ?: formatted
    }
}

data class PlaceContact(
    val phone: String? = null,
    val website: String? = null,
    val email: String? = null,
) {
    val isEmpty: Boolean get() = phone == null && website == null && email == null
}

/** Reference to the original OSM object, used for «исправить на карте»-style links and dedup. */
data class OsmRef(val type: OsmType, val id: Long) {
    val key: String get() = "osm:${type.letter}$id"
    val browseUrl: String get() = "https://www.openstreetmap.org/${type.urlSegment}/$id"
}

enum class OsmType(val letter: Char, val urlSegment: String) {
    NODE('N', "node"), WAY('W', "way"), RELATION('R', "relation");

    companion object {
        fun parse(value: String?): OsmType? = when (value?.lowercase()) {
            "node", "n" -> NODE
            "way", "w" -> WAY
            "relation", "r" -> RELATION
            else -> null
        }
    }
}

data class Place(
    /** Stable identifier: `osm:N123` for OSM objects, `pin:lat,lon` for dropped pins, `fav:<id>` for favourites. */
    val id: String,
    val names: PlaceNames,
    val location: GeoPoint,
    /** Russian human-readable type, e.g. «Кафе», «Станция метро». */
    val typeLabel: String? = null,
    /** Raw provider classification, e.g. `amenity` / `cafe`. */
    val rawCategory: String? = null,
    val rawType: String? = null,
    val category: PoiCategory? = null,
    val address: Address? = null,
    val contact: PlaceContact = PlaceContact(),
    val openingHours: String? = null,
    val wheelchair: String? = null,
    val cuisine: String? = null,
    val osmRef: OsmRef? = null,
    val boundingBox: BoundingBox? = null,
    /** Provider id (see ProviderInfo.id) for attribution. */
    val providerId: String? = null,
) {
    /** Title that is never blank: falls back to the address or the coordinates. */
    fun title(fallback: String): String = names.primary ?: address?.shortLine() ?: fallback

    companion object {
        fun droppedPin(point: GeoPoint): Place = Place(
            id = "pin:%.6f,%.6f".format(java.util.Locale.ROOT, point.latitude, point.longitude),
            names = PlaceNames(),
            location = point,
        )
    }
}
