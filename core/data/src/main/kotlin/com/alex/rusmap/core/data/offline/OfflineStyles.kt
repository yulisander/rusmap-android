package com.alex.rusmap.core.data.offline

import com.alex.rusmap.core.domain.offline.OfflinePackage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Map styles for a user-supplied MBTiles package, read by MapLibre through its `mbtiles://` file source:
 * - raster packages get a single raster layer;
 * - OpenMapTiles vector packages reuse the regular (localised) style with its tile source pointed at the file, so the
 *   map looks as usual; without that style (never loaded online) a minimal built-in style without labels is used —
 *   label fonts come from the network and may be missing offline.
 */
object OfflineStyles {
    const val SOURCE_ID = "rusmap-offline"
    private val json = Json { ignoreUnknownKeys = true }

    /** `mbtiles:///absolute/path` (MapLibre accepts absolute paths only). */
    fun mbtilesUrl(absolutePath: String): String {
        require(absolutePath.startsWith("/")) { "absolute path required" }
        return "mbtiles://$absolutePath"
    }

    fun raster(pkg: OfflinePackage, absolutePath: String, dark: Boolean): String = buildJsonObject {
        put("version", 8)
        put("name", pkg.name)
        putJsonObject("sources") {
            putJsonObject(SOURCE_ID) {
                put("type", "raster")
                put("url", mbtilesUrl(absolutePath))
                put("tileSize", 256)
            }
        }
        putJsonArray("layers") {
            add(background(dark))
            add(
                buildJsonObject {
                    put("id", "offline-raster")
                    put("type", "raster")
                    put("source", SOURCE_ID)
                },
            )
        }
    }.toString()

    /**
     * Points the OpenMapTiles source of an existing (already localised) style at the package, keeping every layer.
     * Returns null when the style has no such source.
     */
    fun vectorFromStyle(styleJson: String, openMapTilesSourceId: String, absolutePath: String): String? {
        val root = runCatching { json.parseToJsonElement(styleJson) }.getOrNull() as? JsonObject ?: return null
        val sources = root["sources"] as? JsonObject ?: return null
        if (sources[openMapTilesSourceId] !is JsonObject) return null
        val replaced = JsonObject(sources + (openMapTilesSourceId to vectorSource(absolutePath)))
        return JsonObject(root + ("sources" to replaced)).toString()
    }

    /** Minimal OpenMapTiles style (water, land use, parks, buildings, roads, borders) without labels. */
    fun vectorMinimal(pkg: OfflinePackage, absolutePath: String, dark: Boolean): String {
        val c = if (dark) DARK else LIGHT
        return buildJsonObject {
            put("version", 8)
            put("name", pkg.name)
            putJsonObject("sources") { put(SOURCE_ID, vectorSource(absolutePath)) }
            putJsonArray("layers") {
                add(background(dark))
                add(fill("landcover-wood", "landcover", c.getValue("wood"), filterIn("class", "wood", "forest")))
                add(fill("landcover-grass", "landcover", c.getValue("grass"), filterIn("class", "grass", "farmland", "wetland")))
                add(fill("landuse-residential", "landuse", c.getValue("residential"), filterIn("class", "residential", "suburb", "neighbourhood")))
                add(fill("park", "park", c.getValue("park"), null))
                add(fill("water", "water", c.getValue("water"), null))
                add(line("waterway", "waterway", c.getValue("water"), 1.0, null))
                add(fill("building", "building", c.getValue("building"), null, minZoom = 13))
                add(line("road-minor", "transportation", c.getValue("minor"), 1.2, filterIn("class", "minor", "service", "track", "path")))
                add(line("road-major", "transportation", c.getValue("major"), 2.4, filterIn("class", "primary", "secondary", "tertiary", "trunk")))
                add(line("road-motorway", "transportation", c.getValue("motorway"), 3.2, filterIn("class", "motorway")))
                add(line("rail", "transportation", c.getValue("rail"), 1.0, filterIn("class", "rail", "transit")))
                add(line("boundary", "boundary", c.getValue("boundary"), 1.0, buildJsonArray { add("<="); add(buildJsonArray { add("get"); add("admin_level") }); add(4) }))
            }
        }.toString()
    }

    private fun vectorSource(absolutePath: String) = buildJsonObject {
        put("type", "vector")
        put("url", mbtilesUrl(absolutePath))
    }

    private fun background(dark: Boolean) = buildJsonObject {
        put("id", "background")
        put("type", "background")
        putJsonObject("paint") { put("background-color", if (dark) "#1d2126" else "#f2efe9") }
    }

    private fun fill(id: String, sourceLayer: String, color: String, filter: JsonElement?, minZoom: Int? = null) = buildJsonObject {
        put("id", id)
        put("type", "fill")
        put("source", SOURCE_ID)
        put("source-layer", sourceLayer)
        minZoom?.let { put("minzoom", it) }
        filter?.let { put("filter", it) }
        putJsonObject("paint") { put("fill-color", color) }
    }

    private fun line(id: String, sourceLayer: String, color: String, width: Double, filter: JsonElement?) = buildJsonObject {
        put("id", id)
        put("type", "line")
        put("source", SOURCE_ID)
        put("source-layer", sourceLayer)
        filter?.let { put("filter", it) }
        putJsonObject("layout") {
            put("line-cap", "round")
            put("line-join", "round")
        }
        putJsonObject("paint") {
            put("line-color", color)
            // Thin at city scale, wider when zoomed in.
            put(
                "line-width",
                buildJsonArray {
                    add("interpolate"); add(buildJsonArray { add("exponential"); add(1.5) }); add(buildJsonArray { add("zoom") })
                    add(8); add(width * 0.4)
                    add(14); add(width * 2)
                    add(18); add(width * 8)
                },
            )
        }
    }

    private fun filterIn(key: String, vararg values: String): JsonArray = buildJsonArray {
        add("match")
        add(buildJsonArray { add("get"); add(key) })
        add(buildJsonArray { values.forEach { add(it) } })
        add(true)
        add(false)
    }


    private val LIGHT = mapOf(
        "wood" to "#cfe3c3", "grass" to "#dcebd2", "residential" to "#ece7e1", "park" to "#cfe8c4", "water" to "#a8cff0",
        "building" to "#dcd6cf", "minor" to "#ffffff", "major" to "#fde5a3", "motorway" to "#f5b971", "rail" to "#b9b9b9", "boundary" to "#9e8fb5",
    )
    private val DARK = mapOf(
        "wood" to "#23302a", "grass" to "#26302a", "residential" to "#262a30", "park" to "#243329", "water" to "#1f3446",
        "building" to "#30343b", "minor" to "#3a3f47", "major" to "#5a5140", "motorway" to "#6d5738", "rail" to "#4a4a4a", "boundary" to "#6e6388",
    )
}
