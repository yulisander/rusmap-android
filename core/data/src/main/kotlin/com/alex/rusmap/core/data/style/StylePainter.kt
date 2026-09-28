package com.alex.rusmap.core.data.style

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Paints an OpenMapTiles-schema MapLibre style (OpenFreeMap) with a [MapPalette] through the style specification
 * itself: only `paint` colours of the provider's own layers change (nothing is drawn over the map), chosen by each
 * layer's `source-layer` and by the feature classes its `filter` lets through:
 *
 * - `transportation` lines get their road class colour (casing layers the casing colour, tunnels a faded one); a layer
 *   that covers several classes gets a `match` on `class`, so e.g. primary and trunk roads differ inside one layer;
 * - `building` fills get the palette's fill and outline (and stay at every zoom, so flat buildings remain when 3D
 *   buildings are off), extrusions its extrusion colour;
 * - water, waterways, parks, wood, grass, residential areas and the background get theirs; labels get readable colours;
 * - administrative boundaries are replaced by [BoundaryLayers] (distinct country borders, weaker regions).
 *
 * Layers it cannot classify safely (rail, paths, an unknown filter over a zoom-dependent colour, …) keep the provider's
 * colours. Invalid input is returned unchanged.
 */
object StylePainter {
    private val json = Json { ignoreUnknownKeys = true }

    fun paint(styleJson: String, palette: MapPalette): String = withLayers(styleJson) { layers, sources ->
        val painted = layers.map { element -> (element as? JsonObject)?.let { paintLayer(it, palette) } ?: element }
        BoundaryLayers.replace(painted, sources, palette.boundaries)
    }

    /**
     * A provider style chosen by name keeps its own colours; only its administrative boundaries are replaced by
     * [BoundaryLayers] in [colors], so that countries are told apart in every style. Invalid input is returned unchanged.
     */
    fun borders(styleJson: String, colors: BoundaryColors): String = withLayers(styleJson) { layers, sources ->
        BoundaryLayers.replace(layers, sources, colors)
    }

    private fun withLayers(styleJson: String, change: (List<JsonElement>, JsonObject?) -> List<JsonElement>): String {
        val root = runCatching { json.parseToJsonElement(styleJson) }.getOrNull() as? JsonObject ?: return styleJson
        val layers = root["layers"] as? JsonArray ?: return styleJson
        return JsonObject(root + ("layers" to JsonArray(change(layers, root["sources"] as? JsonObject)))).toString()
    }

    internal fun paintLayer(layer: JsonObject, palette: MapPalette): JsonObject {
        val type = layer.string("type")
        val sourceLayer = layer.string("source-layer")
        val filter = layer["filter"]
        val paint = when {
            type == "background" -> mapOf("background-color" to palette.background)
            sourceLayer == "water" && type == "fill" -> mapOf("fill-color" to palette.water)
            sourceLayer == "waterway" && type == "line" -> mapOf("line-color" to palette.waterway)
            sourceLayer == "park" && type == "fill" -> mapOf("fill-color" to palette.park)
            sourceLayer == "landcover" && type == "fill" -> when (singleClass(filter)) {
                "wood", "forest" -> mapOf("fill-color" to palette.wood)
                "grass" -> mapOf("fill-color" to palette.grass)
                else -> emptyMap()
            }
            sourceLayer == "landuse" && type == "fill" -> when (singleClass(filter)) {
                "residential" -> mapOf("fill-color" to palette.residential)
                "park" -> mapOf("fill-color" to palette.park)
                else -> emptyMap()
            }
            sourceLayer == "building" && type == "fill" ->
                mapOf("fill-color" to palette.buildingFill, "fill-outline-color" to palette.buildingOutline)
            sourceLayer == "building" && type == "fill-extrusion" -> mapOf("fill-extrusion-color" to palette.buildingExtrusion)
            sourceLayer == "transportation" && type == "line" -> return roadColor(layer, palette)
                ?.let { withPaint(layer, mapOf("line-color" to it)) } ?: layer
            type == "symbol" -> labelColors(sourceLayer, palette.labels, layer)
            else -> emptyMap()
        }.mapValues { (_, value) -> JsonPrimitive(value) }
        if (paint.isEmpty()) return layer
        val painted = withPaint(layer, paint)
        // The provider shows flat buildings only up to zoom 14 and extrusions above: without 3D buildings the map lost them.
        return if (sourceLayer == "building" && type == "fill") JsonObject(painted - "maxzoom") else painted
    }

