package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.format.CoordinateFormatter
import com.alex.rusmap.core.domain.link.DeepLink
import com.alex.rusmap.core.domain.link.DeepLinkBuilder
import com.alex.rusmap.core.domain.link.DeepLinkParser
import com.alex.rusmap.core.domain.link.LabeledPoint
import com.alex.rusmap.core.domain.link.ShareTextBuilder
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.model.PlaceSnapshot
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.SearchHistoryEntry
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.search.CoordinateParser
import com.alex.rusmap.core.domain.search.LocalSuggestion
import com.alex.rusmap.core.domain.search.LocalSuggestionEngine
import com.alex.rusmap.core.domain.search.TextNormalizer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchAndLinksTest {
    @Test
    fun `text normalisation`() {
        assertEquals("елка ель", TextNormalizer.normalize("  Ёлка   ЕЛЬ "))
        assertEquals("кафе", TextNormalizer.sanitizeQuery("\u0000 кафе\u0007 "))
        assertEquals(200, TextNormalizer.sanitizeQuery("а".repeat(500)).length)
    }

    @Test
    fun `coordinate parser accepts common notations`() {
        val expected = GeoPoint(37.5665, 126.978)
        assertEquals(expected, CoordinateParser.parse("37.5665, 126.978"))
        assertEquals(expected, CoordinateParser.parse("37.5665 126.978"))
        assertEquals(expected, CoordinateParser.parse("37,5665; 126,978"))
        assertEquals(expected, CoordinateParser.parse("N37.5665 E126.978"))
        assertEquals(expected, CoordinateParser.parse("37.5665N 126.978E"))
        assertEquals(expected, CoordinateParser.parse("37.5665 с.ш. 126.978 в.д."))
        assertEquals(GeoPoint(-33.8688, -70.5), CoordinateParser.parse("33.8688S 70.5W"))
        assertNull(CoordinateParser.parse("95.0, 10.0"))
        assertNull(CoordinateParser.parse("кафе рядом"))
        // Russian decimal commas separated by a comma are still unambiguous enough to accept.
        assertEquals(GeoPoint(37.5, 126.9), CoordinateParser.parse("37,5,126,9"))
        assertNull(CoordinateParser.parse("37.5"))
    }

    @Test
    fun `coordinate parser accepts degrees, minutes and seconds`() {
        // Emulator QA: «55°45′21″ с. ш. 37°37′04″ в. д.» as Russian Wikipedia writes it → «Ничего не найдено».
        val kremlin = GeoPoint(55 + 45 / 60.0 + 21 / 3600.0, 37 + 37 / 60.0 + 4 / 3600.0)
        listOf(
            "55°45′21″ с. ш. 37°37′04″ в. д.",
            "55°45 ′ 21″ с. ш. 37°37′04″ в. д.",
            "55°45'21.0\"N 37°37'04.0\"E",
            "N 55°45′21″, E 37°37′04″",
            "55° 45′ 21″ N; 37° 37′ 4″ E",
            "55°45'21'' 37°37'04''",
            "37°37′04″ в. д. 55°45′21″ с. ш.",
        ).forEach { text ->
            val point = CoordinateParser.parse(text)
            assertEquals(kremlin.latitude, point?.latitude ?: Double.NaN, 1e-6, text)
            assertEquals(kremlin.longitude, point?.longitude ?: Double.NaN, 1e-6, text)
        }
        assertEquals(GeoPoint(55.7558, 37.6173), CoordinateParser.parse("55.7558° N, 37.6173° E"))
        val sydney = CoordinateParser.parse("33°51′35″ ю. ш. 151°12′40″ в. д.")
        assertTrue(sydney != null && sydney.latitude < 0 && sydney.longitude > 0, "$sydney")
        val london = CoordinateParser.parse("N 51°30′26″ W 0°7′39″")
        assertTrue(london != null && london.latitude > 0 && london.longitude < 0, "a western longitude stays western: $london")
        assertNull(CoordinateParser.parse("55°75′ с. ш. 37° в. д."), "75 minutes")
        assertNull(CoordinateParser.parse("37°37′ в. д. 55°45′ в. д."), "two longitudes")
        assertNull(CoordinateParser.parse("95° с. ш. 37° в. д."))
        // Cyrillic single-letter hemispheres in either case (Kotlin's IGNORE_CASE includes Unicode case folding).
        assertEquals(GeoPoint(-56.0, -37.0), CoordinateParser.parse("56° ю 37° з"))
        assertEquals(GeoPoint(-56.0, -37.0), CoordinateParser.parse("56° Ю 37° З"))
    }

    @Test
    fun `coordinates shown in degrees, minutes and seconds can be searched again`() {
        // «Формат координат: Градусы, минуты, секунды» shows «37°33′58,7″ с. ш., 126°58′40,4″ в. д.»; pasted into the
        // search box, the app's own text found nothing.
        listOf(
            GeoPoint(37.566306, 126.977889),
            GeoPoint(-33.859722, 151.211111),
            GeoPoint(51.507222, -0.1275),
            GeoPoint(-22.9068, -43.1729),
            GeoPoint(0.0, 0.0),
        ).forEach { point ->
            val text = CoordinateFormatter.dms(point)
            val parsed = CoordinateParser.parse(text)
            // Seconds are shown to 0.1″: at most 0.05″ ≈ 1.4e-5° off.
            assertEquals(point.latitude, parsed?.latitude ?: Double.NaN, 2e-5, text)
            assertEquals(point.longitude, parsed?.longitude ?: Double.NaN, 2e-5, text)
        }
    }

    private val history = listOf(
        SearchHistoryEntry(1, "кофе", null, 100),
        SearchHistoryEntry(2, "Сеульский вокзал", PlaceSnapshot("osm:N1", "Сеульский вокзал", GeoPoint(37.55, 126.97), null), 200),
        SearchHistoryEntry(3, "кофе", null, 50),
    )
    private val favorites = listOf(
        FavoritePlace(10, null, "Кофейня у дома", "лучший латте", GeoPoint(37.5, 127.0), null, null, null, 0, 0),
    )
    private val shortcuts = listOf(Shortcut(ShortcutKind.HOME, "Дом", GeoPoint(37.4, 127.1), "Каннам", 0))
    private val engine = LocalSuggestionEngine(maxResults = 8)
    private fun suggest(q: String) = engine.suggest(q, history, favorites, shortcuts, { it.name.lowercase() }, { "Дом" })

    @Test
    fun `empty query shows deduplicated recent history`() {
        val recent = suggest("")
        assertEquals(listOf("Сеульский вокзал", "кофе"), recent.map { it.title })
    }

    @Test
    fun `local suggestions rank coordinates, shortcuts, categories, favourites and history`() {
        val coffee = suggest("коф")
        assertIs<LocalSuggestion.Category>(coffee.first())
        assertEquals(PoiCategory.CAFE, (coffee.first() as LocalSuggestion.Category).category)
        assertTrue(coffee.any { it is LocalSuggestion.Favorite && it.title == "Кофейня у дома" })
        assertTrue(coffee.any { it is LocalSuggestion.History && it.title == "кофе" })
        assertIs<LocalSuggestion.ShortcutPlace>(suggest("дом").first())
        assertIs<LocalSuggestion.Coordinates>(suggest("37.5, 127.0").first())
        assertTrue(suggest("латте").any { it is LocalSuggestion.Favorite })
        assertTrue(suggest("xyz").isEmpty())
    }

    @Test
    fun `rusmap place and route links round-trip`() {
        val p = GeoPoint(37.5663, 126.9779)
        val parsed = DeepLinkParser.parse(DeepLinkBuilder.place(p, "Мэрия Сеула & «площадь»"))
        assertEquals(DeepLink.ShowPlace(p, "Мэрия Сеула & «площадь»", 17.0), parsed)

        val from = LabeledPoint(GeoPoint(37.55, 126.97), "Вокзал")
        val to = LabeledPoint(GeoPoint(37.57, 126.99), "Рынок")
        val via = listOf(LabeledPoint(GeoPoint(37.56, 126.98), null))
        val link = DeepLinkBuilder.route(from, to, via, TravelMode.BIKE)
        assertEquals(DeepLink.Route(from, to, via, TravelMode.BIKE), DeepLinkParser.parse(link))
    }

    @Test
    fun `geo uris are supported`() {
        assertEquals(DeepLink.ShowPlace(GeoPoint(37.5, 127.0), null, 15.0), DeepLinkParser.parse("geo:37.5,127.0?z=15"))
        assertEquals(
            DeepLink.ShowPlace(GeoPoint(37.5, 127.0), "Кафе", null),
            DeepLinkParser.parse("geo:0,0?q=37.5,127.0(%D0%9A%D0%B0%D1%84%D0%B5)"),
        )
        assertEquals(DeepLink.Search("Myeongdong"), DeepLinkParser.parse("geo:0,0?q=Myeongdong"))
        // Another app asking for cafés near Busan: the point must not be dropped (the search is nearby-first).
        assertEquals(DeepLink.Search("cafe", GeoPoint(35.1796, 129.0756)), DeepLinkParser.parse("geo:35.1796,129.0756?q=cafe"))
        assertEquals(DeepLink.Search("кафе", GeoPoint(35.1796, 129.0756)), DeepLinkParser.parse("geo:35.1796,129.0756;u=20?z=14&q=%D0%BA%D0%B0%D1%84%D0%B5"))
        assertEquals(DeepLink.ShowPlace(GeoPoint(1.0, 2.0), null, null), DeepLinkParser.parse("geo:1,2;u=35"))
        val rt = DeepLinkBuilder.geo(GeoPoint(37.5, 127.0), "Кафе")
        assertEquals(DeepLink.ShowPlace(GeoPoint(37.5, 127.0), "Кафе", null), DeepLinkParser.parse(rt))
    }

    @Test
    fun `route stops may be separated by a raw bar`() {
        // Emulator QA: `via=37.556,126.972|37.557,126.973|…` in a hand-written link gave «Ссылка не распознана: неверный
        // формат ссылки» — only RusMap's own links (with %7C) worked.
        val link = assertIs<DeepLink.Route>(
            DeepLinkParser.parse("rusmap://route?to=37.5599,126.9753&via=37.556,126.972|37.557,126.973|37.558,126.974&mode=walk"),
        )
        assertEquals(listOf(GeoPoint(37.556, 126.972), GeoPoint(37.557, 126.973), GeoPoint(37.558, 126.974)), link.via.map { it.point })
        assertEquals(TravelMode.WALK, link.mode)
        assertEquals(
            DeepLink.Invalid("слишком много промежуточных точек"),
            DeepLinkParser.parse("rusmap://route?to=1,2&via=1,1|2,2|3,3|4,4"),
            "still at most three stops",
        )
    }

    @Test
    fun `invalid links are rejected`() {
        listOf(
            "rusmap://place?lat=100&lon=0",
            "rusmap://route?from=1,2",
            "rusmap://route?to=1,2&mode=plane",
            "rusmap://route?to=1,2&via=1,1%7C2,2%7C3,3%7C4,4",
            "rusmap://unknown",
            "https://example.com",
            "geo:0,0",
            "geo:abc",
            "rusmap://search?q=%20",
        ).forEach { assertIs<DeepLink.Invalid>(DeepLinkParser.parse(it), it) }
    }

    @Test
    fun `share texts are readable and contain links`() {
        val text = ShareTextBuilder.place("Сеульский вокзал", "Чунгу, Сеул", GeoPoint(37.5547, 126.9707))
        assertTrue(text.startsWith("Сеульский вокзал\nЧунгу, Сеул\n37.55470, 126.97070"))
        assertTrue(text.contains("https://www.openstreetmap.org/?mlat=37.5547&mlon=126.9707"))
        assertTrue(text.contains("rusmap://place?lat=37.5547&lon=126.9707"))
        val route = ShareTextBuilder.route(
            null, LabeledPoint(GeoPoint(37.5, 127.0), "Рынок"), emptyList(), TravelMode.WALK, 1234.0, 900.0, UnitSystem.METRIC,
        )
        assertTrue(route.startsWith("Маршрут: моё местоположение → Рынок\nПешком: 1,2 км, 15 мин"))
    }

    @Test
    fun `place names keep korean originals as alternatives`() {
        val names = PlaceNames(local = "서울역", russian = "Сеульский вокзал", english = "Seoul Station", latin = "Seoul-yeok")
        assertEquals("Сеульский вокзал", names.primary)
        assertEquals(listOf("서울역", "Seoul-yeok", "Seoul Station"), names.alternatives)
        assertEquals("서울역", PlaceNames(local = "서울역").primary)
        assertTrue(PlaceNames().isEmpty)
    }
}
