package com.alex.rusmap.core.data.offline

import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.offline.MbtilesCheck
import com.alex.rusmap.core.domain.offline.MbtilesFacts
import com.alex.rusmap.core.domain.offline.TileFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Strict checks of a user-supplied MBTiles package (https://github.com/mapbox/mbtiles-spec) before RusMap uses it:
 * a `tiles` table with data, a tile format MapLibre renders (checked against the tile bytes, not only the metadata),
 * sane zoom levels and bounds, and — for vector packages — the OpenMapTiles schema, the only one RusMap can style.
 * Texts from the file are cleaned (control characters, HTML markup) and length-limited before they reach the UI.
 */
object MbtilesValidator {
    const val MAX_SIZE_BYTES = 4L * 1024 * 1024 * 1024
    private const val MAX_NAME = 100
    private const val MAX_DESCRIPTION = 500
    private const val MAX_ATTRIBUTION = 300
    private val REQUIRED_OPENMAPTILES_LAYERS = setOf("water", "transportation")
    private val json = Json { ignoreUnknownKeys = true }

    fun validate(facts: MbtilesFacts): MbtilesCheck {
        val problems = mutableListOf<String>()
        val m = facts.metadata
        if (facts.fileSizeBytes > MAX_SIZE_BYTES) problems += "пакет больше 4 ГБ"
        if (!facts.hasTilesTable) problems += "в файле нет таблицы tiles — это не пакет MBTiles"
        val declared = m["format"]
        val sniffed = sniff(facts.sampleTile)
        val format = TileFormat.fromMetadata(declared) ?: sniffed.takeIf { declared == null }
        when {
            format == null -> problems += "неподдерживаемый формат тайлов «${clean(declared, 20)}» (нужен pbf, png, jpg или webp)"
            facts.hasTilesTable && facts.sampleTile == null -> problems += "в пакете нет ни одного тайла"
            sniffed != null && sniffed != format -> problems += "тайлы не соответствуют заявленному формату ${format.key}"
            facts.sampleTile != null && sniffed == null -> problems += "тайлы повреждены или имеют неизвестный формат"
        }
        val minZoom = m["minzoom"]?.trim()?.toIntOrNull() ?: facts.tileZoomRange?.first
        val maxZoom = m["maxzoom"]?.trim()?.toIntOrNull() ?: facts.tileZoomRange?.last
        if (minZoom == null || maxZoom == null || minZoom !in 0..MAX_ZOOM || maxZoom !in 0..MAX_ZOOM || minZoom > maxZoom) {
            problems += "неверные уровни масштаба (minzoom/maxzoom)"
        }
        val boundsText = m["bounds"]
        val bounds = boundsText?.let(::parseBounds)
        if (boundsText != null && bounds == null) problems += "неверные границы пакета (bounds)"
        if (format == TileFormat.PBF) {
            val layers = vectorLayerIds(m["json"])
            if (layers == null) {
                problems += "у векторного пакета нет описания слоёв (json/vector_layers)"
            } else if (!layers.containsAll(REQUIRED_OPENMAPTILES_LAYERS)) {
                problems += "векторная схема не OpenMapTiles — RusMap умеет оформлять только её"
            }
        }
        if (problems.isNotEmpty()) return MbtilesCheck.Invalid(problems)
        return MbtilesCheck.Valid(
            name = clean(m["name"], MAX_NAME) ?: clean(facts.fallbackName, MAX_NAME) ?: "Офлайн-пакет",
            description = clean(m["description"]?.let(::stripHtml), MAX_DESCRIPTION),
            attribution = clean(m["attribution"]?.let(::stripHtml), MAX_ATTRIBUTION),
            format = format!!,
            minZoom = minZoom!!,
            maxZoom = maxZoom!!,
            bounds = bounds,
        )
    }

    /** Identifies the tile encoding from its first bytes. */
    fun sniff(bytes: ByteArray?): TileFormat? {
        if (bytes == null || bytes.size < 4) return null
        fun at(i: Int) = bytes[i].toInt() and 0xFF
        return when {
            at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47 -> TileFormat.PNG
            at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> TileFormat.JPG
            bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> TileFormat.WEBP
            // gzip-compressed vector tile, or a raw one starting with the `layers` field (3, length-delimited)
            (at(0) == 0x1F && at(1) == 0x8B) || at(0) == 0x1A -> TileFormat.PBF
            else -> null
        }
    }

    /** MBTiles order: left,bottom,right,top (west,south,east,north). */
    internal fun parseBounds(text: String): BoundingBox? {
        val v = text.split(',').map { it.trim().toDoubleOrNull() ?: return null }
        if (v.size != 4 || v.any { !it.isFinite() }) return null
        val (west, south, east, north) = v
        if (west < -180.0 || east > 180.0 || south < -90.0 || north > 90.0 || west >= east || south >= north) return null
        return runCatching { BoundingBox(south = south, west = west, north = north, east = east) }.getOrNull()
    }

    private fun vectorLayerIds(text: String?): Set<String>? {
        if (text == null || text.length > MAX_JSON_CHARS) return null
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        val layers = root["vector_layers"] as? JsonArray ?: return null
        return layers.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull }.toSet()
    }

    private fun stripHtml(text: String): String = text
        .replace(Regex("<[^>]{0,500}>"), " ")
        .replace("&copy;", "©").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ")

    private fun clean(text: String?, max: Int): String? =
        text?.filter { !it.isISOControl() }?.trim()?.take(max)?.takeIf { it.isNotEmpty() }

    private const val MAX_ZOOM = 24
    private const val MAX_JSON_CHARS = 2_000_000
}