    private fun labelColors(sourceLayer: String?, labels: LabelColors, layer: JsonObject): Map<String, String> {
        val paint = layer["paint"] as? JsonObject
        // Only text labels: icon-only layers (one-way arrows, shields without text colour) keep their look.
        if ((layer["layout"] as? JsonObject)?.get("text-field") == null) return emptyMap()
        val (text, halo) = when (sourceLayer) {
            "place" -> labels.place to labels.halo
            "transportation_name" -> labels.road to labels.halo
            "water_name", "waterway" -> labels.water to labels.waterHalo
            "poi", "aerodrome_label" -> labels.poi to labels.halo
            else -> return emptyMap()
        }
        // Shields draw their text on an icon: its colour belongs to the icon.
        if (sourceLayer == "transportation_name" && paint?.get("text-color") == null) {
            val shield = (layer["layout"] as? JsonObject)?.get("icon-image") != null
            if (shield) return emptyMap()
        }
        return mapOf("text-color" to text, "text-halo-color" to halo)
    }

    /** The `line-color` for a road layer, or null to keep the provider's. */
    internal fun roadColor(layer: JsonObject, palette: MapPalette): JsonElement? {
        val filter = layer["filter"]
        val casing = layer.string("id")?.contains("casing") == true
        val tunnel = allowed(filter, "brunnel") == ValueSet.Only(setOf("tunnel"))
        fun colorOf(road: RoadClass): String {
            val colors = palette.roads.getValue(road)
            val base = if (casing) colors.casing else colors.fill
            return if (tunnel) mix(base, palette.background, palette.tunnelFade) else base
        }
        val original = (layer["paint"] as? JsonObject)?.get("line-color")
        val constantOriginal = (original as? JsonPrimitive)?.takeIf { it.isString }
        return when (val classes = allowed(filter, "class")) {
            is ValueSet.Only -> {
                val known = RoadClass.entries.filter { it.omtClass in classes.values }
                when {
                    known.isEmpty() -> null
                    // Only palette classes: the provider's colour (even a zoom- or data-driven one) is replaced on purpose.
                    classes.values.all { RoadClass.fromOmt(it) != null } -> byClass(known, ::colorOf, JsonPrimitive(colorOf(known.first())))
                    constantOriginal != null -> byClass(known, ::colorOf, constantOriginal)
                    else -> null
                }
            }
            is ValueSet.Except -> constantOriginal?.let { byClass(RoadClass.entries.filter { it.omtClass !in classes.values }, ::colorOf, it) }
            ValueSet.All -> constantOriginal?.let { byClass(RoadClass.entries, ::colorOf, it) }
        }
    }

    /** One colour, or `["match", ["get", "class"], "motorway", …, fallback]` for several classes. */
    private fun byClass(classes: List<RoadClass>, colorOf: (RoadClass) -> String, fallback: JsonElement): JsonElement? {
        if (classes.isEmpty()) return null
        if (classes.size == 1 && fallback == JsonPrimitive(colorOf(classes.single()))) return fallback
        val branches = classes.flatMap { listOf(JsonPrimitive(it.omtClass), JsonPrimitive(colorOf(it))) }
        return JsonArray(listOf(JsonPrimitive("match"), JsonArray(listOf(JsonPrimitive("get"), JsonPrimitive("class")))) + branches + fallback)
    }

    private fun withPaint(layer: JsonObject, values: Map<String, JsonElement>): JsonObject {
        val paint = (layer["paint"] as? JsonObject).orEmpty()
        return JsonObject(layer + ("paint" to JsonObject(paint + values)))
    }

    private fun singleClass(filter: JsonElement?): String? = (allowed(filter, "class") as? ValueSet.Only)?.values?.singleOrNull()

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /** Which values of a feature property a filter lets through. */
    internal sealed interface ValueSet {
        /** Not limited by the filter (or not understood). */
        data object All : ValueSet
        data class Only(val values: Set<String>) : ValueSet
        data class Except(val values: Set<String>) : ValueSet
    }

    /**
     * The values of [property] that [filter] lets through, for legacy filters (`["==", "class", "x"]`, `["in", "class",
     * …]`) and expressions (`["==", ["get", "class"], "x"]`, `["match", ["get", "class"], [...], true, false]`, `all`,
     * `any`, `!`). Anything else counts as not limiting the property.
     */
    internal fun allowed(filter: JsonElement?, property: String): ValueSet {
        val expression = filter as? JsonArray ?: return ValueSet.All
        val args = expression.drop(1)
        return when ((expression.firstOrNull() as? JsonPrimitive)?.contentOrNull) {
            "all" -> args.map { allowed(it, property) }.fold(ValueSet.All as ValueSet, ::intersect)
            "any" -> args.map { allowed(it, property) }.reduceOrNull(::union) ?: ValueSet.All
            "!" -> when (val inner = allowed(args.firstOrNull(), property)) {
                ValueSet.All -> ValueSet.All
                is ValueSet.Only -> ValueSet.Except(inner.values)
                is ValueSet.Except -> ValueSet.Only(inner.values)
            }
            "==" -> comparedValue(args, property)?.let { ValueSet.Only(setOf(it)) } ?: ValueSet.All
            "!=" -> comparedValue(args, property)?.let { ValueSet.Except(setOf(it)) } ?: ValueSet.All
            "in" -> inValues(args, property)?.let { ValueSet.Only(it) } ?: ValueSet.All
            "!in" -> inValues(args, property)?.let { ValueSet.Except(it) } ?: ValueSet.All
            "match" -> matchValues(args, property) ?: ValueSet.All
            else -> ValueSet.All
        }
    }

