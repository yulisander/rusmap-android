package com.alex.rusmap.core.data.gpx

import com.alex.rusmap.core.domain.model.GeoPoint
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Locale
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory

data class GpxWaypoint(val point: GeoPoint, val name: String?, val description: String?, val timeMillis: Long?)

/** A GPX track (all segments joined) or route (`rte`), as an ordered polyline. */
data class GpxTrack(val name: String?, val description: String?, val points: List<GeoPoint>)

data class GpxDocument(val waypoints: List<GpxWaypoint>, val tracks: List<GpxTrack>)

sealed interface GpxParseResult {
    data class Valid(val document: GpxDocument, val skippedTracks: Int) : GpxParseResult
    data class Invalid(val problems: List<String>) : GpxParseResult
}

/**
 * Strict GPX 1.0/1.1 reader and GPX 1.1 writer for favourites (waypoints) and saved routes (tracks).
 *
 * Safety: documents containing a DOCTYPE or entity declarations are refused before parsing, so neither external
 * entities (XXE) nor entity expansion ("billion laughs") can happen, whatever the platform's XML parser supports; the
 * parser is additionally configured for secure processing where available. Size, counts and text lengths are limited,
 * coordinates must be finite and in range, and nothing is imported from an invalid file.
 */
object GpxCodec {
    const val MAX_BYTES = 10L * 1024 * 1024
    const val MAX_WAYPOINTS = 5_000
    const val MAX_TRACKS = 1_000
    const val MAX_POINTS = 200_000
    const val MAX_TEXT = 500
    private const val MAX_PROBLEMS = 10
    private val NAMESPACES = setOf("http://www.topografix.com/GPX/1/1", "http://www.topografix.com/GPX/1/0", "")

