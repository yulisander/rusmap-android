package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.nominatim.NominatimGeocoder
import com.alex.rusmap.core.data.nominatim.NominatimParser
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.OsmType
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.provider.SearchRequest
import com.alex.rusmap.core.domain.util.RateLimiter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NominatimTest {
    private val server = MockWebServer()
    private val unlimited = RateLimiter(minIntervalMillis = 0)

    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    private fun geocoder(limiter: RateLimiter = unlimited) =
        NominatimGeocoder(server.url("/"), testGateway(), limiter)

    @Test
    fun `parser keeps korean names and localises type and address`() {
        val places = NominatimParser.parseSearch(Fixtures.read("nominatim_search_seoul_station.json"))
        assertEquals(2, places.size)
        val station = places.first()
        assertEquals("osm:N8574527311", station.id)
        assertEquals("서울역", station.names.local)
        assertEquals("Seoul Station", station.names.english)
        assertEquals("서울역", station.names.primary)
        assertTrue("Seoul Station" in station.names.alternatives)
        assertEquals("Железнодорожная станция", station.typeLabel)
        assertEquals(PoiCategory.TRANSIT, station.category)
        assertEquals("Сеул", station.address?.city)
        assertEquals("Республика Корея", station.address?.country)
        assertFalse(station.address?.formatted.orEmpty().startsWith("서울역"), "name must not be repeated in the address")
        assertEquals(OsmType.NODE, station.osmRef?.type)
        assertEquals(GeoPoint(37.5554175, 126.9725862), station.location)
        assertTrue(station.boundingBox != null)
    }

    @Test
    fun `subway stations are labelled as metro stations`() {
        val body = """[{"osm_type":"node","osm_id":2,"lat":"37.566","lon":"126.982","category":"railway","type":"station",
            "name":"을지로입구","extratags":{"station":"subway","subway":"yes"}},
            {"osm_type":"node","osm_id":3,"lat":"37.555","lon":"126.972","category":"railway","type":"station",
            "name":"서울역","extratags":{"station":"train"}}]"""
        val (metro, train) = NominatimParser.parseSearch(body)
        assertEquals("Станция метро", metro.typeLabel)
        assertEquals(PoiCategory.TRANSIT, metro.category)
        assertEquals("Железнодорожная станция", train.typeLabel)
    }

    @Test
    fun `reverse parsing handles empty names, null tags and errors`() {
        val place = NominatimParser.parseReverse(Fixtures.read("nominatim_reverse.json"))!!
        assertNull(place.names.primary)
        assertEquals("110", place.address?.houseNumber)
        assertEquals("세종대로", place.address?.road)
        assertTrue(place.contact.isEmpty)
        assertNull(NominatimParser.parseReverse("""{"error":"Unable to geocode"}"""))
    }

    @Test
    fun `unsafe links and odd phones from tags are dropped`() {
        val body = """[{"osm_type":"node","osm_id":1,"lat":"37.5","lon":"127.0","category":"amenity","type":"cafe",
            "name":"Кафе","extratags":{"website":"javascript:alert(1)","phone":"+82 2-123-4567; +82 10 1111 2222","email":"bad"}}]"""
        val cafe = NominatimParser.parseSearch(body).single()
        assertNull(cafe.contact.website)
        assertEquals("+82 2-123-4567", cafe.contact.phone)
        assertNull(cafe.contact.email)
        val www = NominatimParser.parseSearch(body.replace("javascript:alert(1)", "www.example.com")).single()
        assertEquals("https://www.example.com", www.contact.website)
        assertEquals(emptyList(), NominatimParser.parseSearch("""[{"lat":"999","lon":"0"}]"""))
    }

    @Test
    fun `search sends policy-compliant parameters and caches answers`() = runTest {
        server.enqueue(jsonResponse(Fixtures.read("nominatim_search_seoul_station.json")))
        val g = geocoder()
        val focus = BoundingBox(37.55, 126.96, 37.58, 127.0)
        val first = g.search(SearchRequest("  서울역 ", focusArea = focus))
        assertEquals(2, assertIs<Outcome.Success<List<Place>>>(first).value.size)
        val request = server.takeRequest()
        val url = request.requestUrl!!
        assertEquals("/search", url.encodedPath)
        assertEquals("서울역", url.queryParameter("q"))
        assertEquals("jsonv2", url.queryParameter("format"))
        assertEquals("1", url.queryParameter("namedetails"))
        assertEquals("ru,ko;q=0.8,en;q=0.6", url.queryParameter("accept-language"))
        assertEquals("126.9600,37.5800,127.0000,37.5500", url.queryParameter("viewbox"))
        assertNull(url.queryParameter("bounded"))
        assertTrue(request.getHeader("User-Agent")!!.startsWith("RusMap-Android/"))

        g.search(SearchRequest("서울역", focusArea = focus))
        assertEquals(1, server.requestCount, "identical query must be served from the memory cache")
        assertFalse(g.capabilities.supportsAutocomplete)
    }

    @Test
    fun `a bounded search restricts results to the focus area`() = runTest {
        server.enqueue(jsonResponse(Fixtures.read("nominatim_category_pharmacy.json")))
        server.enqueue(jsonResponse("[]"))
        val g = geocoder()
        val focus = BoundingBox(37.55, 126.96, 37.58, 127.0)
        val result = g.search(SearchRequest("аптека", focusArea = focus, bounded = true))
        assertEquals(3, assertIs<Outcome.Success<List<Place>>>(result).value.size)
        val url = server.takeRequest().requestUrl!!
        assertEquals("аптека", url.queryParameter("q"))
        assertEquals("126.9600,37.5800,127.0000,37.5500", url.queryParameter("viewbox"))
        assertEquals("1", url.queryParameter("bounded"))

        // Without an area there is nothing to restrict to: no stray bounded=1 without a viewbox.
        g.search(SearchRequest("аптека", bounded = true))
        val unrestricted = server.takeRequest().requestUrl!!
        assertNull(unrestricted.queryParameter("viewbox"))
        assertNull(unrestricted.queryParameter("bounded"))
    }

    @Test
    fun `metro nearby asks for stations, not subway track segments`() = runTest {
        server.enqueue(jsonResponse("[]"))
        server.enqueue(jsonResponse("[]"))
        val g = geocoder()
        val focus = BoundingBox(37.55, 126.96, 37.58, 127.0)
        g.search(SearchRequest(" Метро ", focusArea = focus, bounded = true))
        assertEquals("[railway station]", server.takeRequest().requestUrl!!.queryParameter("q"))
        g.search(SearchRequest("метро", focusArea = focus))
        assertEquals("метро", server.takeRequest().requestUrl!!.queryParameter("q"), "worldwide search keeps the user's words")
        assertEquals("метро на карте", NominatimGeocoder.nearbyQuery("метро на карте"))
    }

    @Test
    fun `too short queries never reach the provider`() = runTest {
        assertEquals(Outcome.Failure(AppError.InvalidInput("query-too-short")), geocoder().search(SearchRequest(" a ")))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `category search asks for the nearest places around the point in a bounded box`() = runTest {
        server.enqueue(jsonResponse(Fixtures.read("nominatim_category_pharmacy.json")))
        val centre = GeoPoint(37.5663, 126.9779)
        val result = geocoder().nearby(PoiCategory.PHARMACY, centre, 2_000.0)
        val places = assertIs<Outcome.Success<List<Place>>>(result).value
        assertEquals(3, places.size)
        assertTrue(places.all { it.typeLabel == "Аптека" && it.category == PoiCategory.PHARMACY })
        val url = server.takeRequest().requestUrl!!
        // A hidden category with coordinates: Nominatim's search *near* a point (nearest first), not any 40 of the area.
        assertEquals("[amenity=pharmacy] 37.56630,126.97790", url.queryParameter("q"))
        assertEquals("1", url.queryParameter("bounded"))
        assertEquals("40", url.queryParameter("limit"))
        val (west, north, east, south) = url.queryParameter("viewbox")!!.split(',').map { it.toDouble() }
        val box = BoundingBox(south, west, north, east)
        GeoMath.circle(centre, 2_000.0, 360).forEach { assertTrue(it in box, "the box holds the whole 2 km circle: $it") }
        assertTrue(GeoMath.distanceMeters(centre, GeoPoint(north, centre.longitude)) < 2_100.0, "and not much more")
    }

    @Test
    fun `every category has a hidden OSM tag for the search near a point`() {
        PoiCategory.entries.forEach { category ->
            val query = NominatimGeocoder.nearbyCategoryQuery(category, GeoPoint(-33.8688, 151.2093))
            assertTrue(Regex("""^\[[a-z_]+=[a-z_]+] -33\.86880,151\.20930$""").matches(query), query)
        }
    }

    @Test
    fun `reverse geocoding returns null for unknown points`() = runTest {
        server.enqueue(jsonResponse("""{"error":"Unable to geocode"}"""))
        assertEquals(Outcome.Success(null), geocoder().reverse(GeoPoint(0.0, -160.0)))
        val url = server.takeRequest().requestUrl!!
        assertEquals("/reverse", url.encodedPath)
        assertEquals("0.000000", url.queryParameter("lat"))
        assertEquals("18", url.queryParameter("zoom"))
    }

    @Test
    fun `requests go through the shared rate limiter`() = runTest {
        server.enqueue(jsonResponse("[]"))
        val strict = RateLimiter(minIntervalMillis = NominatimGeocoder.MIN_INTERVAL_MS, maxWaitMillis = 0, clock = { 0L })
        val g = geocoder(strict)
        assertIs<Outcome.Success<List<Place>>>(g.search(SearchRequest("кафе")))
        val second = g.search(SearchRequest("аптека"))
        assertEquals(Outcome.Failure(AppError.RateLimited(2)), second)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `server errors and garbage are mapped`() = runTest {
        server.enqueue(jsonResponse("oops", code = 503))
        assertEquals(Outcome.Failure(AppError.Http(503)), geocoder().search(SearchRequest("кафе")))
        server.enqueue(jsonResponse("{not json"))
        assertEquals(Outcome.Failure(AppError.Parse), geocoder().search(SearchRequest("аптека")))
    }

    @Test
    fun `remembered answers say they are cached while offline and stale copies are not remembered`() = runTest {
        // Emulator QA: offline, a repeated «аптека» came from the provider memory without «Результаты из кэша (нет сети)».
        var online = true
        val cacheDir = kotlin.io.path.createTempDirectory("nominatim-cache").toFile()
        val url = server.url("/")
        // One HTTP cache for all geocoders below (each keeps its own memory); answers are stale at once (max-age 0).
        val gateway = HttpGateway(testClient(cacheDir, mapOf(url.host to 0L)), isOnline = { online })
        val g = NominatimGeocoder(url, gateway, unlimited)
        val request = SearchRequest("서울역")
        server.enqueue(jsonResponse(Fixtures.read("nominatim_search_seoul_station.json")))
        assertEquals(DataOrigin.LIVE, assertIs<Outcome.Success<List<Place>>>(g.search(request)).origin)
        online = false
        assertEquals(DataOrigin.CACHED, assertIs<Outcome.Success<List<Place>>>(g.search(request)).origin, "from memory, offline")
        assertEquals(1, server.requestCount)

        // A stale copy served after a network failure is not remembered as if it were fresh.
        val other = SearchRequest("남대문")
        server.enqueue(jsonResponse(Fixtures.read("nominatim_search_seoul_station.json")))
        val fresh = NominatimGeocoder(url, gateway, unlimited)
        online = true
        assertEquals(DataOrigin.LIVE, assertIs<Outcome.Success<List<Place>>>(fresh.search(other)).origin)
        val stale = NominatimGeocoder(url, gateway, unlimited)
        // The server drops every request (also on the kept-alive connection; spares: OkHttp retries failed connections).
        repeat(6) { server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)) }
        assertEquals(DataOrigin.CACHED, assertIs<Outcome.Success<List<Place>>>(stale.search(other)).origin, "stale disk copy")
        assertEquals(DataOrigin.CACHED, assertIs<Outcome.Success<List<Place>>>(stale.search(other)).origin, "not from memory as live")
        cacheDir.deleteRecursively()
    }
}