    private fun isProperty(element: JsonElement?, property: String): Boolean = when (element) {
        is JsonPrimitive -> element.isString && element.content == property
        is JsonArray -> element.size == 2 && (element[0] as? JsonPrimitive)?.contentOrNull == "get" &&
            (element[1] as? JsonPrimitive)?.contentOrNull == property
        else -> false
    }

    private fun stringOf(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun comparedValue(args: List<JsonElement>, property: String): String? = when {
        args.size != 2 -> null
        isProperty(args[0], property) -> stringOf(args[1])
        isProperty(args[1], property) && args[1] is JsonArray -> stringOf(args[0])
        else -> null
    }

    private fun inValues(args: List<JsonElement>, property: String): Set<String>? {
        if (args.isEmpty() || !isProperty(args[0], property)) return null
        val rest = args.drop(1)
        // Expression form: ["in", ["get", "class"], ["literal", ["a", "b"]]]
        val literal = (rest.singleOrNull() as? JsonArray)?.takeIf { (it.firstOrNull() as? JsonPrimitive)?.contentOrNull == "literal" }
        val values = (literal?.getOrNull(1) as? JsonArray) ?: rest
        return values.map { stringOf(it) ?: return null }.toSet()
    }

    private fun matchValues(args: List<JsonElement>, property: String): ValueSet? {
        if (args.size < 4 || args.size % 2 != 0 || !isProperty(args[0], property)) return null
        val fallback = (args.last() as? JsonPrimitive)?.booleanOrNull ?: return null
        val branches = args.subList(1, args.size - 1).chunked(2)
        val passing = mutableSetOf<String>()
        val failing = mutableSetOf<String>()
        for ((labels, output) in branches) {
            val result = (output as? JsonPrimitive)?.booleanOrNull ?: return null
            val names = when (labels) {
                is JsonArray -> labels.map { stringOf(it) ?: return null }
                else -> listOf(stringOf(labels) ?: return null)
            }
            if (result) passing += names else failing += names
        }
        return if (fallback) ValueSet.Except(failing) else ValueSet.Only(passing)
    }

    private fun intersect(a: ValueSet, b: ValueSet): ValueSet = when {
        a == ValueSet.All -> b
        b == ValueSet.All -> a
        a is ValueSet.Only && b is ValueSet.Only -> ValueSet.Only(a.values intersect b.values)
        a is ValueSet.Only && b is ValueSet.Except -> ValueSet.Only(a.values - b.values)
        a is ValueSet.Except && b is ValueSet.Only -> ValueSet.Only(b.values - a.values)
        else -> ValueSet.Except((a as ValueSet.Except).values + (b as ValueSet.Except).values)
    }

    private fun union(a: ValueSet, b: ValueSet): ValueSet = when {
        a == ValueSet.All || b == ValueSet.All -> ValueSet.All
        a is ValueSet.Only && b is ValueSet.Only -> ValueSet.Only(a.values + b.values)
        a is ValueSet.Only && b is ValueSet.Except -> ValueSet.Except(b.values - a.values)
        a is ValueSet.Except && b is ValueSet.Only -> ValueSet.Except(a.values - b.values)
        else -> ValueSet.Except((a as ValueSet.Except).values intersect (b as ValueSet.Except).values)
    }

    /** [color] moved [fraction] of the way towards [towards] (both `#RRGGBB`). */
    internal fun mix(color: String, towards: String, fraction: Double): String {
        val a = rgb(color)
        val b = rgb(towards)
        val mixed = a.indices.map { (a[it] + (b[it] - a[it]) * fraction).roundToInt().coerceIn(0, 255) }
        return "#%02X%02X%02X".format(Locale.ROOT, mixed[0], mixed[1], mixed[2])
    }

    private fun rgb(color: String): List<Int> {
        require(color.length == 7 && color[0] == '#') { "#RRGGBB expected: $color" }
        return listOf(1, 3, 5).map { color.substring(it, it + 2).toInt(16) }
    }
}
