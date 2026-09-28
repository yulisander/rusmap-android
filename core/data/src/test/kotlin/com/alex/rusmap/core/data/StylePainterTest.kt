package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.style.MapPalette
import com.alex.rusmap.core.data.style.MapStyles
import com.alex.rusmap.core.data.style.RoadClass
import com.alex.rusmap.core.data.style.StylePainter
import com.alex.rusmap.core.data.style.StylePainter.ValueSet
import com.alex.rusmap.core.domain.model.MapStyleChoice
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** The RusMap palette applied to the real OpenFreeMap styles (fixtures recorded from tiles.openfreemap.org). */
class StylePainterTest {
    private val json = Json

    private fun layers(style: String): Map<String, JsonObject> =
        json.parseToJsonElement(style).jsonObject["layers"]!!.jsonArray.associate { it.jsonObject["id"]!!.jsonPrimitive.content to it.jsonObject }

    private val liberty = Fixtures.read("openfreemap_liberty.json")
    private val dark = Fixtures.read("openfreemap_dark.json")
    private val day = layers(StylePainter.paint(liberty, MapPalette.DAY))
    private val night = layers(StylePainter.paint(dark, MapPalette.NIGHT))

    private fun JsonObject.paint(key: String): JsonElement? = this["paint"]?.jsonObject?.get(key)
    private fun JsonObject.color(key: String = "line-color"): String? = (paint(key) as? JsonPrimitive)?.contentOrNull

    /** Colours of a `match` on `class` as class → colour. */
    private fun JsonObject.colorsByClass(key: String = "line-color"): Map<String, String> {
        val match = paint(key) as JsonArray
        assertEquals("match", match[0].jsonPrimitive.content)
        assertEquals(JsonArray(listOf(JsonPrimitive("get"), JsonPrimitive("class"))), match[1])
        return match.drop(2).dropLast(1).chunked(2).associate { (label, color) -> label.jsonPrimitive.content to color.jsonPrimitive.content }
    }

    private fun fill(road: RoadClass, palette: MapPalette = MapPalette.DAY) = palette.roads.getValue(road).fill
    private fun casing(road: RoadClass, palette: MapPalette = MapPalette.DAY) = palette.roads.getValue(road).casing

    @Test
    fun `each road class of the day map has its own colour, also inside shared layers`() {
        assertEquals(fill(RoadClass.MOTORWAY), day.getValue("road_motorway").color(), "a zoom-dependent colour becomes the class colour")
        assertEquals(casing(RoadClass.MOTORWAY), day.getValue("road_motorway_casing").color())
        assertEquals(
            mapOf("trunk" to fill(RoadClass.TRUNK), "primary" to fill(RoadClass.PRIMARY)),
            day.getValue("road_trunk_primary").colorsByClass(),
            "trunk and primary roads share a layer but not a colour any more",
        )
        assertEquals(
            mapOf("secondary" to fill(RoadClass.SECONDARY), "tertiary" to fill(RoadClass.TERTIARY)),
            day.getValue("road_secondary_tertiary").colorsByClass(),
        )
        assertEquals(
            mapOf("secondary" to casing(RoadClass.SECONDARY), "tertiary" to casing(RoadClass.TERTIARY)),
            day.getValue("road_secondary_tertiary_casing").colorsByClass(),
        )
        assertEquals(fill(RoadClass.MINOR), day.getValue("road_minor").color())
        assertEquals(casing(RoadClass.MINOR), day.getValue("road_minor_casing").color())
        assertEquals(mapOf("service" to fill(RoadClass.SERVICE), "track" to fill(RoadClass.TRACK)), day.getValue("road_service_track").colorsByClass())
        // Before: primary, secondary and tertiary were all "#fea"; the motorway "#fc8"; streets and service roads "#fff".
        val classColors = RoadClass.entries.take(6).map { fill(it) }
        assertEquals(classColors.size, classColors.toSet().size, "six visibly different road colours")
    }

