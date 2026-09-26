package com.alex.rusmap.core.domain.link

import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.search.TextNormalizer
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/** Parsed, validated deep link. Invalid input never reaches navigation code. */
sealed interface DeepLink {
    data class ShowPlace(val point: GeoPoint, val name: String?, val zoom: Double?) : DeepLink
    data class Route(val from: LabeledPoint?, val to: LabeledPoint, val via: List<LabeledPoint>, val mode: TravelMode) : DeepLink
    /** [near]: search around this point (`geo:<lat>,<lon>?q=…`); null means around the visible map. */
    data class Search(val query: String, val near: GeoPoint? = null) : DeepLink
    data class Invalid(val reason: String) : DeepLink
}

data class LabeledPoint(val point: GeoPoint, val label: String?)

/**
 * Handles `rusmap://place`, `rusmap://route`, `rusmap://search` and standard `geo:` URIs
 * (RFC 5870 plus the common Android `geo:0,0?q=lat,lon(label)` / `geo:0,0?q=address` forms).
 */
object DeepLinkParser {
    const val SCHEME = "rusmap"
    private const val MAX_VIA = 3
    private const val MAX_LABEL = 200
    private val qCoordinates = Regex("""^\s*([+-]?\d+(?:\.\d+)?)\s*,\s*([+-]?\d+(?:\.\d+)?)\s*(?:\((.*)\))?\s*$""")

    fun parse(uri: String): DeepLink {
        if (uri.length > 4096) return DeepLink.Invalid("слишком длинная ссылка")
        val scheme = uri.substringBefore(':', "").lowercase(Locale.ROOT)
        return when (scheme) {
            SCHEME -> parseRusMap(uri)
            "geo" -> parseGeo(uri)
            else -> DeepLink.Invalid("неподдерживаемая схема")
        }
    }

    private fun parseRusMap(uri: String): DeepLink {
        // Hand-written and third-party links separate stops with a raw «|», which java.net.URI rejects (RusMap's own
        // links encode it as %7C): the whole link was refused as «неверный формат ссылки».
        val parsed = runCatching { URI(uri.replace("|", "%7C")) }.getOrNull() ?: return DeepLink.Invalid("неверный формат ссылки")
        val params = queryParams(parsed.rawQuery)
        return when (parsed.host?.lowercase(Locale.ROOT)) {
            "place" -> {
                val point = point(params["lat"], params["lon"]) ?: return DeepLink.Invalid("неверные координаты")
                DeepLink.ShowPlace(point, label(params["name"]), params["z"]?.toDoubleOrNull()?.coerceIn(1.0, 20.0))
            }
            "route" -> {
                val to = labeledPoint(params["to"], params["toName"]) ?: return DeepLink.Invalid("не указан пункт назначения")
                val from = params["from"]?.let { labeledPoint(it, params["fromName"]) ?: return DeepLink.Invalid("неверная точка отправления") }
                val viaRaw = params["via"]?.split('|')?.filter { it.isNotBlank() }.orEmpty()
                if (viaRaw.size > MAX_VIA) return DeepLink.Invalid("слишком много промежуточных точек")
                val via = viaRaw.map { labeledPoint(it, null) ?: return DeepLink.Invalid("неверная промежуточная точка") }
                val mode = when (params["mode"]?.lowercase(Locale.ROOT)) {
                    null, "", "car", "drive", "driving" -> TravelMode.CAR
                    "walk", "foot", "walking" -> TravelMode.WALK
                    "bike", "bicycle", "cycling" -> TravelMode.BIKE
                    "transit" -> TravelMode.TRANSIT
                    else -> return DeepLink.Invalid("неизвестный способ передвижения")
                }
                DeepLink.Route(from, to, via, mode)
            }
            "search" -> {
                val q = params["q"]?.let { TextNormalizer.sanitizeQuery(it) }.orEmpty()
                if (q.isEmpty()) DeepLink.Invalid("пустой запрос") else DeepLink.Search(q)
            }
            else -> DeepLink.Invalid("неизвестный тип ссылки")
        }
    }

