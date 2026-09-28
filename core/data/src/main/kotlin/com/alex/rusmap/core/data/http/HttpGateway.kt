package com.alex.rusmap.core.data.http

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.AppErrorException
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.util.RateLimiter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A received HTTP answer (any status) with where it came from. [dateMillis] is the server's clock from its `Date` header
 * (whole seconds), when it sent one.
 */
data class HttpAnswer(val code: Int, val body: String, val origin: DataOrigin, val dateMillis: Long? = null)

/**
 * Single entry point for provider HTTP calls:
 *  1. fresh cached answer → returned without touching the network or the rate limiter;
 *  2. otherwise waits for the provider's [RateLimiter] slot and calls the network;
 *  3. HTTP 429 → provider cool-down + [AppError.RateLimited];
 *  4. network failure → stale cached copy (marked [DataOrigin.CACHED]) or [AppError.Network]/[AppError.Timeout].
 * A fresh cached answer is marked [DataOrigin.CACHED] as well while [isOnline] says there is no network, so that it is
 * not presented as live. Cancellation of the coroutine cancels the OkHttp call.
 *
 * Reading an answer (and the disk cache) happens on [io], never on the caller's thread: view models call from the main
 * thread, and when a server closes the connection after its answer, finishing the body writes to the TLS socket —
 * Android then ends the app with `NetworkOnMainThreadException` (seen with Overpass on 2026-09-28). Only the wait for the
 * rate limiter stays on the caller's dispatcher.
 */
class HttpGateway(
    private val client: OkHttpClient,
    /** Whether the device has a network now (on Android: the default network has internet access). */
    private val isOnline: () -> Boolean = { true },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    /**
     * @param markCachedWhileOffline false where the screen already says that the device is offline (the map style: the map
     *   shows its own offline banner).
     * @param live true for data that is only valid as it is now (traffic signal timing): never read from or written to the
     *   cache, and no old copy when the network fails.
     */
    suspend fun get(
        url: HttpUrl,
        limiter: RateLimiter?,
        accept: String = "application/json",
        markCachedWhileOffline: Boolean = true,
        live: Boolean = false,
    ): Outcome<HttpAnswer> {
        val request = Request.Builder().url(url).header("Accept", accept).get()
            .apply { if (live) cacheControl(CacheControl.Builder().noCache().noStore().build()) }
            .build()
        val fresh = if (live) null else withContext(io) { cacheOnly(request, allowStale = false) }
        if (fresh != null) return Outcome.Success(if (markCachedWhileOffline) fresh.copy(origin = cachedOrigin()) else fresh)
        return try {
            limiter?.acquire()
            val (answer, retryAfter) = withContext(io) { client.newCall(request).await().use { it.read(DataOrigin.LIVE) } }
            if (answer.code == 429) {
                val seconds = retryAfter ?: DEFAULT_COOL_DOWN_SECONDS
                limiter?.coolDown(seconds * 1000)
                Outcome.Failure(AppError.RateLimited(seconds))
            } else {
                Outcome.Success(answer)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AppErrorException) {
            Outcome.Failure(e.error)
        } catch (e: IOException) {
            val stale = if (live) null else withContext(io) { cacheOnly(request, allowStale = true) }
            when {
                stale != null -> Outcome.Success(stale.copy(origin = DataOrigin.CACHED))
                e is InterruptedIOException -> Outcome.Failure(AppError.Timeout)
                else -> Outcome.Failure(AppError.Network)
            }
        }
    }

    /** Origin of an answer served from a cache now: as good as live while online, [DataOrigin.CACHED] while offline. */
    fun cachedOrigin(): DataOrigin = if (isOnline()) DataOrigin.LIVE else DataOrigin.CACHED

    private suspend fun cacheOnly(request: Request, allowStale: Boolean): HttpAnswer? {
        if (client.cache == null) return null
        val control = if (allowStale) {
            CacheControl.FORCE_CACHE
        } else {
            CacheControl.Builder().onlyIfCached().build()
        }
        return try {
            client.newCall(request.newBuilder().cacheControl(control).build()).await().use { response ->
                if (!response.isSuccessful) null else response.read(DataOrigin.LIVE).first
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: AppErrorException) {
            null
        }
    }

    /** Reads the body (bounded by [MAX_BODY_BYTES]) and the `Retry-After` header. */
    private fun Response.read(origin: DataOrigin): Pair<HttpAnswer, Long?> {
        val source = body?.source()
        val text = if (source == null) {
            ""
        } else {
            if (source.request(MAX_BODY_BYTES + 1)) throw AppErrorException(AppError.Parse)
            source.buffer.readUtf8()
        }
        return HttpAnswer(code, text, origin, dateMillis = parseDate(header("Date"))) to parseRetryAfter(header("Retry-After"))
    }

    companion object {
        const val MAX_BODY_BYTES = 4L * 1024 * 1024
        const val DEFAULT_COOL_DOWN_SECONDS = 60L

        /** An HTTP date (`Date` header) as epoch milliseconds, or null. */
        fun parseDate(value: String?): Long? = value?.takeIf { it.isNotBlank() }?.let {
            runCatching { ZonedDateTime.parse(it.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
        }

        /** `Retry-After` is either delta-seconds or an HTTP date. */
        fun parseRetryAfter(value: String?, now: ZonedDateTime = ZonedDateTime.now()): Long? {
            if (value.isNullOrBlank()) return null
            value.trim().toLongOrNull()?.let { return it.coerceIn(1, 3600) }
            return runCatching {
                val date = ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                Duration.between(now, date).seconds.coerceIn(1, 3600)
            }.getOrNull()
        }
    }
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}
