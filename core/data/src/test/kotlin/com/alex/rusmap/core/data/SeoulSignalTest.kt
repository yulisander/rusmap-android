package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.signal.CachedSignalSites
import com.alex.rusmap.core.data.signal.DailyRequestBudget
import com.alex.rusmap.core.data.signal.J2735
import com.alex.rusmap.core.data.signal.RequestCountStore
import com.alex.rusmap.core.data.signal.SeoulCrossroadParser
import com.alex.rusmap.core.data.signal.SeoulSignalProvider
import com.alex.rusmap.core.data.signal.SeoulSpatParser
import com.alex.rusmap.core.data.signal.SignalSiteCache
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.SignalIndication
import com.alex.rusmap.core.domain.model.SignalMovement
import com.alex.rusmap.core.domain.model.SignalPhase
import com.alex.rusmap.core.domain.model.SignalSite
import com.alex.rusmap.core.domain.model.SignalSnapshot
import com.alex.rusmap.core.domain.signal.SignalFreshness
import com.alex.rusmap.core.domain.util.RateLimiter
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The Seoul T-DATA C-ITS adapter against the official documentation sample and recorded answer formats. */
class SeoulSignalTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After fun tearDown() = server.shutdown()

    /** The official sample (data_id 10381, 2026-09-11) is for intersection 1175; its position comes from the catalogue. */
    private val site = SignalSite("1175", "Тест", GeoPoint(37.5710, 126.9930))

    private val sample = Fixtures.read("tdata_spat_fusion_current_sample.json")

    private fun List<SignalIndication>.find(travel: Double, movement: SignalMovement) =
        singleOrNull { it.travelBearingDegrees == travel && it.movement == movement }

    @Test
    fun `the official sample reads as phases per approach in tenths of a second`() {
        val indications = SeoulSpatParser.parse(sample, site)
        assertEquals(11, indications.size, "only the approaches and movements the intersection has")
        assertTrue(indications.all { it.observedAtMillis == 1_789_097_369_631L && it.intersectionId == "1175" && it.location == site.location })
        // «nt» = vehicles entering from the north arm: they travel south (180°). Straight: green, 9,3 s left.
        with(indications.find(180.0, SignalMovement.STRAIGHT)!!) {
            assertEquals(SignalPhase.GREEN, phase)
            assertEquals(9_300, remainingMillis)
        }
        assertEquals(SignalPhase.RED to 13_300L, indications.find(180.0, SignalMovement.LEFT_TURN)!!.let { it.phase to it.remainingMillis })
        // From the south, northbound (0°): the same straight green as the opposite approach.
        assertEquals(SignalPhase.GREEN to 9_300L, indications.find(0.0, SignalMovement.STRAIGHT)!!.let { it.phase to it.remainingMillis })
        // East and west arms (travelling west 270° and east 90°): red for 60,3 s.
        assertEquals(SignalPhase.RED to 60_300L, indications.find(270.0, SignalMovement.STRAIGHT)!!.let { it.phase to it.remainingMillis })
        assertEquals(SignalPhase.RED to 60_300L, indications.find(90.0, SignalMovement.STRAIGHT)!!.let { it.phase to it.remainingMillis })
        assertEquals(SignalPhase.GREEN to 6_300L, indications.find(0.0, SignalMovement.PEDESTRIAN)!!.let { it.phase to it.remainingMillis })
        assertNull(indications.find(180.0, SignalMovement.PEDESTRIAN), "null fields: no such signal")
        assertTrue(indications.none { it.travelBearingDegrees in listOf(45.0, 135.0, 225.0, 315.0) }, "no diagonal arms here")
    }

    @Test
    fun `states without a single colour, unknown times, other intersections and missing timestamps are not used`() {
        assertEquals(SignalPhase.YELLOW, J2735.phaseOf("protected-clearance"))
        assertEquals(SignalPhase.YELLOW, J2735.phaseOf("permissive-clearance"))
        listOf("dark", "unavailable", "stop-Then-Proceed", "caution-Conflicting-Traffic", "pre-Movement", "")
            .forEach { assertNull(J2735.phaseOf(it), it) }
        val unknownTime = """[{"itstId":"1175","trsmUtcTime":1.789097369631E12,"ntStsgStatNm":"stop-And-Remain","ntStsgRmdrCs":36001.0}]"""
        assertNull(SeoulSpatParser.parse(unknownTime, site).single().remainingMillis, "36001: J2735 «unknown»")
        val flashing = """[{"itstId":"1175","trsmUtcTime":1789097369631,"ntStsgStatNm":"caution-Conflicting-Traffic","ntStsgRmdrCs":50}]"""
        assertTrue(SeoulSpatParser.parse(flashing, site).isEmpty())
        val otherIntersection = sample.replace("\"itstId\":\"1175\"", "\"itstId\":\"2000\"")
        assertTrue(SeoulSpatParser.parse(otherIntersection, site).isEmpty())
        val noTimestamp = sample.replace("\"trsmUtcTime\":1.789097369631E12", "\"trsmUtcTime\":null")
        assertTrue(SeoulSpatParser.parse(noTimestamp, site).isEmpty(), "no trustworthy timestamp, no data")
        val twoRecords = """[
            {"itstId":"1175","trsmUtcTime":1789097369631,"ntStsgStatNm":"stop-And-Remain","ntStsgRmdrCs":100},
            {"itstId":"1175","trsmUtcTime":1789097370631,"ntStsgStatNm":"stop-And-Remain","ntStsgRmdrCs":90}]"""
        assertEquals(9_000, SeoulSpatParser.parse(twoRecords, site).single().remainingMillis, "the newest record")
    }

    @Test
    fun `the sample is too old to be shown, a fresh answer is shown`() {
        val indications = SeoulSpatParser.parse(sample, site)
        // Answered 40 s after the transmission (a lag third parties reported for older services): hidden at once.
        val late = SignalFreshness.pin(SignalSnapshot(indications, providerNowMillis = 1_789_097_369_631L + 40_000), 0, 0)
        assertTrue(late.isEmpty())
        val fresh = SignalFreshness.pin(SignalSnapshot(indications, providerNowMillis = 1_789_097_369_631L + 1_200), 0, 0)
        assertEquals(11, fresh.size)
        assertEquals(8_100, fresh.first { it.indication.travelBearingDegrees == 180.0 && it.indication.movement == SignalMovement.STRAIGHT }.remainingAt(0))
    }

    @Test
    fun `the catalogue keeps intersections with plausible coordinates`() {
        val body = """[
            {"itstId":77,"itstNm":"롯데백화점도곡","mapCtptIntLat":37.4905,"mapCtptIntLot":127.0526,"laneWidth":286},
            {"itstId":"1857","itstNm":"broken","mapCtptIntLat":3.7575758,"mapCtptIntLot":127.0},
            {"itstId":"1175","itstNm":null,"mapCtptIntLat":"37.5710","mapCtptIntLot":"126.9930"}]"""
        val page = SeoulCrossroadParser.parse(body)
        assertEquals(3, page.rowCount)
        assertEquals(listOf("77", "1175"), page.sites.map { it.id })
        assertEquals(GeoPoint(37.4905, 127.0526), page.sites.first().location)
        assertEquals(listOf("77"), SeoulCrossroadParser.parse("""{"response":$body}""").sites.take(1).map { it.id }, "an envelope is accepted")
    }

    // --- The provider over HTTP -----------------------------------------------------------------------------------

    private class MemoryCounts : RequestCountStore {
        var value: Pair<LocalDate, Int>? = null
        override fun read() = value
        override fun write(day: LocalDate, count: Int) {
            value = day to count
        }
    }

    private class MemorySites(var cached: CachedSignalSites? = null) : SignalSiteCache {
        override fun load() = cached
        override fun save(sites: CachedSignalSites) {
            cached = sites
        }
    }

    private var now = 1_789_097_371_000L

    private fun provider(limit: Int = 1_000, sites: MemorySites = MemorySites(), counts: MemoryCounts = MemoryCounts()) = SeoulSignalProvider(
        baseUrl = server.url("/tapi/"),
        apiKey = "test-key",
        // With an HTTP cache: live answers must bypass it.
        http = HttpGateway(testClient(cacheDir = tmp.newFolder(), ttlByHost = mapOf(server.hostName to 3600L))),
        limiter = RateLimiter(0),
        sites = sites,
        budget = DailyRequestBudget({ limit }, counts, { now }),
        wallClock = { now },
    )

    @Test
    fun `a poll asks about one intersection, never from a cache, and takes the server's clock`() = runTest {
        val date = "Fri, 11 Sep 2026 03:29:30 GMT"
        repeat(2) { server.enqueue(jsonResponse(sample).setHeader("Date", date)) }
        val p = provider()
        val first = assertIs<Outcome.Success<SignalSnapshot>>(p.signals(listOf(site, site.copy(id = "9999"))))
        assertEquals(11, first.value.indications.size)
        assertEquals(1_789_097_370_000L + 500, first.value.providerNowMillis, "the Date header, to the middle of its second")
        val url = server.takeRequest().requestUrl!!
        assertEquals("/tapi/v2xSignalPhaseTimingFusionCurrentInfo/1.0", url.encodedPath)
        assertEquals("test-key", url.queryParameter("apikey"))
        assertEquals("1175", url.queryParameter("itstId"))
        assertEquals("json", url.queryParameter("type"))
        assertEquals(1, server.requestCount, "one intersection per poll")
        p.signals(listOf(site))
        assertEquals(2, server.requestCount, "asked again: live data is never taken from the cache")
    }

    @Test
    fun `a refused key and the daily budget are errors, not data`() = runTest {
        server.enqueue(jsonResponse("""{"responseCode":403,"message":"관리자에게 문의 바랍니다.","trace":""}""", code = 403))
        val counts = MemoryCounts()
        val p = provider(limit = 2, counts = counts)
        assertEquals(Outcome.Failure(AppError.Http(403)), p.signals(listOf(site)))
        server.enqueue(jsonResponse(sample))
        assertIs<Outcome.Success<SignalSnapshot>>(p.signals(listOf(site)))
        val refused = assertIs<Outcome.Failure>(p.signals(listOf(site)))
        assertIs<AppError.RateLimited>(refused.error)
        assertEquals(2, server.requestCount, "the third request never left the phone")
        // The count survives a restart of the app on the same day.
        assertIs<Outcome.Failure>(provider(limit = 2, counts = counts).signals(listOf(site)))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `the catalogue is fetched page by page, kept for a day and reused when it cannot be refreshed`() = runTest {
        val page1 = (1..1_000).joinToString(",", "[", "]") { """{"itstId":"$it","mapCtptIntLat":${37.0 + it / 10_000.0},"mapCtptIntLot":127.0}""" }
        server.enqueue(jsonResponse(page1))
        server.enqueue(jsonResponse("""[{"itstId":"1175","itstNm":"Тест","mapCtptIntLat":37.5710,"mapCtptIntLot":126.9930}]"""))
        val sites = MemorySites()
        val p = provider(sites = sites)
        val near = assertIs<Outcome.Success<List<SignalSite>>>(p.sitesNear(GeoPoint(37.5712, 126.9931), 500.0)).value
        assertEquals(listOf("1175"), near.map { it.id })
        assertEquals(1_001, sites.cached?.sites?.size)
        assertEquals(listOf("1", "2"), (1..2).map { server.takeRequest().requestUrl!!.queryParameter("pageNo") })
        p.sitesNear(GeoPoint(37.5712, 126.9931), 500.0)
        assertEquals(2, server.requestCount, "a day old at most: from the cache")
        now += 25 * 3_600_000L
        server.enqueue(jsonResponse("gone", code = 503))
        val stale = assertIs<Outcome.Success<List<SignalSite>>>(p.sitesNear(GeoPoint(37.5712, 126.9931), 500.0)).value
        assertEquals(listOf("1175"), stale.map { it.id }, "intersections do not move: yesterday's list is used")
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `the budget starts again at midnight in Seoul`() {
        var clock = java.time.ZonedDateTime.of(2026, 9, 28, 23, 59, 0, 0, DailyRequestBudget.SEOUL).toInstant().toEpochMilli()
        val budget = DailyRequestBudget({ 1 }, MemoryCounts(), { clock })
        assertTrue(budget.tryAcquire())
        assertTrue(!budget.tryAcquire())
        assertEquals(60, budget.secondsUntilReset())
        clock += 61_000
        assertTrue(budget.tryAcquire(), "a new day in Korea")
        assertEquals(1, budget.usedToday())
    }

    @Test
    fun `the HTTP date header is read`() {
        assertEquals(1_789_097_370_000L, HttpGateway.parseDate("Fri, 11 Sep 2026 03:29:30 GMT"))
        assertNull(HttpGateway.parseDate("yesterday"))
        assertNull(HttpGateway.parseDate(null))
    }

    @Test
    fun `the default service address is https`() {
        assertEquals("https", SeoulSignalProvider.DEFAULT_BASE_URL.toHttpUrl().scheme)
    }
}
