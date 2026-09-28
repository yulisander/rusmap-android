package com.alex.rusmap.core.data.style

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Administrative boundaries of the RusMap look, drawn from the OpenMapTiles `boundary` layer of the style's own vector
 * source. The provider's boundary layers are replaced: OpenFreeMap Dark draws country borders in `hsl(0,0%,23%)` on a
 * near-black map, Liberty in a thin grey — both hard to see. Here:
 *
 * - country borders (`admin_level` 2, on land, undisputed): a strong line over a wide halo, at every zoom (no `maxzoom`,
 *   no fading opacity);
 * - disputed country borders (`disputed` = 1 or `claimed_by`): the country colour, dashed, as the data marks them;
 * - maritime country borders (`maritime` = 1): the country colour, dotted and fainter;
 * - regions (`admin_level` 3–4) weaker and dashed, local divisions (5–6) weakest and only from zoom 9.
 *
 * Only what the tiles contain is drawn. The layers go below the first road or label layer, so they never cover roads,
 * labels or the app's route.
 */
object BoundaryLayers {
    const val PREFIX = "rusmap-boundary-"
    const val SOURCE_LAYER = "boundary"

    /** [layers] without the provider's boundary layers and with the RusMap ones in their place; unchanged without vector data. */
    fun replace(layers: List<JsonElement>, sources: JsonObject?, colors: BoundaryColors): List<JsonElement> {
        val provider = layers.filter { it.sourceLayer() == SOURCE_LAYER }
        val source = provider.firstNotNullOfOrNull { (it as? JsonObject)?.string("source") } ?: firstVectorSource(sources) ?: return layers
        val kept = layers.filterNot { it.sourceLayer() == SOURCE_LAYER }
        val below = kept.indexOfFirst { (it as? JsonObject)?.string("type") == "symbol" || it.sourceLayer() == "transportation" }
        val at = if (below >= 0) below else kept.size
        return kept.take(at) + layers(source, colors) + kept.drop(at)
    }

    /** The RusMap boundary layers, weakest first (each is drawn over the previous one). */
    fun layers(source: String, colors: BoundaryColors): List<JsonObject> = listOf(
        line(
            id = "local", source = source, filter = adminBetween(5, 6), color = colors.local, opacity = 0.8,
            width = listOf(9.0 to 0.6, 14.0 to 1.2, 18.0 to 1.6), dash = listOf(2.0, 2.0), minZoom = 9.0,
        ),
        line(
            id = "region", source = source, filter = adminBetween(3, 4), color = colors.region, opacity = 0.9,
            width = listOf(3.0 to 0.6, 8.0 to 1.2, 14.0 to 2.0, 18.0 to 2.6), dash = listOf(3.0, 2.0), minZoom = 3.0,
        ),
        line(
            id = "maritime", source = source, filter = all(level(2), eq("maritime", 1)), color = colors.country, opacity = 0.6,
            width = listOf(0.0 to 0.6, 8.0 to 1.2, 14.0 to 1.8, 18.0 to 2.2), dash = listOf(1.0, 2.0),
        ),
        line(
            id = "disputed-halo", source = source, filter = disputed(), color = colors.halo, opacity = 0.8,
            width = listOf(0.0 to 2.4, 4.0 to 3.4, 8.0 to 4.8, 14.0 to 7.0, 18.0 to 8.5), blur = 0.6,
        ),
        line(
            id = "disputed", source = source, filter = disputed(), color = colors.country, opacity = 1.0,
            width = listOf(0.0 to 0.9, 4.0 to 1.4, 8.0 to 2.2, 14.0 to 3.4, 18.0 to 4.2), dash = listOf(3.0, 2.0),
        ),
        line(
            id = "country-halo", source = source, filter = country(), color = colors.halo, opacity = 0.85,
            width = listOf(0.0 to 3.0, 4.0 to 4.2, 8.0 to 6.0, 14.0 to 8.5, 18.0 to 10.0), blur = 0.6,
        ),
        line(
            id = "country", source = source, filter = country(), color = colors.country, opacity = 1.0,
            width = listOf(0.0 to 1.0, 4.0 to 1.6, 8.0 to 2.6, 14.0 to 4.0, 18.0 to 5.0),
        ),
    )

    private fun country(): JsonArray = all(level(2), ne("maritime", 1), ne("disputed", 1), not(has("claimed_by")))

    private fun disputed(): JsonArray = all(level(2), ne("maritime", 1), any(eq("disputed", 1), has("claimed_by")))

    private fun adminBetween(from: Int, to: Int): JsonArray = all(
        buildJsonArray { add(">="); add(get("admin_level")); add(from) },
        buildJsonArray { add("<="); add(get("admin_level")); add(to) },
        ne("maritime", 1),
    )

    private fun level(value: Int) = eq("admin_level", value)

    private fun line(
        id: String,
        source: String,
        filter: JsonArray,
        color: String,
        opacity: Double,
        width: List<Pair<Double, Double>>,
        dash: List<Double>? = null,
        blur: Double? = null,
        minZoom: Double? = null,
    ): JsonObject = buildJsonObject {
        put("id", PREFIX + id)
        put("type", "line")
        put("source", source)
        put("source-layer", SOURCE_LAYER)
        minZoom?.let { put("minzoom", it) }
        put("filter", filter)
        putJsonObject("layout") {
            put("line-join", "round")
            put("line-cap", if (dash == null) "round" else "butt")
        }
        putJsonObject("paint") {
            put("line-color", color)
            put("line-opacity", opacity)
            put(
                "line-width",
                buildJsonArray {
                    add("interpolate"); add(buildJsonArray { add("linear") }); add(buildJsonArray { add("zoom") })
                    width.forEach { (zoom, px) -> add(zoom); add(px) }
                },
            )
            dash?.let { values -> putJsonArray("line-dasharray") { values.forEach { add(it) } } }
            blur?.let { put("line-blur", it) }
        }
    }

    private fun get(key: String) = buildJsonArray { add("get"); add(key) }
    private fun has(key: String) = buildJsonArray { add("has"); add(key) }
    private fun eq(key: String, value: Int) = buildJsonArray { add("=="); add(get(key)); add(value) }
    private fun ne(key: String, value: Int) = buildJsonArray { add("!="); add(get(key)); add(value) }
    private fun not(expression: JsonArray) = buildJsonArray { add("!"); add(expression) }
    private fun all(vararg parts: JsonArray) = buildJsonArray { add("all"); parts.forEach { add(it) } }
    private fun any(vararg parts: JsonArray) = buildJsonArray { add("any"); parts.forEach { add(it) } }

    private fun JsonElement.sourceLayer(): String? = (this as? JsonObject)?.string("source-layer")

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun firstVectorSource(sources: JsonObject?): String? = sources?.entries
        ?.firstOrNull { (_, value) -> (value as? JsonObject)?.string("type") == "vector" }?.key
}
