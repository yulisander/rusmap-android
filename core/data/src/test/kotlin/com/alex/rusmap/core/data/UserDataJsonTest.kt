package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.transfer.ImportParseResult
import com.alex.rusmap.core.data.transfer.UserDataJson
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
import org.junit.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class UserDataJsonTest {
    private val t = 1_758_800_000_000L
    private val now = t + 1000
    private val a = GeoPoint(37.5547, 126.9707)
    private val b = GeoPoint(37.5663, 126.9779)

    private val bundle = UserDataBundle(
        groups = listOf(FavoriteGroup(1, "Кафе", GroupColor.ORANGE, GroupIcon.CAFE, 0, t)),
        favorites = listOf(
            FavoritePlace(10, 1, "Кофейня «Утро»", "латте\nбез сахара", a, "Сеул", "Кафе", "osm:N1", t, t),
            FavoritePlace(11, null, "서울역", "", b, null, null, null, t, t),
        ),
        shortcuts = listOf(Shortcut(ShortcutKind.HOME, "Дом", a, "Сеул", t)),
        searchHistory = listOf(
            SearchHistoryEntry(0, "аптека", null, t),
            SearchHistoryEntry(0, "Сеульский вокзал", PlaceSnapshot("osm:N2", "Сеульский вокзал", a, null), t),
        ),
        routeHistory = listOf(
            RouteHistoryEntry(
                0, Waypoint(a, "Вокзал"), Waypoint(b, "Мэрия"), listOf(Waypoint(GeoPoint(37.56, 126.974), "Через")),
                TravelMode.BIKE, 1988.0, 400.0, PolylineCodec.encode(listOf(a, b)), t,
            ),
        ),
    )

    private fun encode() = UserDataJson.encode(bundle, Instant.ofEpochMilli(now), "0.1.0")

    private fun errors(text: String): List<String> = assertIs<ImportParseResult.Invalid>(UserDataJson.decode(text, now)).errors

    @Test
    fun `export round-trips through import`() {
        val json = encode()
        assertTrue(json.contains("\"format\": \"rusmap-user-data\""))
        assertTrue(json.contains("\"version\": 1"))
        val valid = assertIs<ImportParseResult.Valid>(UserDataJson.decode(json, now))
        assertEquals(bundle, valid.bundle)
        assertEquals("0.1.0", valid.appVersion)
    }

    @Test
    fun `rejects foreign files, other versions and broken json`() {
        assertEquals(listOf("Файл повреждён или не является JSON."), errors("{\"format\":"))
        assertEquals(listOf("Файл повреждён или не является JSON."), errors("[1,2,3]"))
        assertEquals(listOf("Это не файл экспорта RusMap."), errors("""{"format":"gpx","version":1}"""))
        assertEquals(
            listOf("Версия файла 2 не поддерживается (поддерживается 1)."),
            errors(encode().replace("\"version\": 1", "\"version\": 2")),
        )
    }

    @Test
    fun `rejects unknown and missing fields`() {
        val unknown = errors(encode().replace("\"note\": \"\",", "\"note\": \"\", \"evil\": true,"))
        assertEquals(1, unknown.size)
        assertTrue(unknown.single().contains("неизвестное поле «evil»"), unknown.single())
        val missing = errors(encode().replace("\"shortcuts\"", "\"shortcutz\""))
        assertTrue(missing.single().startsWith("Структура файла не соответствует формату версии 1"), missing.single())
    }

    @Test
    fun `validates values and references`() {
        val json = encode()
            .replace("\"lat\": 37.5547", "\"lat\": 137.5547")
            .replace("\"groupId\": 1", "\"groupId\": 99")
            .replace("\"color\": \"orange\"", "\"color\": \"neon\"")
            .replace("\"mode\": \"bike\"", "\"mode\": \"rocket\"")
        val problems = errors(json)
        assertTrue(problems.any { it.contains("неверные координаты") }, problems.toString())
        assertTrue(problems.any { it.contains("несуществующую группу") }, problems.toString())
        assertTrue(problems.any { it.contains("неизвестный цвет «neon»") }, problems.toString())
        assertTrue(problems.any { it.contains("неизвестный способ передвижения") }, problems.toString())
    }

    @Test
    fun `validates text, timestamps, duplicates and geometry`() {
        val json = encode()
            .replace("\"title\": \"서울역\"", "\"title\": \"${"я".repeat(201)}\"")
            .replace("\"id\": 11", "\"id\": 10")
            .replace("\"createdAt\": $t", "\"createdAt\": 1")
            .replace(PolylineCodec.encode(listOf(a, b)), "@@@")
        val problems = errors(json)
        assertTrue(problems.any { it.contains("слишком длинный текст") }, problems.toString())
        assertTrue(problems.any { it.contains("повторяющийся идентификатор") }, problems.toString())
        assertTrue(problems.any { it.contains("недопустимая дата") }, problems.toString())
        assertTrue(problems.any { it.contains("повреждённая геометрия") }, problems.toString())
    }

    @Test
    fun `rejects oversized files before parsing`() {
        val huge = " ".repeat((UserDataJson.MAX_FILE_BYTES + 1).toInt())
        assertEquals(listOf("Файл слишком большой (максимум 5 МБ)."), errors(huge))
    }
}
