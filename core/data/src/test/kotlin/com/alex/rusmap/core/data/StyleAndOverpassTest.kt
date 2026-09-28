package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.overpass.OverpassPoiProvider
import com.alex.rusmap.core.data.style.MapStyles
import com.alex.rusmap.core.data.style.OfflineFallbackStyle
import com.alex.rusmap.core.data.style.StyleInspector
import com.alex.rusmap.core.data.style.StyleLocalizer
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LabelLanguage
import com.alex.rusmap.core.domain.model.MapStyleChoice
import com.alex.rusmap.core.domain.model.PoiCategory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StyleAndOverpassTest {
    private val style = """
        {"version":8,"sources":{"openmaptiles":{"type":"vector","url":"https://example.invalid/planet"}},
         "layers":[
          {"id":"bg","type":"background"},
          {"id":"building","type":"fill","source":"openmaptiles","source-layer":"building"},
          {"id":"place-city","type":"symbol","source":"openmaptiles","source-layer":"place",
           "layout":{"text-field":["case",["has","name:nonlatin"],["concat",["get","name:latin"],"\n",["get","name:nonlatin"]],["coalesce",["get","name_en"],["get","name"]]]}},
          {"id":"road-label","type":"symbol","source":"openmaptiles","source-layer":"transportation_name",
           "layout":{"symbol-placement":"line","text-field":"{name:latin} {name:nonlatin}"}},
          {"id":"road-shield","type":"symbol","source":"openmaptiles","source-layer":"transportation_name",
           "layout":{"text-field":["to-string",["get","ref"]]}}
         ]}
    """.trimIndent()

    private fun layer(json: String, id: String): JsonObject =
        Json.parseToJsonElement(json).jsonObject["layers"]!!.jsonArray.map { it.jsonObject }.first { it["id"]!!.jsonPrimitive.content == id }

    @Test
    fun `russian labels keep the local name on a second line`() {
        val out = StyleLocalizer.localize(style, LabelLanguage.RUSSIAN_WITH_LOCAL)
        val city = layer(out, "place-city")["layout"]!!.jsonObject["text-field"].toString()
        assertTrue(city.startsWith("""["case",["all",["has","name:ru"],["has","name"]"""), city)
        assertTrue(city.contains("""["format",["get","name:ru"],{},"\n",{},["get","name"],{"font-scale":0.8}]"""), city)
        val road = layer(out, "road-label")["layout"]!!.jsonObject["text-field"].toString()
        assertEquals("""["coalesce",["get","name:ru"],["get","name"],["get","name:latin"],""]""", road)
        val shield = layer(out, "road-shield")["layout"]!!.jsonObject["text-field"].toString()
        assertEquals("""["to-string",["get","ref"]]""", shield)
    }

    @Test
    fun `local and latin modes`() {
        val local = layer(StyleLocalizer.localize(style, LabelLanguage.LOCAL), "place-city")["layout"]!!.jsonObject["text-field"].toString()
        assertEquals("""["coalesce",["get","name"],["get","name:latin"],""]""", local)
        assertEquals(style, StyleLocalizer.localize(style, LabelLanguage.LATIN))
        assertEquals("not json at all", StyleLocalizer.localize("not json at all", LabelLanguage.LOCAL))
    }

    @Test
    fun `style inspection and urls`() {
        val facts = StyleInspector.inspect(style)
        assertFalse(facts.hasExtrusionLayer)
        assertEquals("openmaptiles", facts.openMapTilesSourceId)
        assertEquals("place-city", facts.firstSymbolLayerId)
        assertEquals("https://tiles.openfreemap.org/styles/liberty", MapStyles.styleUrl("https://tiles.openfreemap.org/styles", MapStyleChoice.LIBERTY))
        assertEquals(MapStyleChoice.DARK, MapStyles.resolve(MapStyleChoice.AUTO, darkTheme = true))
        assertEquals(MapStyleChoice.LIBERTY, MapStyles.resolve(MapStyleChoice.AUTO, darkTheme = false))
        assertFailsWith<IllegalArgumentException> { MapStyles.styleUrl("https://x/", MapStyleChoice.AUTO) }
    }

    @Test
    fun `offline fallback style is valid and self-contained`() {
        val json = Json.parseToJsonElement(OfflineFallbackStyle.json(dark = true)).jsonObject
        assertEquals(8, json["version"]!!.jsonPrimitive.content.toInt())
        assertNull(json["glyphs"], "no remote glyphs needed")
        val major = json["sources"]!!.jsonObject[OfflineFallbackStyle.GRATICULE_MAJOR_SOURCE]!!.jsonObject
        val features = major["data"]!!.jsonObject["features"] as JsonArray
        assertEquals(37 + 17, features.size)
        assertFalse(OfflineFallbackStyle.json(dark = false).contains("http"))
    }

    @Test
    fun `overpass query and parsing`() {
        val query = OverpassPoiProvider.buildQuery(PoiCategory.TRANSIT, GeoPoint(37.5663, 126.9779), 2_000.0, 40)
        // A true radius; the nearest 500 m first, so that the output limit of a dense area does not drop them.
        assertEquals(
            "[out:json][timeout:20];" +
                "(nwr[\"railway\"~\"^(station|halt)$\"](around:500,37.56630,126.97790);" +
                "nwr[\"highway\"=\"bus_stop\"](around:500,37.56630,126.97790););out center tags 40;" +
                "(nwr[\"railway\"~\"^(station|halt)$\"](around:2000,37.56630,126.97790);" +
                "nwr[\"highway\"=\"bus_stop\"](around:2000,37.56630,126.97790););out center tags 40;",
            query,
        )
        val body = """{"elements":[
            {"type":"node","id":1,"lat":37.56,"lon":126.97,"tags":{"railway":"station","name":"시청역","name:ru":"Сичхон"}},
            {"type":"way","id":2,"center":{"lat":37.57,"lon":126.98},"tags":{"highway":"bus_stop"}},
            {"type":"relation","id":3,"tags":{"railway":"station"}}]}"""
        val places = OverpassPoiProvider.parse(body)!!
        assertEquals(listOf("osm:N1", "osm:W2"), places.map { it.id })
        assertEquals("Сичхон", places[0].names.primary)
        assertEquals("Автобусная остановка", places[1].typeLabel)
        assertNull(OverpassPoiProvider.parse("""{"elements":[],"remark":"runtime error: Query timed out"}"""))
    }
}

