package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.offline.OfflineStyles
import com.alex.rusmap.core.data.style.BoundaryLayers
import com.alex.rusmap.core.data.style.MapPalette
import com.alex.rusmap.core.data.style.StyleInspector
import com.alex.rusmap.core.data.style.StylePainter
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.offline.TileFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.math.pow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Country and regional borders of the RusMap look on the real OpenFreeMap styles, day and night. */
class BoundaryLayersTest {
    private fun layers(style: String): List<JsonObject> = Json.parseToJsonElement(style).jsonObject["layers"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.id() = this["id"]!!.jsonPrimitive.content
    private fun JsonObject.sourceLayer() = this["source-layer"]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.paint(key: String) = this["paint"]?.jsonObject?.get(key)

    private val liberty = Fixtures.read("openfreemap_liberty.json")
    private val dark = Fixtures.read("openfreemap_dark.json")
    private val day = layers(StylePainter.paint(liberty, MapPalette.DAY))
    private val night = layers(StylePainter.paint(dark, MapPalette.NIGHT))

    private fun List<JsonObject>.boundary(name: String) = single { it.id() == BoundaryLayers.PREFIX + name }

    // --- A tiny evaluator for the expressions these layers use ----------------------------------------------------

    private fun eval(expression: JsonElement, props: Map<String, Any>, zoom: Double = 10.0): Any? = when (expression) {
        is JsonNull -> null
        is JsonPrimitive -> expression.booleanOrNull.takeIf { !expression.isString } ?: expression.doubleOrNull.takeIf { !expression.isString } ?: expression.content
        is JsonObject -> error("objects are not expressions")
        is JsonArray -> {
            val args = expression.drop(1)
            when (expression[0].jsonPrimitive.content) {
                "get" -> props[args[0].jsonPrimitive.content]?.let { (it as? Int)?.toDouble() ?: it }
                "has" -> args[0].jsonPrimitive.content in props
                "!" -> eval(args[0], props, zoom) != true
                "all" -> args.all { eval(it, props, zoom) == true }
                "any" -> args.any { eval(it, props, zoom) == true }
                "==" -> eval(args[0], props, zoom) == eval(args[1], props, zoom)
                "!=" -> eval(args[0], props, zoom) != eval(args[1], props, zoom)
                ">=" -> (eval(args[0], props, zoom) as? Double ?: return false) >= (eval(args[1], props, zoom) as Double)
                "<=" -> (eval(args[0], props, zoom) as? Double ?: return false) <= (eval(args[1], props, zoom) as Double)
                "zoom" -> zoom
                "interpolate" -> {
                    val stops = args.drop(2).chunked(2).map { (z, v) -> z.jsonPrimitive.double to v.jsonPrimitive.double }
                    when {
                        zoom <= stops.first().first -> stops.first().second
                        zoom >= stops.last().first -> stops.last().second
                        else -> stops.zipWithNext().first { (a, b) -> zoom in a.first..b.first }.let { (a, b) ->
                            a.second + (b.second - a.second) * (zoom - a.first) / (b.first - a.first)
                        }
                    }
                }
                else -> error("unexpected ${expression[0]}")
            }
        }
    }

    private fun JsonObject.matches(props: Map<String, Any>) = eval(this["filter"]!!, props) == true
    private fun JsonObject.width(zoom: Double) = eval(paint("line-width")!!, emptyMap(), zoom) as Double

    private fun drawnBy(layers: List<JsonObject>, props: Map<String, Any>): List<String> =
        layers.filter { it.id().startsWith(BoundaryLayers.PREFIX) && it.matches(props) }.map { it.id().removePrefix(BoundaryLayers.PREFIX) }

    @Test
    fun `each kind of boundary is drawn by its own layers, as the data marks it`() {
        listOf(day, night).forEach { style ->
            assertEquals(listOf("country-halo", "country"), drawnBy(style, mapOf("admin_level" to 2, "maritime" to 0, "disputed" to 0)))
            assertEquals(listOf("maritime"), drawnBy(style, mapOf("admin_level" to 2, "maritime" to 1, "disputed" to 0)))
            assertEquals(listOf("disputed-halo", "disputed"), drawnBy(style, mapOf("admin_level" to 2, "maritime" to 0, "disputed" to 1)))
            assertEquals(listOf("disputed-halo", "disputed"), drawnBy(style, mapOf("admin_level" to 2, "maritime" to 0, "disputed" to 0, "claimed_by" to "KR")))
            assertEquals(listOf("region"), drawnBy(style, mapOf("admin_level" to 4, "maritime" to 0, "disputed" to 0)))
            assertEquals(listOf("local"), drawnBy(style, mapOf("admin_level" to 6, "maritime" to 0, "disputed" to 0)))
            assertTrue(drawnBy(style, mapOf("admin_level" to 8, "maritime" to 0, "disputed" to 0)).isEmpty(), "no invented borders")
        }
    }

    @Test
    fun `the provider's faint boundary layers are replaced`() {
        // Before: Dark drew countries in hsl(0,0%,23%) on a near-black map; Liberty a thin grey line.
        assertEquals("hsl(0,0%,23%)", layers(dark).single { it.id() == "boundary_country_z5-" }.paint("line-color")!!.jsonPrimitive.content)
        listOf(day, night).forEach { style ->
            assertTrue(style.filter { it.sourceLayer() == "boundary" }.all { it.id().startsWith(BoundaryLayers.PREFIX) })
            assertTrue(style.filter { it.id().startsWith(BoundaryLayers.PREFIX) }.all { it["source"]!!.jsonPrimitive.content == "openmaptiles" })
        }
    }

    @Test
    fun `country borders show at every zoom and never fade out`() {
        listOf(day, night).forEach { style ->
            listOf("country", "country-halo", "disputed", "maritime").map { style.boundary(it) }.forEach { layer ->
                assertNull(layer["maxzoom"], "${layer.id()} has no maxzoom")
                assertNull(layer["minzoom"], "${layer.id()} from zoom 0")
                assertTrue(layer.paint("line-opacity")!!.jsonPrimitive.double >= 0.6, "${layer.id()}: a constant opacity")
            }
            val country = style.boundary("country")
            listOf(0.0, 3.0, 5.0, 8.0, 12.0, 16.0, 20.0).map { country.width(it) }.zipWithNext().forEach { (a, b) -> assertTrue(b >= a, "widens with zoom") }
            assertTrue(country.width(0.0) >= 1.0 && country.width(14.0) >= 4.0)
            assertTrue(style.boundary("country-halo").width(8.0) > country.width(8.0) + 2.0, "the halo shows on both sides")
        }
    }

    @Test
    fun `regions are weaker than countries at every zoom`() {
        listOf(day, night).forEach { style ->
            listOf(5.0, 8.0, 10.0, 14.0, 18.0).forEach { z ->
                assertTrue(style.boundary("region").width(z) < style.boundary("country").width(z), "width at $z")
            }
            assertTrue(style.boundary("local").width(14.0) < style.boundary("region").width(14.0))
            assertTrue(style.boundary("region")["paint"]!!.jsonObject.containsKey("line-dasharray"))
            assertFalse(style.boundary("country")["paint"]!!.jsonObject.containsKey("line-dasharray"), "country borders are solid")
            assertTrue(style.boundary("disputed")["paint"]!!.jsonObject.containsKey("line-dasharray"), "disputed borders look different")
            assertTrue(style.boundary("maritime")["paint"]!!.jsonObject.containsKey("line-dasharray"), "maritime borders look different")
        }
    }

    private fun contrast(a: String, b: String): Double {
        fun luminance(hex: String): Double {
            fun linear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            val (r, g, bl) = (0..2).map { linear(hex.substring(1 + 2 * it, 3 + 2 * it).toInt(16) / 255.0) }
            return 0.2126 * r + 0.7152 * g + 0.0722 * bl
        }
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun `country borders stand out day and night, regions less`() {
        listOf(MapPalette.DAY, MapPalette.NIGHT).forEach { p ->
            val b = p.boundaries
            assertTrue(contrast(b.country, p.background) >= 4.5, "${p.id}: country vs land ${contrast(b.country, p.background)}")
            assertTrue(contrast(b.country, p.residential) >= 4.5, "${p.id}: country vs residential")
            assertTrue(contrast(b.country, p.water) >= 3.0, "${p.id}: country vs water")
            assertTrue(contrast(b.country, p.park) >= 3.0, "${p.id}: country vs parks")
            assertTrue(contrast(b.country, b.halo) >= 4.5, "${p.id}: line vs its halo")
            assertTrue(contrast(b.region, p.background) < contrast(b.country, p.background), "${p.id}: regions weaker")
            assertTrue(contrast(b.local, p.background) < contrast(b.region, p.background), "${p.id}: local divisions weakest")
            assertTrue(contrast(b.region, p.background) >= 1.5, "${p.id}: regions still visible")
        }
    }

    @Test
    fun `borders lie below roads, labels and everything the app draws`() {
        listOf(day, night).forEach { style ->
            val firstBorder = style.indexOfFirst { it.id().startsWith(BoundaryLayers.PREFIX) }
            val firstRoad = style.indexOfFirst { it.sourceLayer() == "transportation" }
            val firstLabel = style.indexOfFirst { it["type"]!!.jsonPrimitive.content == "symbol" }
            assertTrue(firstBorder < firstRoad && firstBorder < firstLabel, "$firstBorder < $firstRoad, $firstLabel")
            val water = style.indexOfFirst { it.sourceLayer() == "water" }
            assertTrue(firstBorder > water, "over water and land use")
        }
    }

    @Test
    fun `symbols on the ground go above every road, bridge and building and below all labels`() {
        // The first label layer is no such place: Dark has "water_name" under all its roads, Liberty its one-way arrows
        // under the bridges (a traffic light on a bridge was half covered on the emulator).
        assertEquals("water_name", night.first { it["type"]!!.jsonPrimitive.content == "symbol" }.id())
        listOf(day to "building-3d", night to "railway_dashline").forEach { (style, expected) ->
            val order = style.map { it.id() to it["type"]!!.jsonPrimitive.content }
            val top = StyleInspector.groundTop(order)
            assertEquals(expected, top)
            val at = order.indexOfFirst { it.first == top }
            assertTrue(order.drop(at + 1).all { it.second == "symbol" }, "only labels above it")
            val lastGround = style.indexOfLast { it.sourceLayer() in setOf("transportation", "building", "boundary") && it["type"]!!.jsonPrimitive.content != "symbol" }
            assertTrue(lastGround <= at, "$lastGround <= $at")
        }
        assertEquals("roads", StyleInspector.groundTop(listOf("roads" to "line", "rusmap-route-layer" to "line", "labels" to "symbol")), "the app's layers do not count")
        assertNull(StyleInspector.groundTop(listOf("labels" to "symbol")))
    }

    @Test
    fun `a provider style chosen by name keeps its colours and gets the same distinct borders`() {
        listOf(liberty to MapPalette.DAY, dark to MapPalette.NIGHT).forEach { (provider, palette) ->
            val named = layers(StylePainter.borders(provider, palette.boundaries))
            assertEquals(
                layers(provider).filterNot { it.sourceLayer() == BoundaryLayers.SOURCE_LAYER },
                named.filterNot { it.id().startsWith(BoundaryLayers.PREFIX) },
                "every other layer as its authors made it",
            )
            assertEquals(listOf("country-halo", "country"), drawnBy(named, mapOf("admin_level" to 2, "maritime" to 0, "disputed" to 0)))
            assertEquals(palette.boundaries.country, named.boundary("country").paint("line-color")!!.jsonPrimitive.content)
            val painted = if (palette == MapPalette.DAY) day else night
            assertEquals(painted.filter { it.id().startsWith(BoundaryLayers.PREFIX) }, named.filter { it.id().startsWith(BoundaryLayers.PREFIX) })
        }
        assertEquals("not json", StylePainter.borders("not json", MapPalette.DAY.boundaries))
    }

    @Test
    fun `offline vector packages get the same borders, raster packages none`() {
        val pkg = OfflinePackage("p", "Пакет", null, null, TileFormat.PBF, 0, 14, null, 1, 0)
        val minimal = layers(StylePainter.paint(OfflineStyles.vectorMinimal(pkg, "/data/p.mbtiles", dark = false), MapPalette.DAY))
        assertEquals(listOf("country-halo", "country"), drawnBy(minimal, mapOf("admin_level" to 2, "maritime" to 0, "disputed" to 0)))
        assertTrue(minimal.none { it.id() == "boundary" }, "the package style's own boundary layer is replaced")
        val named = layers(StylePainter.borders(OfflineStyles.vectorMinimal(pkg, "/data/p.mbtiles", dark = true), MapPalette.NIGHT.boundaries))
        assertEquals(listOf("country-halo", "country"), drawnBy(named, mapOf("admin_level" to 2, "maritime" to 0, "disputed" to 0)), "a style chosen by name too")
        val raster = OfflineStyles.raster(pkg.copy(format = TileFormat.PNG), "/data/p.mbtiles", dark = false)
        assertTrue(layers(StylePainter.paint(raster, MapPalette.DAY)).none { it.id().startsWith(BoundaryLayers.PREFIX) }, "no vector data: nothing to add")
    }
}
