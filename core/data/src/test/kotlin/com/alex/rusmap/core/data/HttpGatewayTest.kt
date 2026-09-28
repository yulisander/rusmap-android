package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.http.UserAgent
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.util.RateLimiter
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HttpGatewayTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()

    @Before fun start() = server.start()
    @After fun stop() = runCatching { server.shutdown() }.let { }

    @OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    @Test
    fun `the answer is read off the caller's thread, also when the server closes the connection`() = runTest {
        // Emulator, 2026-09-28: Overpass closed the connection after its answer, finishing the body on the main thread
        // wrote to the TLS socket there, and Android ended the app with NetworkOnMainThreadException.
        server.enqueue(jsonResponse("""{"ok":true}""").setHeader("Connection", "close"))
        var readOn: String? = null
        val client = testClient().newBuilder().eventListener(object : EventListener() {
            override fun responseBodyEnd(call: Call, byteCount: Long) {
                readOn = Thread.currentThread().name
            }
        }).build()
        val caller = newSingleThreadContext("caller") // stands in for the main thread of a view model
        val result = try {
            withContext(caller) { HttpGateway(client).get(server.url("/x"), limiter = null) }
        } finally {
            caller.close()
        }
        assertEquals("""{"ok":true}""", assertIs<Outcome.Success<com.alex.rusmap.core.data.http.HttpAnswer>>(result).value.body)
        val thread = readOn
        assertTrue(thread != null && !thread.startsWith("caller"), "read on $thread")
    }

    @Test
    fun `sends identifying user agent and returns body`() = runTest {
        server.enqueue(jsonResponse("""{"ok":true}"""))
        val result = testGateway().get(server.url("/x"), limiter = null)
        val answer = assertIs<Outcome.Success<com.alex.rusmap.core.data.http.HttpAnswer>>(result).value
        assertEquals(200, answer.code)
        assertEquals("""{"ok":true}""", answer.body)
        assertEquals(DataOrigin.LIVE, answer.origin)
        assertEquals(TEST_UA, server.takeRequest().getHeader("User-Agent"))
    }

    @Test
    fun `http 429 triggers provider cool-down`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "30"))
        val limiter = RateLimiter(minIntervalMillis = 0, maxWaitMillis = 1_000, clock = { 0L })
        val result = testGateway().get(server.url("/limited"), limiter)
        assertEquals(Outcome.Failure(AppError.RateLimited(30)), result)
        assertEquals(30_000L, limiter.remainingWaitMillis())
        // The next call fails fast locally without reaching the server.
        assertEquals(Outcome.Failure(AppError.RateLimited(30)), testGateway().get(server.url("/limited"), limiter))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `fresh cached answers skip the network`() = runTest {
        val url = server.url("/api")
        val gateway = testGateway(tmp.newFolder("cache"), mapOf(url.host to 3600L))
        server.enqueue(jsonResponse("""{"n":1}"""))
        assertEquals("""{"n":1}""", (gateway.get(url, null) as Outcome.Success).value.body)
        val cached = gateway.get(url, null) as Outcome.Success
        assertEquals("""{"n":1}""", cached.value.body)
        assertEquals(DataOrigin.LIVE, cached.value.origin)
        assertEquals(1, server.requestCount, "second call must come from the HTTP cache")
    }

    @Test
    fun `fresh cached answers are marked as cached while the device is offline`() = runTest {
        // Emulator QA: offline, a repeated «аптека» came from the HTTP cache without «Результаты из кэша (нет сети)».
        val url = server.url("/api")
        var online = true
        val gateway = HttpGateway(testClient(tmp.newFolder("cache"), mapOf(url.host to 3600L)), isOnline = { online })
        server.enqueue(jsonResponse("""{"n":3}"""))
        assertEquals(DataOrigin.LIVE, (gateway.get(url, null) as Outcome.Success).value.origin)
        online = false
        val offline = gateway.get(url, null) as Outcome.Success
        assertEquals("""{"n":3}""", offline.value.body)
        assertEquals(DataOrigin.CACHED, offline.value.origin)
        assertEquals(DataOrigin.CACHED, gateway.cachedOrigin())
        val style = gateway.get(url, null, markCachedWhileOffline = false) as Outcome.Success
        assertEquals(DataOrigin.LIVE, style.value.origin, "opted out: the map has its own offline banner")
        online = true
        assertEquals(DataOrigin.LIVE, (gateway.get(url, null) as Outcome.Success).value.origin)
        assertEquals(1, server.requestCount, "all but the first answer came from the cache")
    }

    @Test
    fun `stale cached answers are served offline and marked as cached`() = runTest {
        val url = server.url("/api")
        val gateway = testGateway(tmp.newFolder("cache"), mapOf(url.host to 0L))
        server.enqueue(jsonResponse("""{"n":2}"""))
        assertEquals(DataOrigin.LIVE, (gateway.get(url, null) as Outcome.Success).value.origin)
        server.shutdown()
        val offline = assertIs<Outcome.Success<com.alex.rusmap.core.data.http.HttpAnswer>>(gateway.get(url, null)).value
        assertEquals("""{"n":2}""", offline.body)
        assertEquals(DataOrigin.CACHED, offline.origin)
        val otherUrl = url.newBuilder().addQueryParameter("q", "new").build()
        assertEquals(Outcome.Failure(AppError.Network), gateway.get(otherUrl, null))
    }

    @Test
    fun `network failure without cache maps to Network`() = runTest {
        val url = server.url("/down")
        server.shutdown()
        assertEquals(Outcome.Failure(AppError.Network), testGateway().get(url, null))
    }

    @Test
    fun `retry-after parsing supports seconds and http dates`() {
        assertEquals(120L, HttpGateway.parseRetryAfter("120"))
        assertEquals(3600L, HttpGateway.parseRetryAfter("999999"))
        val now = ZonedDateTime.parse("2026-09-25T10:00:00Z")
        assertEquals(90L, HttpGateway.parseRetryAfter("Fri, 25 Sep 2026 10:01:30 GMT", now))
        assertEquals(null, HttpGateway.parseRetryAfter("soon"))
    }

    @Test
    fun `user agent identifies the app and sanitises contact`() {
        assertEquals("RusMap-Android/0.1.0 (com.alex.rusmap; open-data map client)", UserAgent.build("0.1.0", null))
        val withContact = UserAgent.build("0.1.0", "https://example.org/contact (x)\n")
        assertTrue(withContact.endsWith("; +https://example.org/contactx)"), withContact)
    }
}