    fun parse(text: String): GpxParseResult {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            return GpxParseResult.Invalid(listOf("файл больше ${MAX_BYTES / 1024 / 1024} МБ"))
        }
        if (DECLARATIONS.containsMatchIn(text)) {
            return GpxParseResult.Invalid(listOf("файл содержит DOCTYPE или объявления сущностей — такие файлы не принимаются"))
        }
        val handler = Handler()
        try {
            newParser().parse(InputSource(StringReader(text)), handler)
        } catch (e: LimitExceeded) {
            return GpxParseResult.Invalid(listOf(e.message.orEmpty()))
        } catch (_: SAXException) {
            return GpxParseResult.Invalid(listOf("файл не является корректным XML"))
        } catch (_: ParserConfigurationException) {
            return GpxParseResult.Invalid(listOf("не удалось подготовить разбор XML"))
        }
        if (!handler.sawGpxRoot) return GpxParseResult.Invalid(listOf("это не файл GPX (нет элемента gpx)"))
        if (handler.problems.isNotEmpty()) return GpxParseResult.Invalid(handler.problems.take(MAX_PROBLEMS))
        return GpxParseResult.Valid(GpxDocument(handler.waypoints, handler.tracks), handler.skippedTracks)
    }

    fun write(document: GpxDocument, creator: String, timeMillis: Long): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        append("""<gpx version="1.1" creator="""").append(escape(creator)).append('"')
        append(""" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        append("  <metadata><time>").append(Instant.ofEpochMilli(timeMillis)).append("</time></metadata>\n")
        document.waypoints.forEach { w ->
            append("  <wpt ").append(coordinates(w.point)).append('>')
            w.timeMillis?.let { append("<time>").append(Instant.ofEpochMilli(it)).append("</time>") }
            w.name?.let { append("<name>").append(escape(it)).append("</name>") }
            w.description?.let { append("<desc>").append(escape(it)).append("</desc>") }
            append("</wpt>\n")
        }
        document.tracks.forEach { t ->
            append("  <trk>")
            t.name?.let { append("<name>").append(escape(it)).append("</name>") }
            t.description?.let { append("<desc>").append(escape(it)).append("</desc>") }
            append("<trkseg>\n")
            t.points.forEach { append("    <trkpt ").append(coordinates(it)).append("/>\n") }
            append("  </trkseg></trk>\n")
        }
        append("</gpx>\n")
    }

    private val DECLARATIONS = Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE)

    private fun coordinates(p: GeoPoint) =
        """lat="${"%.7f".format(Locale.ROOT, p.latitude)}" lon="${"%.7f".format(Locale.ROOT, p.longitude)}""""

    private fun escape(text: String) = cleanText(text).orEmpty()
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    /** Trims, drops control characters and limits the length (null for blank text). */
    internal fun cleanText(raw: String?): String? =
        raw?.filter { !it.isISOControl() || it == '\n' }?.trim()?.take(MAX_TEXT)?.takeIf { it.isNotEmpty() }

    private fun newParser() = SAXParserFactory.newInstance().apply {
        isNamespaceAware = true
        isValidating = false
        listOf(
            "http://javax.xml.XMLConstants/feature/secure-processing" to true,
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
            "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
        ).forEach { (feature, value) -> runCatching { setFeature(feature, value) } }
    }.newSAXParser()

    private class LimitExceeded(message: String) : SAXException(message)

    private class Handler : DefaultHandler() {
        val waypoints = mutableListOf<GpxWaypoint>()
        val tracks = mutableListOf<GpxTrack>()
        val problems = mutableListOf<String>()
        var sawGpxRoot = false
        var skippedTracks = 0

        private val path = ArrayDeque<String>()
        private val text = StringBuilder()
        private var totalPoints = 0
        private var waypointElements = 0

        // Current waypoint / track under construction.
        private var wptPoint: GeoPoint? = null
        private var wptName: String? = null
        private var wptDesc: String? = null
        private var wptTime: Long? = null
        private var trackPoints: MutableList<GeoPoint>? = null
        private var trackName: String? = null
        private var trackDesc: String? = null

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            val name = localName.ifEmpty { qName.substringAfter(':') }
            val parent = path.lastOrNull()
            if (parent == null) {
                if (name != "gpx" || uri !in NAMESPACES) throw LimitExceeded("это не файл GPX (корневой элемент «$qName»)")
                sawGpxRoot = true
            }
            path.addLast(name)
            text.setLength(0)
            when {
                name == "wpt" && parent == "gpx" -> {
                    if (waypoints.size >= MAX_WAYPOINTS) throw LimitExceeded("слишком много точек (больше $MAX_WAYPOINTS)")
                    wptPoint = point(attributes, "точка ${++waypointElements}")
                    wptName = null
                    wptDesc = null
                    wptTime = null
                }
                (name == "trk" || name == "rte") && parent == "gpx" -> {
                    if (tracks.size + skippedTracks >= MAX_TRACKS) throw LimitExceeded("слишком много треков (больше $MAX_TRACKS)")
                    trackPoints = mutableListOf()
                    trackName = null
                    trackDesc = null
                }
                (name == "trkpt" && parent == "trkseg") || (name == "rtept" && parent == "rte") -> {
                    if (++totalPoints > MAX_POINTS) throw LimitExceeded("слишком много точек треков (больше $MAX_POINTS)")
                    val label = "трек ${tracks.size + skippedTracks + 1}, точка ${trackPoints?.size?.plus(1) ?: 1}"
                    point(attributes, label)?.let { trackPoints?.add(it) }
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (text.length < MAX_TEXT * 2) text.appendRange(ch, start, start + minOf(length, MAX_TEXT * 2 - text.length))
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val name = localName.ifEmpty { qName.substringAfter(':') }
            val value = text.toString()
            path.removeLastOrNull()
            val parent = path.lastOrNull()
            when {
                parent == "wpt" && name == "name" -> wptName = cleanText(value)
                parent == "wpt" && name == "desc" -> wptDesc = cleanText(value)
                parent == "wpt" && name == "time" -> wptTime = parseTime(value)
                (parent == "trk" || parent == "rte") && name == "name" -> trackName = cleanText(value)
                (parent == "trk" || parent == "rte") && name == "desc" -> trackDesc = cleanText(value)
                name == "wpt" && parent == "gpx" -> wptPoint?.let { waypoints += GpxWaypoint(it, wptName, wptDesc, wptTime) }
                (name == "trk" || name == "rte") && parent == "gpx" -> {
                    val points = trackPoints.orEmpty()
                    if (points.size >= 2) tracks += GpxTrack(trackName, trackDesc, points.toList()) else skippedTracks++
                    trackPoints = null
                }
            }
            text.setLength(0)
        }

        private fun point(attributes: Attributes, label: String): GeoPoint? {
            val lat = attributes.getValue("lat")?.trim()?.toDoubleOrNull()
            val lon = attributes.getValue("lon")?.trim()?.toDoubleOrNull()
            if (lat == null || lon == null || !GeoPoint.isValid(lat, lon)) {
                if (problems.size < MAX_PROBLEMS) problems += "$label: неверные координаты"
                return null
            }
            return GeoPoint(lat, lon)
        }

        private fun parseTime(value: String): Long? = try {
            Instant.parse(value.trim()).toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