    private fun parseGeo(uri: String): DeepLink {
        val body = uri.substringAfter(':')
        val path = body.substringBefore('?')
        val params = queryParams(body.substringAfter('?', ""))
        val coords = path.substringBefore(';').split(',')
        val base = if (coords.size >= 2) point(coords[0], coords[1]) else null
        val zoom = params["z"]?.toDoubleOrNull()?.coerceIn(1.0, 20.0)
        val q = params["q"]
        if (!q.isNullOrBlank()) {
            val m = qCoordinates.matchEntire(q)
            if (m != null) {
                val p = point(m.groupValues[1], m.groupValues[2]) ?: return DeepLink.Invalid("неверные координаты")
                return DeepLink.ShowPlace(p, label(m.groupValues[3].ifBlank { null }), zoom)
            }
            val query = TextNormalizer.sanitizeQuery(q)
            // `geo:0,0?q=…` has no location; `geo:<lat>,<lon>?q=…` asks for the query around that point.
            val near = base?.takeUnless { it.latitude == 0.0 && it.longitude == 0.0 }
            if (query.isNotEmpty()) return DeepLink.Search(query, near)
        }
        if (base == null) return DeepLink.Invalid("неверные координаты")
        if (base.latitude == 0.0 && base.longitude == 0.0 && q.isNullOrBlank()) {
            return DeepLink.Invalid("не указано место")
        }
        return DeepLink.ShowPlace(base, null, zoom)
    }

    private fun labeledPoint(value: String?, name: String?): LabeledPoint? {
        val parts = value?.split(',') ?: return null
        if (parts.size != 2) return null
        val p = point(parts[0], parts[1]) ?: return null
        return LabeledPoint(p, label(name))
    }

    private fun point(lat: String?, lon: String?): GeoPoint? {
        val la = lat?.trim()?.toDoubleOrNull() ?: return null
        val lo = lon?.trim()?.toDoubleOrNull() ?: return null
        return if (GeoPoint.isValid(la, lo)) GeoPoint(la, lo) else null
    }

    private fun label(value: String?): String? =
        value?.let { TextNormalizer.sanitizeQuery(it, MAX_LABEL) }?.takeIf { it.isNotEmpty() }

    private fun queryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        return rawQuery.split('&').mapNotNull { pair ->
            if (pair.isEmpty()) return@mapNotNull null
            val key = decode(pair.substringBefore('=')) ?: return@mapNotNull null
            val value = decode(pair.substringAfter('=', "")) ?: return@mapNotNull null
            key to value
        }.toMap()
    }

    private fun decode(value: String): String? =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8) }.getOrNull()
}

/** Builds links that [DeepLinkParser] understands, plus interoperable web/geo links for sharing. */
object DeepLinkBuilder {
    private fun enc(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
    private fun coord(value: Double) = "%.6f".format(Locale.ROOT, value).trimEnd('0').trimEnd('.')
    private fun pair(p: GeoPoint) = "${coord(p.latitude)},${coord(p.longitude)}"

    fun place(point: GeoPoint, name: String?, zoom: Int? = 17): String = buildString {
        append("${DeepLinkParser.SCHEME}://place?lat=${coord(point.latitude)}&lon=${coord(point.longitude)}")
        if (!name.isNullOrBlank()) append("&name=${enc(name)}")
        if (zoom != null) append("&z=$zoom")
    }

    fun route(from: LabeledPoint?, to: LabeledPoint, via: List<LabeledPoint>, mode: TravelMode): String = buildString {
        append("${DeepLinkParser.SCHEME}://route?")
        val params = mutableListOf<String>()
        if (from != null) {
            params += "from=${pair(from.point)}"
            from.label?.let { params += "fromName=${enc(it)}" }
        }
        params += "to=${pair(to.point)}"
        to.label?.let { params += "toName=${enc(it)}" }
        if (via.isNotEmpty()) params += "via=${via.joinToString("|") { pair(it.point) }.let(::enc)}"
        params += "mode=" + when (mode) {
            TravelMode.CAR -> "car"
            TravelMode.WALK -> "walk"
            TravelMode.BIKE -> "bike"
            TravelMode.TRANSIT -> "transit"
        }
        append(params.joinToString("&"))
    }

    fun geo(point: GeoPoint, label: String?): String = buildString {
        append("geo:${pair(point)}?q=${pair(point)}")
        if (!label.isNullOrBlank()) append(enc("($label)"))
    }

    fun openStreetMap(point: GeoPoint, zoom: Int = 17): String =
        "https://www.openstreetmap.org/?mlat=${coord(point.latitude)}&mlon=${coord(point.longitude)}" +
            "#map=$zoom/${coord(point.latitude)}/${coord(point.longitude)}"
}