class EndpointAndStyleLoaderTest {
    @Test
    fun `endpoint validation accepts https bases only`() {
        assertEquals(
            com.alex.rusmap.core.data.http.EndpointValidator.Result.Valid("https://nominatim.example.org/api/"),
            com.alex.rusmap.core.data.http.EndpointValidator.validate("  https://nominatim.example.org/api "),
        )
        listOf("", "ftp://x.org/", "http://insecure.example.org/", "https://user:pw@x.org/", "https://x.org/?q=1", "not a url")
            .forEach { assertTrue(com.alex.rusmap.core.data.http.EndpointValidator.validate(it) is com.alex.rusmap.core.data.http.EndpointValidator.Result.Invalid, it) }
    }

    @Test
    fun `style loader localises remote styles and reports failures`() = kotlinx.coroutines.test.runTest {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.start()
        try {
            server.enqueue(jsonResponse("""{"version":8,"sources":{},"layers":[{"id":"l","type":"symbol","layout":{"text-field":"{name}"}}]}"""))
            val loader = com.alex.rusmap.core.data.style.MapStyleLoader(testGateway())
            val borders = com.alex.rusmap.core.data.style.MapPalette.DAY.boundaries
            val ok = loader.load(server.url("/styles/liberty").toString(), LabelLanguage.RUSSIAN_WITH_LOCAL, null, borders)
            assertTrue(ok is com.alex.rusmap.core.data.style.StyleLoad.Remote && ok.json.contains("name:ru"), ok.toString())
            assertFalse(ok.json.contains(com.alex.rusmap.core.data.style.MapPalette.DAY.labels.place), "no palette: the provider's colours")
            server.enqueue(jsonResponse("""{"version":8,"sources":{},"layers":[{"id":"bg","type":"background","paint":{"background-color":"#fff"}}]}"""))
            val painted = loader.load(server.url("/styles/liberty").toString(), LabelLanguage.RUSSIAN_WITH_LOCAL, com.alex.rusmap.core.data.style.MapPalette.DAY, borders)
            assertTrue(painted is com.alex.rusmap.core.data.style.StyleLoad.Remote && painted.json.contains(com.alex.rusmap.core.data.style.MapPalette.DAY.background))
            // A style chosen by name keeps its colours, but its borders are replaced by the distinct RusMap ones.
            server.enqueue(
                jsonResponse(
                    """{"version":8,"sources":{"openmaptiles":{"type":"vector","url":"https://x.org/planet"}},"layers":[""" +
                        """{"id":"boundary_2","type":"line","source":"openmaptiles","source-layer":"boundary","paint":{"line-color":"#aaaaaa"}},""" +
                        """{"id":"road","type":"line","source":"openmaptiles","source-layer":"transportation","paint":{"line-color":"#123456"}}]}""",
                ),
            )
            val named = loader.load(server.url("/styles/positron").toString(), LabelLanguage.LOCAL, null, borders)
            assertTrue(named is com.alex.rusmap.core.data.style.StyleLoad.Remote, named.toString())
            assertTrue(named.json.contains("\"${com.alex.rusmap.core.data.style.BoundaryLayers.PREFIX}country\"") && !named.json.contains("boundary_2"), named.json)
            assertTrue(named.json.contains("#123456"), "the road keeps its colour")
            server.enqueue(jsonResponse("gone", code = 404))
            val missing = loader.load(server.url("/styles/none").toString(), LabelLanguage.LOCAL, null, borders)
            assertEquals(
                com.alex.rusmap.core.data.style.StyleLoad.Unavailable(server.url("/styles/none").toString(), com.alex.rusmap.core.domain.error.AppError.Http(404)),
                missing,
            )
        } finally {
            server.shutdown()
        }
    }
}
