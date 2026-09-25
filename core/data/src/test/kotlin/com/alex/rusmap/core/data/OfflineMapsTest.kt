package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.offline.MbtilesValidator
import com.alex.rusmap.core.data.offline.OfflineStyles
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.offline.MbtilesCheck
import com.alex.rusmap.core.domain.offline.MbtilesFacts
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.offline.TileFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineMapsTest {
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val gzip = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00)
    private val openMapTilesJson = """{"vector_layers":[{"id":"water"},{"id":"transportation"},{"id":"building"}]}"""

    private fun facts(
        metadata: Map<String, String> = mapOf("name" to "Сеул", "format" to "png", "minzoom" to "5", "maxzoom" to "14"),
        sample: ByteArray? = png,
        hasTiles: Boolean = true,
        zooms: IntRange? = null,
        size: Long = 1_000,
    ) = MbtilesFacts(metadata, hasTiles, zooms, sample, size, "seoul")

    private fun problems(f: MbtilesFacts) = assertIs<MbtilesCheck.Invalid>(MbtilesValidator.validate(f)).problems

    @Test
    fun `a raster package is accepted with cleaned metadata`() {
        val valid = assertIs<MbtilesCheck.Valid>(
            MbtilesValidator.validate(
                facts(
                    mapOf(
                        "name" to "  Сеул\u0007 центр ",
                        "format" to "PNG",
                        "minzoom" to "5",
                        "maxzoom" to "14",
                        "bounds" to "126.8,37.4,127.2,37.7",
                        "attribution" to """<a href="https://www.openstreetmap.org/copyright">&copy; OpenStreetMap contributors</a>""",
                    ),
                ),
            ),
        )
        assertEquals("Сеул центр", valid.name)
        assertEquals(TileFormat.PNG, valid.format)
        assertEquals(5..14, valid.minZoom..valid.maxZoom)
        assertEquals(BoundingBox(south = 37.4, west = 126.8, north = 37.7, east = 127.2), valid.bounds)
        assertEquals("© OpenStreetMap contributors", valid.attribution, "markup is removed, text kept")
    }

    @Test
    fun `missing metadata falls back to the file name and the tiles' zoom range`() {
        val valid = assertIs<MbtilesCheck.Valid>(MbtilesValidator.validate(facts(metadata = emptyMap(), zooms = 3..9)))
        assertEquals("seoul", valid.name)
        assertEquals(TileFormat.PNG, valid.format, "format sniffed from the tile when metadata has none")
        assertEquals(3, valid.minZoom)
        assertNull(valid.attribution)
    }

    @Test
    fun `structural problems are all reported`() {
        assertTrue(problems(facts(hasTiles = false, sample = null)).any { it.contains("нет таблицы tiles") })
        assertTrue(problems(facts(sample = null)).any { it.contains("нет ни одного тайла") })
        assertTrue(problems(facts(size = MbtilesValidator.MAX_SIZE_BYTES + 1)).any { it.contains("4 ГБ") })
        assertTrue(problems(facts(metadata = mapOf("format" to "tiff", "minzoom" to "1", "maxzoom" to "2"))).any { it.contains("неподдерживаемый формат") })
        assertTrue(problems(facts(metadata = mapOf("format" to "jpg", "minzoom" to "1", "maxzoom" to "2"))).any { it.contains("не соответствуют") })
        assertTrue(problems(facts(metadata = mapOf("format" to "png", "minzoom" to "9", "maxzoom" to "3"))).any { it.contains("масштаба") })
        assertTrue(problems(facts(metadata = mapOf("format" to "png", "minzoom" to "1", "maxzoom" to "2", "bounds" to "200,0,10,10"))).any { it.contains("границы") })
        assertTrue(problems(facts(sample = byteArrayOf(1, 2, 3, 4, 5))).any { it.contains("повреждены") })
    }

    @Test
    fun `vector packages must use the OpenMapTiles schema`() {
        val base = mapOf("format" to "pbf", "minzoom" to "0", "maxzoom" to "14")
        assertIs<MbtilesCheck.Valid>(MbtilesValidator.validate(facts(base + ("json" to openMapTilesJson), sample = gzip)))
        assertTrue(problems(facts(base, sample = gzip)).any { it.contains("описания слоёв") })
        val other = """{"vector_layers":[{"id":"roads"},{"id":"lakes"}]}"""
        assertTrue(problems(facts(base + ("json" to other), sample = gzip)).any { it.contains("OpenMapTiles") })
    }

    @Test
    fun `tile formats are recognised from their first bytes`() {
        assertEquals(TileFormat.PNG, MbtilesValidator.sniff(png))
        assertEquals(TileFormat.JPG, MbtilesValidator.sniff(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals(TileFormat.WEBP, MbtilesValidator.sniff("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)))
        assertEquals(TileFormat.PBF, MbtilesValidator.sniff(gzip))
        assertEquals(TileFormat.PBF, MbtilesValidator.sniff(byteArrayOf(0x1A, 0x10, 0x0A, 0x05)))
        assertNull(MbtilesValidator.sniff(byteArrayOf(1, 2)))
    }

    private val pkg = OfflinePackage("p1", "Сеул", null, null, TileFormat.PNG, 5, 14, null, 1_000, 0)
    private val json = Json

    @Test
    fun `raster style reads tiles through the mbtiles file source`() {
        val style = json.parseToJsonElement(OfflineStyles.raster(pkg, "/data/p1.mbtiles", dark = false)).jsonObject
        val source = style.getValue("sources").jsonObject.getValue(OfflineStyles.SOURCE_ID).jsonObject
        assertEquals("raster", source.getValue("type").jsonPrimitive.content)
        assertEquals("mbtiles:///data/p1.mbtiles", source.getValue("url").jsonPrimitive.content)
        assertEquals(listOf("background", "offline-raster"), style.getValue("layers").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        assertFailsWith<IllegalArgumentException> { OfflineStyles.mbtilesUrl("relative/p1.mbtiles") }
    }

    @Test
    fun `vector packages keep the regular style or get a minimal one`() {
        val regular = """{"version":8,"glyphs":"https://x/{fontstack}/{range}.pbf","sources":{"openmaptiles":{"type":"vector","url":"https://tiles.openfreemap.org/planet"}},"layers":[{"id":"water","type":"fill","source":"openmaptiles","source-layer":"water"}]}"""
        val patched = json.parseToJsonElement(OfflineStyles.vectorFromStyle(regular, "openmaptiles", "/data/p1.mbtiles")!!).jsonObject
        assertEquals("mbtiles:///data/p1.mbtiles", patched.getValue("sources").jsonObject.getValue("openmaptiles").jsonObject.getValue("url").jsonPrimitive.content)
        assertEquals(1, patched.getValue("layers").jsonArray.size, "layers are kept")
        assertNull(OfflineStyles.vectorFromStyle(regular, "missing", "/data/p1.mbtiles"))
        assertNull(OfflineStyles.vectorFromStyle("not json", "openmaptiles", "/data/p1.mbtiles"))

        val minimal = json.parseToJsonElement(OfflineStyles.vectorMinimal(pkg.copy(format = TileFormat.PBF), "/data/p1.mbtiles", dark = true)).jsonObject
        val layers = minimal.getValue("layers").jsonArray.map { it.jsonObject }
        assertTrue(layers.none { it.getValue("type").jsonPrimitive.content == "symbol" }, "no labels: fonts may be unavailable offline")
        assertTrue(layers.any { it["source-layer"]?.jsonPrimitive?.content == "transportation" })
        assertTrue(minimal["glyphs"] == null)
    }
}