    @Test
    fun `link roads, tunnels and bridges follow their class`() {
        // road_link lets every class but motorway/path/service/track through: coloured by class, others keep "#fea".
        val link = day.getValue("road_link").paint("line-color") as JsonArray
        assertEquals(JsonPrimitive("#fea"), link.last())
        assertEquals(fill(RoadClass.PRIMARY), day.getValue("road_link").colorsByClass()["primary"])
        assertFalse("motorway" in day.getValue("road_link").colorsByClass(), "motorway ramps have their own layer")
        val tunnel = day.getValue("tunnel_motorway").color()!!
        assertEquals(StylePainter.mix(fill(RoadClass.MOTORWAY), MapPalette.DAY.background, MapPalette.DAY.tunnelFade), tunnel)
        assertTrue(tunnel != fill(RoadClass.MOTORWAY), "tunnels are drawn fainter")
        assertEquals(fill(RoadClass.MOTORWAY), day.getValue("bridge_motorway").color())
        assertEquals(mapOf("trunk" to fill(RoadClass.TRUNK), "primary" to fill(RoadClass.PRIMARY)), day.getValue("bridge_trunk_primary").colorsByClass())
    }

    @Test
    fun `rail, paths and areas keep the provider's look`() {
        val original = layers(liberty)
        listOf("road_major_rail", "road_major_rail_hatching", "road_transit_rail", "road_path_pedestrian", "tunnel_path_pedestrian", "aeroway_runway")
            .forEach { id -> assertEquals(original.getValue(id), day.getValue(id), id) }
    }

    @Test
    fun `buildings get their own fill and outline and stay without 3D buildings`() {
        val building = day.getValue("building")
        assertEquals(MapPalette.DAY.buildingFill, building.color("fill-color"))
        assertEquals(MapPalette.DAY.buildingOutline, building.color("fill-outline-color"))
        // The provider draws flat buildings only below zoom 14 (extrusions above): with 3D buildings off they vanished.
        assertEquals(14, layers(liberty).getValue("building")["maxzoom"]?.jsonPrimitive?.content?.toDouble()?.toInt())
        assertNull(building["maxzoom"])
        assertEquals(MapPalette.DAY.buildingExtrusion, day.getValue("building-3d").color("fill-extrusion-color"))
        assertEquals(MapPalette.NIGHT.buildingFill, night.getValue("building").color("fill-color"))
        assertEquals(MapPalette.NIGHT.buildingOutline, night.getValue("building").color("fill-outline-color"))
    }

    @Test
    fun `water, greenery, land and labels of the day map`() {
        assertEquals(MapPalette.DAY.background, day.getValue("background").color("background-color"))
        assertEquals(MapPalette.DAY.water, day.getValue("water").color("fill-color"))
        assertEquals(MapPalette.DAY.waterway, day.getValue("waterway_river").color())
        assertEquals(MapPalette.DAY.park, day.getValue("park").color("fill-color"))
        assertEquals(MapPalette.DAY.wood, day.getValue("landcover_wood").color("fill-color"))
        assertEquals(MapPalette.DAY.grass, day.getValue("landcover_grass").color("fill-color"))
        assertEquals(MapPalette.DAY.residential, day.getValue("landuse_residential").color("fill-color"))
        assertEquals(MapPalette.DAY.labels.road, day.getValue("highway-name-major").color("text-color"))
        assertEquals(MapPalette.DAY.labels.halo, day.getValue("highway-name-major").color("text-halo-color"))
        assertEquals(MapPalette.DAY.labels.place, day.getValue("label_city").color("text-color"))
        assertEquals(layers(liberty).getValue("road_one_way_arrow"), day.getValue("road_one_way_arrow"), "icon-only layers keep their look")
    }

    @Test
    fun `the night map is no longer shades of black`() {
        assertEquals(
            listOf("primary", "secondary", "tertiary", "trunk").associateWith { fill(RoadClass.valueOf(it.uppercase()), MapPalette.NIGHT) },
            night.getValue("highway_major_inner").colorsByClass(),
        )
        assertEquals(fill(RoadClass.MOTORWAY, MapPalette.NIGHT), night.getValue("highway_motorway_inner").color())
        assertEquals(MapPalette.NIGHT.water, night.getValue("water").color("fill-color"))
        assertEquals(MapPalette.NIGHT.park, night.getValue("landuse_park").color("fill-color"))
        // rgb(101,101,101) on black was 3.4:1; the night labels are light on the dark land.
        assertEquals(MapPalette.NIGHT.labels.place, night.getValue("place_city").color("text-color"))
        assertEquals(MapPalette.NIGHT.labels.road, night.getValue("highway_name_other").color("text-color"))
    }

