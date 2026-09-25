package com.alex.rusmap.core.data.transfer

import com.alex.rusmap.core.domain.geo.PolylineCodec
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.PlaceSnapshot
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.transfer.UserDataBundle
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

@Serializable
internal data class ExportFileDto(
    val format: String,
    val version: Int,
    val exportedAt: String,
    val app: AppInfoDto,
    val favoriteGroups: List<GroupDto>,
    val favorites: List<FavoriteDto>,
    val shortcuts: List<ShortcutDto>,
    val searchHistory: List<SearchDto>,
    val routeHistory: List<RouteDto>,
)

@Serializable internal data class AppInfoDto(val id: String, val version: String)

@Serializable
internal data class GroupDto(
    val id: Long, val name: String, val color: String, val icon: String, val sortOrder: Int, val createdAt: Long,
)

@Serializable
internal data class FavoriteDto(
    val id: Long,
    val groupId: Long?,
    val title: String,
    val note: String,
    val lat: Double,
    val lon: Double,
    val address: String?,
    val typeLabel: String?,
    val sourceId: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
internal data class ShortcutDto(
    val kind: String, val title: String, val lat: Double, val lon: Double, val address: String?, val updatedAt: Long,
)

@Serializable
internal data class SnapshotDto(val placeId: String?, val title: String, val lat: Double, val lon: Double, val address: String?)

@Serializable internal data class SearchDto(val query: String, val place: SnapshotDto?, val createdAt: Long)

@Serializable internal data class EndpointDto(val label: String, val lat: Double, val lon: Double)

@Serializable
internal data class RouteDto(
    val origin: EndpointDto,
    val destination: EndpointDto,
    val via: List<EndpointDto>,
    val mode: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val geometry: String?,
    val createdAt: Long,
)

/** Outcome of reading an export file. Error messages are Russian and user-facing. */
sealed interface ImportParseResult {
    data class Valid(val bundle: UserDataBundle, val exportedAt: String, val appVersion: String) : ImportParseResult
    data class Invalid(val errors: List<String>) : ImportParseResult
}

/**
 * Versioned JSON format for user data (`format = "rusmap-user-data"`, `version = 1`).
 * Reading is strict: unknown fields, unsupported versions, out-of-range values, dangling references
 * and oversized content are rejected with explicit messages; nothing is partially imported.
 */
object UserDataJson {
    const val FORMAT = "rusmap-user-data"
    const val VERSION = 1
    const val MAX_FILE_BYTES = 5L * 1024 * 1024
    const val MAX_GROUPS = 200
    const val MAX_FAVORITES = 5000
    const val MAX_SEARCH_HISTORY = 1000
    const val MAX_ROUTE_HISTORY = 500
    private const val MAX_ERRORS = 20
    private const val MIN_TIMESTAMP = 946_684_800_000L // 2000-01-01T00:00:00Z

    private val writer = Json { prettyPrint = true; encodeDefaults = true; explicitNulls = true }
    private val strictReader = Json { ignoreUnknownKeys = false; explicitNulls = true; isLenient = false }
    private val headerReader = Json { ignoreUnknownKeys = true }

    fun encode(bundle: UserDataBundle, exportedAt: Instant, appVersion: String): String {
        val dto = ExportFileDto(
            format = FORMAT,
            version = VERSION,
            exportedAt = exportedAt.toString(),
            app = AppInfoDto("com.alex.rusmap", appVersion),
            favoriteGroups = bundle.groups.map { GroupDto(it.id, it.name, it.color.key, it.icon.key, it.sortOrder, it.createdAt) },
            favorites = bundle.favorites.map {
                FavoriteDto(
                    it.id, it.groupId, it.title, it.note, it.location.latitude, it.location.longitude,
                    it.address, it.typeLabel, it.sourceId, it.createdAt, it.updatedAt,
                )
            },
            shortcuts = bundle.shortcuts.map {
                ShortcutDto(it.kind.key, it.title, it.location.latitude, it.location.longitude, it.address, it.updatedAt)
            },
            searchHistory = bundle.searchHistory.map { entry ->
                SearchDto(
                    entry.query,
                    entry.place?.let { SnapshotDto(it.placeId, it.title, it.location.latitude, it.location.longitude, it.address) },
                    entry.createdAt,
                )
            },
            routeHistory = bundle.routeHistory.map { r ->
                RouteDto(
                    origin = r.origin.toDto(),
                    destination = r.destination.toDto(),
                    via = r.via.map { it.toDto() },
                    mode = modeKey(r.mode),
                    distanceMeters = r.distanceMeters,
                    durationSeconds = r.durationSeconds,
                    geometry = r.geometryPolyline6,
                    createdAt = r.createdAt,
                )
            },
        )
        return writer.encodeToString(ExportFileDto.serializer(), dto)
    }

    fun decode(text: String, nowMillis: Long = System.currentTimeMillis()): ImportParseResult {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_FILE_BYTES) {
            return ImportParseResult.Invalid(listOf("Файл слишком большой (максимум 5 МБ)."))
        }
        val root = try {
            headerReader.parseToJsonElement(text) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return ImportParseResult.Invalid(listOf("Файл повреждён или не является JSON."))

        val format = root["format"]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
        if (format != FORMAT) return ImportParseResult.Invalid(listOf("Это не файл экспорта RusMap."))
        val version = root["version"]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
        if (version != VERSION) {
            return ImportParseResult.Invalid(listOf("Версия файла ${version ?: "?"} не поддерживается (поддерживается $VERSION)."))
        }
        val dto = try {
            strictReader.decodeFromJsonElement<ExportFileDto>(root)
        } catch (e: SerializationException) {
            return ImportParseResult.Invalid(listOf("Структура файла не соответствует формату версии $VERSION: ${describe(e)}"))
        } catch (e: IllegalArgumentException) {
            return ImportParseResult.Invalid(listOf("Структура файла не соответствует формату версии $VERSION: ${describe(e)}"))
        }
        val errors = mutableListOf<String>()
        val bundle = validate(dto, nowMillis, errors)
        return if (errors.isEmpty()) {
            ImportParseResult.Valid(bundle, dto.exportedAt, dto.app.version)
        } else {
            ImportParseResult.Invalid(errors.take(MAX_ERRORS) + if (errors.size > MAX_ERRORS) listOf("… и ещё ${errors.size - MAX_ERRORS}") else emptyList())
        }
    }

    private fun describe(e: Exception): String {
        val msg = e.message.orEmpty()
        val key = Regex("""key '([^']{1,60})'""").find(msg)?.groupValues?.get(1)
            ?: Regex("""Field '([^']{1,60})'""").find(msg)?.groupValues?.get(1)
        return when {
            msg.contains("Encountered an unknown key") && key != null -> "неизвестное поле «$key»"
            msg.contains("missing") && key != null -> "отсутствует поле «$key»"
            key != null -> "неверное значение поля «$key»"
            else -> "неверный тип или формат значения"
        }
    }

    private fun validate(dto: ExportFileDto, now: Long, errors: MutableList<String>): UserDataBundle {
        fun err(message: String) {
            errors += message
        }
        fun checkTime(path: String, t: Long) {
            if (t < MIN_TIMESTAMP || t > now + 86_400_000L) err("$path: недопустимая дата.")
        }
        fun checkText(path: String, value: String?, max: Int, required: Boolean) {
            when {
                value == null -> if (required) err("$path: пустое значение.")
                required && value.isBlank() -> err("$path: пустое значение.")
                value.length > max -> err("$path: слишком длинный текст (максимум $max символов).")
                value.any { it.isISOControl() && it != '\n' && it != '\t' } -> err("$path: недопустимые символы.")
            }
        }
        fun point(path: String, lat: Double, lon: Double): GeoPoint? =
            if (GeoPoint.isValid(lat, lon)) GeoPoint(lat, lon) else null.also { err("$path: неверные координаты.") }

        if (dto.favoriteGroups.size > MAX_GROUPS) err("Слишком много групп (максимум $MAX_GROUPS).")
        if (dto.favorites.size > MAX_FAVORITES) err("Слишком много мест (максимум $MAX_FAVORITES).")
        if (dto.searchHistory.size > MAX_SEARCH_HISTORY) err("Слишком длинная история поиска (максимум $MAX_SEARCH_HISTORY).")
        if (dto.routeHistory.size > MAX_ROUTE_HISTORY) err("Слишком длинная история маршрутов (максимум $MAX_ROUTE_HISTORY).")
        if (errors.isNotEmpty()) return UserDataBundle.EMPTY

        val groupIds = mutableSetOf<Long>()
        val groups = dto.favoriteGroups.mapIndexedNotNull { i, g ->
            val path = "Группа №${i + 1}"
            if (g.id <= 0 || !groupIds.add(g.id)) err("$path: неверный или повторяющийся идентификатор.")
            checkText("$path, название", g.name, 60, required = true)
            val color = GroupColor.fromKey(g.color) ?: null.also { err("$path: неизвестный цвет «${g.color.take(20)}».") }
            val icon = GroupIcon.fromKey(g.icon) ?: null.also { err("$path: неизвестный значок «${g.icon.take(20)}».") }
            checkTime(path, g.createdAt)
            if (color == null || icon == null) null else FavoriteGroup(g.id, g.name.trim(), color, icon, g.sortOrder, g.createdAt)
        }

        val favoriteIds = mutableSetOf<Long>()
        val favorites = dto.favorites.mapIndexedNotNull { i, f ->
            val path = "Место №${i + 1}"
            if (f.id <= 0 || !favoriteIds.add(f.id)) err("$path: неверный или повторяющийся идентификатор.")
            if (f.groupId != null && f.groupId !in groupIds) err("$path: ссылка на несуществующую группу.")
            checkText("$path, название", f.title, 200, required = true)
            checkText("$path, заметка", f.note, 2000, required = false)
            checkText("$path, адрес", f.address, 500, required = false)
            checkText("$path, тип", f.typeLabel, 100, required = false)
            checkText("$path, источник", f.sourceId, 100, required = false)
            checkTime(path, f.createdAt)
            checkTime(path, f.updatedAt)
            point(path, f.lat, f.lon)?.let {
                FavoritePlace(f.id, f.groupId, f.title.trim(), f.note, it, f.address, f.typeLabel, f.sourceId, f.createdAt, f.updatedAt)
            }
        }

        val kinds = mutableSetOf<ShortcutKind>()
        val shortcuts = dto.shortcuts.mapIndexedNotNull { i, s ->
            val path = "Ярлык №${i + 1}"
            val kind = ShortcutKind.fromKey(s.kind)
            if (kind == null) err("$path: неизвестный тип «${s.kind.take(20)}».")
            else if (!kinds.add(kind)) err("$path: повторяющийся ярлык.")
            checkText("$path, название", s.title, 60, required = true)
            checkText("$path, адрес", s.address, 500, required = false)
            checkTime(path, s.updatedAt)
            val p = point(path, s.lat, s.lon)
            if (kind == null || p == null) null else Shortcut(kind, s.title.trim(), p, s.address, s.updatedAt)
        }

        val searches = dto.searchHistory.mapIndexedNotNull { i, s ->
            val path = "Запрос №${i + 1}"
            checkText(path, s.query, 200, required = true)
            checkTime(path, s.createdAt)
            val snapshot = s.place?.let { snap ->
                checkText("$path, место", snap.title, 200, required = true)
                checkText("$path, адрес", snap.address, 500, required = false)
                checkText("$path, идентификатор", snap.placeId, 100, required = false)
                point(path, snap.lat, snap.lon)?.let { PlaceSnapshot(snap.placeId, snap.title, it, snap.address) }
            }
            if (s.place != null && snapshot == null) null else SearchHistoryEntry(0, s.query.trim(), snapshot, s.createdAt)
        }

        val routes = dto.routeHistory.mapIndexedNotNull { i, r ->
            val path = "Маршрут №${i + 1}"
            val mode = modeFromKey(r.mode) ?: null.also { err("$path: неизвестный способ передвижения.") }
            if (r.via.size > 3) err("$path: слишком много промежуточных точек.")
            if (!r.distanceMeters.isFinite() || r.distanceMeters < 0 || r.distanceMeters > 50_000_000) err("$path: неверное расстояние.")
            if (!r.durationSeconds.isFinite() || r.durationSeconds < 0 || r.durationSeconds > 30 * 86_400.0) err("$path: неверная длительность.")
            checkTime(path, r.createdAt)
            r.geometry?.let { g ->
                if (g.length > 200_000 || runCatching { PolylineCodec.decode(g, 6) }.isFailure) err("$path: повреждённая геометрия.")
            }
            fun endpoint(label: String, e: EndpointDto): Waypoint? {
                checkText("$path, $label", e.label, 200, required = true)
                return point("$path, $label", e.lat, e.lon)?.let { Waypoint(it, e.label.trim()) }
            }
            val origin = endpoint("начало", r.origin)
            val destination = endpoint("конец", r.destination)
            val via = r.via.mapNotNull { endpoint("промежуточная точка", it) }
            if (mode == null || origin == null || destination == null || via.size != r.via.size) {
                null
            } else {
                RouteHistoryEntry(0, origin, destination, via, mode, r.distanceMeters, r.durationSeconds, r.geometry, r.createdAt)
            }
        }
        return UserDataBundle(groups, favorites, shortcuts, searches, routes)
    }

    private fun Waypoint.toDto() = EndpointDto(label, point.latitude, point.longitude)

    fun modeKey(mode: TravelMode): String = when (mode) {
        TravelMode.CAR -> "car"
        TravelMode.WALK -> "walk"
        TravelMode.BIKE -> "bike"
        TravelMode.TRANSIT -> "transit"
    }

    fun modeFromKey(key: String): TravelMode? = when (key) {
        "car" -> TravelMode.CAR
        "walk" -> TravelMode.WALK
        "bike" -> TravelMode.BIKE
        "transit" -> TravelMode.TRANSIT
        else -> null
    }
}
