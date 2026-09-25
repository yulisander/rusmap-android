package com.alex.rusmap.core.data.nominatim

import com.alex.rusmap.core.data.ProviderCatalog
import com.alex.rusmap.core.data.osm.OsmTagLabels
import com.alex.rusmap.core.domain.model.Address
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.OsmRef
import com.alex.rusmap.core.domain.model.OsmType
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PlaceContact
import com.alex.rusmap.core.domain.model.PlaceNames
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
internal data class NominatimPlaceDto(
    @SerialName("place_id") val placeId: Long? = null,
    @SerialName("osm_type") val osmType: String? = null,
    @SerialName("osm_id") val osmId: Long? = null,
    val lat: String? = null,
    val lon: String? = null,
    val category: String? = null,
    val type: String? = null,
    val name: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    val address: Map<String, String>? = null,
    val extratags: Map<String, String>? = null,
    val namedetails: Map<String, String>? = null,
    val boundingbox: List<String>? = null,
)

/** Parses Nominatim `format=jsonv2` answers into domain [Place]s; malformed entries are skipped. */
object NominatimParser {
    internal val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = false
    }

    fun parseSearch(body: String): List<Place> {
        val root = json.parseToJsonElement(body)
        val array = root as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            runCatching { json.decodeFromJsonElement<NominatimPlaceDto>(element) }.getOrNull()?.toPlace()
        }
    }

    /** Returns null for `{"error": "Unable to geocode"}`. */
    fun parseReverse(body: String): Place? {
        val obj = json.parseToJsonElement(body).jsonObject
        if (obj.containsKey("error")) return null
        return runCatching { json.decodeFromJsonElement<NominatimPlaceDto>(JsonObject(obj)) }.getOrNull()?.toPlace()
    }

    private fun NominatimPlaceDto.toPlace(): Place? {
        val latitude = lat?.toDoubleOrNull() ?: return null
        val longitude = lon?.toDoubleOrNull() ?: return null
        if (!GeoPoint.isValid(latitude, longitude)) return null
        val details = namedetails.orEmpty()
        val tags = extratags.orEmpty()
        val names = PlaceNames(
            local = details["name"].clean() ?: name.clean(),
            russian = details["name:ru"].clean(),
            english = details["name:en"].clean(),
            korean = details["name:ko"].clean(),
            latin = details["name:ko-Latn"].clean() ?: details["name:ko_rm"].clean(),
        )
        val osmRef = OsmType.parse(osmType)?.let { t -> osmId?.let { OsmRef(t, it) } }
        return Place(
            id = osmRef?.key ?: "nominatim:${placeId ?: "$latitude,$longitude"}",
            names = names,
            location = GeoPoint(latitude, longitude),
            typeLabel = OsmTagLabels.label(category, type, tags),
            rawCategory = category,
            rawType = type,
            category = OsmTagLabels.category(category, type),
            address = address?.toAddress(displayName, names.primary),
            contact = PlaceContact(
                phone = OsmTagLabels.safePhone(tags["phone"] ?: tags["contact:phone"]),
                website = OsmTagLabels.safeWebUrl(tags["website"] ?: tags["contact:website"] ?: tags["url"]),
                email = (tags["email"] ?: tags["contact:email"])?.trim()?.takeIf { EMAIL.matches(it) },
            ),
            openingHours = tags["opening_hours"].clean()?.take(300),
            wheelchair = tags["wheelchair"].clean(),
            cuisine = tags["cuisine"].clean(),
            osmRef = osmRef,
            boundingBox = boundingbox?.toBox(),
            providerId = ProviderCatalog.NOMINATIM.id,
        )
    }

    private val EMAIL = Regex("""^[^@\s]{1,64}@[^@\s]{1,255}\.[^@\s]{2,}$""")

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    private fun Map<String, String>.toAddress(displayName: String?, placeName: String?): Address {
        val formatted = displayName?.let { full ->
            val parts = full.split(", ").map { it.trim() }.filter { it.isNotEmpty() }
            // Drop the leading place name: the card shows it separately.
            (if (placeName != null && parts.firstOrNull() == placeName) parts.drop(1) else parts).joinToString(", ")
        }?.takeIf { it.isNotEmpty() }
        return Address(
            houseNumber = this["house_number"],
            road = this["road"] ?: this["pedestrian"] ?: this["footway"],
            neighbourhood = this["quarter"] ?: this["neighbourhood"],
            district = this["borough"] ?: this["city_district"] ?: this["suburb"],
            city = this["city"] ?: this["town"] ?: this["village"] ?: this["county"],
            region = this["state"] ?: this["province"],
            postcode = this["postcode"],
            country = this["country"],
            countryCode = this["country_code"],
            formatted = formatted,
        )
    }

    /** Nominatim order: [south, north, west, east]. */
    private fun List<String>.toBox(): BoundingBox? {
        if (size != 4) return null
        val v = map { it.toDoubleOrNull() ?: return null }
        return runCatching { BoundingBox(south = v[0], west = v[2], north = v[1], east = v[3]) }.getOrNull()
    }
}