    @Test
    fun `painted colours are valid style expressions`() {
        // A zoom-dependent colour may only be a top-level expression: never the fallback of a `match`.
        (day.values + night.values).forEach { layer ->
            val color = layer["paint"]?.jsonObject?.get("line-color") as? JsonArray ?: return@forEach
            if (color[0].jsonPrimitive.content == "match") {
                assertTrue(color.last() is JsonPrimitive, "${layer["id"]}: $color")
                assertEquals(0, (color.size - 3) % 2, "${layer["id"]}: label/colour pairs")
            }
        }
        val paintedRoads = day.values.count { l ->
            l["source-layer"]?.jsonPrimitive?.content == "transportation" && l != layers(liberty)[l["id"]!!.jsonPrimitive.content]
        }
        assertTrue(paintedRoads >= 30, "most road layers are painted: $paintedRoads")
    }

    @Test
    fun `only the default look is painted`() {
        assertEquals(MapPalette.DAY, MapStyles.palette(MapStyleChoice.AUTO, darkTheme = false))
        assertEquals(MapPalette.NIGHT, MapStyles.palette(MapStyleChoice.AUTO, darkTheme = true))
        listOf(MapStyleChoice.LIBERTY, MapStyleChoice.BRIGHT, MapStyleChoice.POSITRON, MapStyleChoice.DARK, MapStyleChoice.FIORD)
            .forEach { assertNull(MapStyles.palette(it, darkTheme = false), "$it keeps its authors' colours") }
        assertEquals("not json", StylePainter.paint("not json", MapPalette.DAY))
        // Borders are RusMap's in every style: by the theme for the default, by the style's own darkness otherwise.
        assertEquals(MapPalette.DAY.boundaries, MapStyles.borders(MapStyleChoice.AUTO, darkTheme = false))
        assertEquals(MapPalette.NIGHT.boundaries, MapStyles.borders(MapStyleChoice.AUTO, darkTheme = true))
        listOf(MapStyleChoice.LIBERTY, MapStyleChoice.BRIGHT, MapStyleChoice.POSITRON).forEach {
            assertEquals(MapPalette.DAY.boundaries, MapStyles.borders(it, darkTheme = true), "$it")
        }
        listOf(MapStyleChoice.DARK, MapStyleChoice.FIORD).forEach {
            assertEquals(MapPalette.NIGHT.boundaries, MapStyles.borders(it, darkTheme = false), "$it")
        }
    }

    @Test
    fun `filters are read for the classes they let through`() {
        fun parse(text: String) = json.parseToJsonElement(text)
        assertEquals(ValueSet.Only(setOf("motorway")), StylePainter.allowed(parse("""["==", "class", "motorway"]"""), "class"))
        assertEquals(ValueSet.Only(setOf("motorway")), StylePainter.allowed(parse("""["==", ["get", "class"], "motorway"]"""), "class"))
        assertEquals(ValueSet.Only(setOf("a", "b")), StylePainter.allowed(parse("""["in", "class", "a", "b"]"""), "class"))
        assertEquals(ValueSet.Only(setOf("a", "b")), StylePainter.allowed(parse("""["in", ["get", "class"], ["literal", ["a", "b"]]]"""), "class"))
        assertEquals(ValueSet.Except(setOf("a")), StylePainter.allowed(parse("""["!in", "class", "a"]"""), "class"))
        assertEquals(ValueSet.Only(setOf("a", "b")), StylePainter.allowed(parse("""["match", ["get", "class"], ["a", "b"], true, false]"""), "class"))
        assertEquals(ValueSet.Except(setOf("a")), StylePainter.allowed(parse("""["match", ["get", "class"], "a", false, true]"""), "class"))
        assertEquals(
            ValueSet.Only(setOf("b")),
            StylePainter.allowed(parse("""["all", ["in", "class", "a", "b"], ["!=", ["get", "class"], "a"], ["==", "ramp", 1]]"""), "class"),
        )
        assertEquals(ValueSet.All, StylePainter.allowed(parse("""["any", ["==", "class", "a"], ["==", "ramp", 1]]"""), "class"))
        assertEquals(ValueSet.Except(setOf("a")), StylePainter.allowed(parse("""["!", ["==", "class", "a"]]"""), "class"))
        assertEquals(ValueSet.All, StylePainter.allowed(parse("""["match", ["geometry-type"], ["LineString"], true, false]"""), "class"))
        assertEquals(ValueSet.All, StylePainter.allowed(null, "class"))
    }

