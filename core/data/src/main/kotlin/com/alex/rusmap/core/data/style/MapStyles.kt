package com.alex.rusmap.core.data.style

import com.alex.rusmap.core.domain.model.MapStyleChoice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Style URLs of the configured provider (OpenFreeMap by default). */
object MapStyles {
    /** The concrete style for a choice; AUTO follows the UI theme. */
    fun resolve(choice: MapStyleChoice, darkTheme: Boolean): MapStyleChoice = when (choice) {
        MapStyleChoice.AUTO -> if (darkTheme) MapStyleChoice.DARK else MapStyleChoice.LIBERTY
        else -> choice
    }

    fun styleUrl(baseUrl: String, choice: MapStyleChoice): String {
        require(choice != MapStyleChoice.AUTO) { "resolve AUTO first" }
        val base = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        return base + choice.key
    }

    fun isDark(choice: MapStyleChoice): Boolean = choice == MapStyleChoice.DARK || choice == MapStyleChoice.FIORD

    /**
     * The RusMap colours for a choice: [MapStyleChoice.AUTO] (the default) paints the provider's style with the day or
     * night palette; a provider style chosen by name keeps its authors' colours (only its borders change, see [borders]).
     */
    fun palette(choice: MapStyleChoice, darkTheme: Boolean): MapPalette? = when (choice) {
        MapStyleChoice.AUTO -> if (darkTheme) MapPalette.NIGHT else MapPalette.DAY
        else -> null
    }

    /**
     * The border colours for a choice, so that countries are told apart in every style: those of the palette, and for a
     * provider style chosen by name the day or the night ones by how dark the style itself is.
     */
    fun borders(choice: MapStyleChoice, darkTheme: Boolean): BoundaryColors =
        (palette(choice, darkTheme) ?: if (isDark(resolve(choice, darkTheme))) MapPalette.NIGHT else MapPalette.DAY).boundaries
}

/** Facts about a style needed by the map layer (3D buildings support). */
data class StyleFacts(
    val hasExtrusionLayer: Boolean,
    /** Id of an OpenMapTiles-schema vector source that carries the `building` layer, if any. */
    val openMapTilesSourceId: String?,
    val firstSymbolLayerId: String?,
)

object StyleInspector {
    private val json = Json { ignoreUnknownKeys = true }

    fun inspect(styleJson: String): StyleFacts {
        val root = json.parseToJsonElement(styleJson).jsonObject
        val layers = root["layers"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
        val sources = root["sources"] as? JsonObject
        val buildingSource = layers
            .firstOrNull { it["source-layer"]?.jsonPrimitive?.contentOrNull == "building" }
            ?.get("source")?.jsonPrimitive?.contentOrNull
        val firstVectorSource = sources?.entries
            ?.firstOrNull { (_, value) -> (value as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull == "vector" }
            ?.key
        return StyleFacts(
            hasExtrusionLayer = layers.any { it["type"]?.jsonPrimitive?.contentOrNull == "fill-extrusion" },
            openMapTilesSourceId = buildingSource ?: firstVectorSource,
            firstSymbolLayerId = layers.firstOrNull { it["type"]?.jsonPrimitive?.contentOrNull == "symbol" }
                ?.get("id")?.jsonPrimitive?.contentOrNull,
        )
    }

    /**
     * The topmost layer of the base map that is not a label ([layers]: id and type, bottom to top; the app's own
     * `rusmap-…` layers do not count). Roads, bridges, buildings and borders lie at or below it, only labels above:
     * symbols that belong on the ground go right above it. (The first label layer is no such place: OpenFreeMap Dark has
     * its first label under all roads, Liberty its one-way arrows under the bridges.)
     */
    fun groundTop(layers: List<Pair<String, String>>): String? =
        layers.lastOrNull { (id, type) -> type != "symbol" && !id.startsWith(APP_LAYER_PREFIX) }?.first

    /** Prefix of the layers RusMap adds to a style. */
    const val APP_LAYER_PREFIX = "rusmap-"
}

/**
 * A small self-contained style used when no basemap can be loaded (offline on first start, provider
 * outage). It honestly shows only a coordinate grid; the app draws saved places and routes on top.
 */
object OfflineFallbackStyle {
    const val GRATICULE_MAJOR_SOURCE = "rusmap-graticule-major"
    const val GRATICULE_MINOR_SOURCE = "rusmap-graticule-minor"

    fun json(dark: Boolean): String {
        val background = if (dark) "#1E2428" else "#E8EEF0"
        val major = if (dark) "#4A5C63" else "#9FB3B8"
        val minor = if (dark) "#33434A" else "#C7D4D8"
        val style = buildJsonObject {
            put("version", 8)
            put("name", "RusMap offline fallback")
            putJsonObject("sources") {
                put(GRATICULE_MAJOR_SOURCE, geoJsonSource(graticule(stepDegrees = 10)))
                put(GRATICULE_MINOR_SOURCE, geoJsonSource(graticule(stepDegrees = 1)))
            }
            putJsonArray("layers") {
                add(buildJsonObject {
                    put("id", "background")
                    put("type", "background")
                    putJsonObject("paint") { put("background-color", background) }
                })
                add(lineLayer("graticule-minor", GRATICULE_MINOR_SOURCE, minor, width = 0.5, minZoom = 5.0))
                add(lineLayer("graticule-major", GRATICULE_MAJOR_SOURCE, major, width = 1.0, minZoom = 0.0))
            }
        }
        return style.toString()
    }

    private fun lineLayer(id: String, source: String, color: String, width: Double, minZoom: Double) = buildJsonObject {
        put("id", id)
        put("type", "line")
        put("source", source)
        put("minzoom", minZoom)
        putJsonObject("paint") {
            put("line-color", color)
            put("line-width", width)
        }
    }

    private fun geoJsonSource(data: JsonElement) = buildJsonObject {
        put("type", "geojson")
        put("data", data)
    }

    /** Meridians and parallels are straight in Web Mercator, so two points per line suffice. */
    internal fun graticule(stepDegrees: Int): JsonObject = buildJsonObject {
        put("type", "FeatureCollection")
        putJsonArray("features") {
            for (lon in -180..180 step stepDegrees) add(line(listOf(lon.toDouble() to -85.0, lon.toDouble() to 85.0)))
            for (lat in -80..80 step stepDegrees) add(line(listOf(-180.0 to lat.toDouble(), 180.0 to lat.toDouble())))
        }
    }

    private fun line(points: List<Pair<Double, Double>>) = buildJsonObject {
        put("type", "Feature")
        putJsonObject("properties") {}
        putJsonObject("geometry") {
            put("type", "LineString")
            put("coordinates", buildJsonArray {
                points.forEach { (lon, lat) -> add(JsonArray(listOf(JsonPrimitive(lon), JsonPrimitive(lat)))) }
            })
        }
    }
}
