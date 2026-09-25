package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.http.EndpointValidator
import com.alex.rusmap.core.data.photon.PhotonAutocompleteProvider
import com.alex.rusmap.core.data.photon.PhotonParser
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.OsmType
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.provider.SuggestRequest
import com.alex.rusmap.core.domain.util.RateLimiter
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The optional search-as-you-type adapter (Photon-compatible API) and the rule that keeps it away from Nominatim. */
class PhotonTest {
    private val server = MockWebServer()

    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()

    private fun provider(limiter: RateLimiter = RateLimiter(minIntervalMillis = 0)) =
        PhotonAutocompleteProvider(server.url("/photon/"), testGateway(), limiter)

    @Test
    fun `parser maps OSM features and skips malformed ones`() {
        val places = PhotonParser.parse(Fixtures.read("photon_seoul_synthetic.json"))
        assertEquals(2, places.size)
        val station = places.first()
        assertEquals("osm:N8574527311", station.id)
        assertEquals(OsmType.NODE, station.osmRef?.type)
        assertEquals("서울역", station.names.local)
        assertEquals(GeoPoint(37.5554175, 126.9725862), station.location)
        assertEquals("Железнодорожная станция", station.typeLabel)
        assertEquals(PoiCategory.TRANSIT, station.category)
        assertEquals("한강대로 405, 용산구, 서울특별시, 대한민국", station.address?.formatted)
        assertEquals("kr", station.address?.countryCode)
        assertEquals(ProviderCatalog.PHOTON.id, station.providerId)
        assertEquals("osm:W123456789", places[1].id)
    }

    @Test
    fun `requests use the Photon API with a limit and a coarse position`() = runTest {
        server.enqueue(jsonResponse(Fixtures.read("photon_seoul_synthetic.json")))
        val result = provider().suggest(SuggestRequest("서울역", near = GeoPoint(37.556123, 126.972987), limit = 5))
        assertEquals(2, assertIs<Outcome.Success<List<Place>>>(result).value.size)
        val request = server.takeRequest()
        val url = request.requestUrl!!
        assertEquals("/photon/api", url.encodedPath)
        assertEquals("서울역", url.queryParameter("q"))
        assertEquals("5", url.queryParameter("limit"))
        assertEquals("37.56", url.queryParameter("lat"), "the position is rounded to ~1 km")
        assertEquals("126.97", url.queryParameter("lon"))
        assertEquals(TEST_UA, request.getHeader("User-Agent"))
    }

    @Test
    fun `short queries never reach the network and answers are cached`() = runTest {
        val p = provider()
        assertEquals(Outcome.Success(emptyList()), p.suggest(SuggestRequest("се")))
        assertEquals(0, server.requestCount)
        server.enqueue(jsonResponse(Fixtures.read("photon_seoul_synthetic.json")))
        p.suggest(SuggestRequest("Сеул"))
        p.suggest(SuggestRequest("Сеул"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `rate limits and broken answers become typed errors`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "20"))
        assertEquals(Outcome.Failure(AppError.RateLimited(20)), provider().suggest(SuggestRequest("Сеул")))
        server.enqueue(jsonResponse("""{"type":"Feature"}"""))
        assertEquals(Outcome.Failure(AppError.Parse), provider().suggest(SuggestRequest("Пусан")))
    }

    @Test
    fun `a busy limiter drops keystroke requests instead of queueing them`() = runTest {
        val limiter = RateLimiter(minIntervalMillis = 60_000, maxWaitMillis = PhotonAutocompleteProvider.MAX_WAIT_MS)
        server.enqueue(jsonResponse(Fixtures.read("photon_seoul_synthetic.json")))
        assertIs<Outcome.Success<List<Place>>>(provider(limiter).suggest(SuggestRequest("Сеул")))
        assertIs<AppError.RateLimited>(assertIs<Outcome.Failure>(provider(limiter).suggest(SuggestRequest("Сеульс"))).error)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `autocomplete endpoints are optional, https-only and never Nominatim`() {
        val nominatim = "https://nominatim.openstreetmap.org/"
        assertEquals(EndpointValidator.Result.Valid(""), EndpointValidator.validateAutocomplete("  ", nominatim))
        assertEquals(
            EndpointValidator.Result.Valid("https://photon.example.org/"),
            EndpointValidator.validateAutocomplete("https://photon.example.org", nominatim),
        )
        assertIs<EndpointValidator.Result.Invalid>(EndpointValidator.validateAutocomplete("http://photon.example.org", nominatim))
        assertIs<EndpointValidator.Result.Invalid>(EndpointValidator.validateAutocomplete("https://nominatim.openstreetmap.org", nominatim))
        assertIs<EndpointValidator.Result.Invalid>(EndpointValidator.validateAutocomplete("https://photon.openstreetmap.org/", nominatim))
        val selfHosted = "https://geo.example.net/nominatim/"
        val invalid = assertIs<EndpointValidator.Result.Invalid>(EndpointValidator.validateAutocomplete("https://geo.example.net/", selfHosted))
        assertTrue(invalid.reason.contains("Nominatim"))
    }

    @Test
    fun `nominatim hosts are recognised with a trailing dot or in capitals`() {
        val nominatim = "https://nominatim.openstreetmap.org/"
        assertIs<EndpointValidator.Result.Invalid>(EndpointValidator.validateAutocomplete("https://nominatim.openstreetmap.org./", nominatim))
        assertIs<EndpointValidator.Result.Invalid>(EndpointValidator.validateAutocomplete("https://NOMINATIM.OpenStreetMap.org/", nominatim))
        assertIs<EndpointValidator.Result.Invalid>(EndpointValidator.validateAutocomplete("https://geo.example.net/", "https://GEO.example.net./nominatim/"))
    }
}