    // --- The palette itself: CIE76 ΔE between areas, WCAG contrast of labels -------------------------------------------

    private fun lab(hex: String): DoubleArray {
        fun channel(i: Int) = hex.substring(1 + 2 * i, 3 + 2 * i).toInt(16) / 255.0
        fun linear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        val (r, g, b) = (0..2).map { linear(channel(it)) }
        val x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047
        val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
        val z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883
        fun f(t: Double) = if (t > 0.008856) cbrt(t) else 7.787 * t + 16.0 / 116
        return doubleArrayOf(116 * f(y) - 16, 500 * (f(x) - f(y)), 200 * (f(y) - f(z)))
    }

    private fun deltaE(a: String, b: String): Double = lab(a).zip(lab(b)).sumOf { (p, q) -> (p - q) * (p - q) }.let(::sqrt)

    private fun contrast(a: String, b: String): Double {
        fun luminance(hex: String): Double {
            fun linear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            val (r, g, b2) = (0..2).map { linear(hex.substring(1 + 2 * it, 3 + 2 * it).toInt(16) / 255.0) }
            return 0.2126 * r + 0.7152 * g + 0.0722 * b2
        }
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun `buildings, roads, land, water and greenery are clearly different colours`() {
        listOf(MapPalette.DAY, MapPalette.NIGHT).forEach { p ->
            val name = p.id
            // ΔE ≈ 2 is a just noticeable difference; 10 and more reads as a different colour at a glance.
            assertTrue(deltaE(p.buildingFill, p.background) >= 10, "$name: buildings vs land")
            assertTrue(deltaE(p.buildingFill, p.residential) >= 10, "$name: buildings vs residential areas")
            assertTrue(deltaE(p.buildingOutline, p.buildingFill) >= 10, "$name: building outline vs fill")
            RoadClass.entries.forEach { road -> assertTrue(deltaE(p.buildingFill, p.roads.getValue(road).fill) >= 10, "$name: buildings vs $road") }
            assertTrue(deltaE(p.buildingFill, p.water) >= 10, "$name: buildings vs water")
            assertTrue(deltaE(p.buildingFill, p.park) >= 10, "$name: buildings vs parks")
            assertTrue(deltaE(p.water, p.background) >= 10, "$name: water vs land")
            assertTrue(deltaE(p.park, p.background) >= 10, "$name: parks vs land")
            val hierarchy = listOf(RoadClass.MOTORWAY, RoadClass.TRUNK, RoadClass.PRIMARY, RoadClass.SECONDARY, RoadClass.TERTIARY, RoadClass.MINOR)
            hierarchy.zipWithNext().forEach { (a, b) ->
                assertTrue(deltaE(p.roads.getValue(a).fill, p.roads.getValue(b).fill) >= 12, "$name: $a vs $b")
            }
            RoadClass.entries.forEach { road ->
                assertTrue(deltaE(p.roads.getValue(road).fill, p.roads.getValue(road).casing) >= 10, "$name: $road has a visible edge")
            }
            with(p.labels) {
                listOf(place, road, poi).forEach { assertTrue(contrast(it, halo) >= 4.5, "$name: label $it on $halo") }
                assertTrue(contrast(water, waterHalo) >= 4.5, "$name: water label")
            }
        }
        // Night labels are also readable straight on the land.
        with(MapPalette.NIGHT) { assertTrue(contrast(labels.place, background) >= 7.0) }
    }
}
