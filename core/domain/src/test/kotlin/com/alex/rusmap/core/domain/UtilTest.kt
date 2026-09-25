package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.AppErrorException
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.error.outcomeOf
import com.alex.rusmap.core.domain.util.MonotonicClock
import com.alex.rusmap.core.domain.util.RateLimiter
import com.alex.rusmap.core.domain.util.TtlLruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class UtilTest {
    @Test
    fun `rate limiter spaces requests by the minimum interval`() = runTest {
        val limiter = RateLimiter(minIntervalMillis = 1000, maxWaitMillis = 10_000, clock = { testScheduler.currentTime })
        val starts = (1..3).map { async { limiter.withPermit { testScheduler.currentTime } } }.awaitAll()
        assertEquals(listOf(0L, 1000L, 2000L), starts)
    }

    @Test
    fun `rate limiter fails fast when the wait would exceed the maximum`() = runTest {
        val limiter = RateLimiter(minIntervalMillis = 1000, maxWaitMillis = 1500, clock = { testScheduler.currentTime })
        val results = (1..3).map { async { runCatching { limiter.acquire(); testScheduler.currentTime } } }.awaitAll()
        assertEquals(0L, results[0].getOrThrow())
        assertEquals(1000L, results[1].getOrThrow())
        val queued = assertIs<AppErrorException>(results[2].exceptionOrNull())
        assertEquals(AppError.RateLimited(2L), queued.error)
    }

    @Test
    fun `rate limiter honours server cool-down`() = runTest {
        val limiter = RateLimiter(minIntervalMillis = 1000, maxWaitMillis = 1500, clock = { testScheduler.currentTime })
        limiter.coolDown(60_000)
        val error = assertFailsWith<AppErrorException> { limiter.acquire() }
        assertEquals(AppError.RateLimited(60L), error.error)
    }

    @Test
    fun `rate limiter reports remaining cool-down`() = runTest {
        val limiter = RateLimiter(minIntervalMillis = 1000, clock = { testScheduler.currentTime })
        assertEquals(0L, limiter.remainingWaitMillis())
        limiter.coolDown(30_000)
        assertEquals(30_000L, limiter.remainingWaitMillis())
    }

    @Test
    fun `ttl lru cache expires and evicts`() {
        var now = 0L
        val cache = TtlLruCache<String, Int>(maxEntries = 2, ttlMillis = 100, clock = MonotonicClock { now })
        cache.put("a", 1)
        cache.put("b", 2)
        assertEquals(1, cache.get("a"))
        now = 50
        cache.put("c", 3) // evicts the least recently used entry: b
        assertNull(cache.get("b"))
        now = 101
        assertNull(cache.get("a"))
        assertEquals(3, cache.get("c"))
        cache.clear()
        assertEquals(0, cache.size)
    }

    @Test
    fun `outcomeOf maps exceptions and rethrows cancellation`() = runTest {
        assertEquals(Outcome.Failure(AppError.Timeout), outcomeOf { throw SocketTimeoutException() })
        assertEquals(Outcome.Failure(AppError.Network), outcomeOf { throw IOException("x") })
        assertEquals(Outcome.Failure(AppError.NoRoute), outcomeOf { throw AppErrorException(AppError.NoRoute) })
        assertEquals(Outcome.Success(5), outcomeOf { 5 })
        assertFailsWith<CancellationException> { outcomeOf { throw CancellationException("stop") } }
    }
}
