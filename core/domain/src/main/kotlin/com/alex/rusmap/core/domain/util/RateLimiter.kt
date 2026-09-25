package com.alex.rusmap.core.domain.util

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.AppErrorException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.ceil

/**
 * Client-side request spacing for public providers (e.g. Nominatim: ≤1 request/second).
 *
 * Requests are serialised and spaced by [minIntervalMillis]. If a caller would have to wait longer than
 * [maxWaitMillis] (queue too long, or a server-imposed cool-down after HTTP 429), the call fails fast with
 * [AppError.RateLimited] instead of silently queueing — the UI then shows a "please wait" state.
 */
class RateLimiter(
    private val minIntervalMillis: Long,
    private val maxWaitMillis: Long = 5_000L,
    private val clock: MonotonicClock = MonotonicClock.SYSTEM,
) {
    private val mutex = Mutex()
    private var nextSlotAt: Long = Long.MIN_VALUE

    init {
        require(minIntervalMillis >= 0) { "interval must be >= 0" }
    }

    /** Waits for a slot (cancellable), then runs [block]. */
    suspend fun <T> withPermit(block: suspend () -> T): T {
        acquire()
        return block()
    }

    suspend fun acquire() {
        val waitMillis = mutex.withLock {
            val now = clock.nowMillis()
            val slot = if (nextSlotAt == Long.MIN_VALUE) now else maxOf(now, nextSlotAt)
            val wait = slot - now
            if (wait > maxWaitMillis) {
                throw AppErrorException(AppError.RateLimited(ceil(wait / 1000.0).toLong()))
            }
            nextSlotAt = slot + minIntervalMillis
            wait
        }
        if (waitMillis > 0) delay(waitMillis)
    }

    /** Server asked us to back off (HTTP 429 / Retry-After): block new requests for [millis]. */
    suspend fun coolDown(millis: Long) {
        mutex.withLock {
            val until = clock.nowMillis() + millis
            if (nextSlotAt == Long.MIN_VALUE || until > nextSlotAt) nextSlotAt = until
        }
    }

    /** Remaining cool-down in milliseconds (0 when a request could start immediately). */
    suspend fun remainingWaitMillis(): Long = mutex.withLock {
        if (nextSlotAt == Long.MIN_VALUE) 0L else (nextSlotAt - clock.nowMillis()).coerceAtLeast(0L)
    }
}
