package com.alex.rusmap.core.data.http

import okhttp3.Cache
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.File
import java.util.concurrent.TimeUnit

/** Builds the identifying User-Agent required by Nominatim/FOSSGIS usage policies. */
object UserAgent {
    fun build(appVersion: String, contact: String?): String {
        val safeVersion = appVersion.filter { it.isLetterOrDigit() || it in ".-_" }.ifEmpty { "0" }
        val safeContact = contact?.trim()?.filter { it.code in 0x21..0x7e && it != '(' && it != ')' }?.takeIf { it.isNotEmpty() }
        val suffix = safeContact?.let { "; +$it" }.orEmpty()
        return "RusMap-Android/$safeVersion (com.alex.rusmap; open-data map client$suffix)"
    }
}

class UserAgentInterceptor(private val userAgent: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
}

/**
 * Makes successful GET responses of provider APIs cacheable for [ttlSeconds] (policy decided per URL)
 * even when the provider sends no caching headers (Nominatim requires clients to cache results).
 */
class ApiCacheInterceptor(private val ttlSeconds: (HttpUrl) -> Long?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        val ttl = ttlSeconds(request.url) ?: return response
        if (request.method != "GET" || response.code != 200) return response
        return response.newBuilder()
            .removeHeader("Pragma")
            .header("Cache-Control", "public, max-age=$ttl")
            .build()
    }
}

/** Cache lifetimes for provider API answers, keyed by API path so user-configured hosts are covered too. */
object ProviderCachePolicy {
    fun ttlSeconds(url: HttpUrl): Long? {
        val path = url.encodedPath
        return when {
            path.endsWith("/search") || path.endsWith("/reverse") -> 24 * 3600L
            path.contains("/route/v1/") -> 3600L
            path.endsWith("/interpreter") -> 1800L
            path.contains("/styles/") -> 12 * 3600L
            else -> null
        }
    }
}

object HttpClients {
    const val DEFAULT_CACHE_BYTES = 20L * 1024 * 1024

    /** Client for provider APIs (geocoding, routing, POI, style JSON): disk cache + cache policy. */
    fun create(
        userAgent: String,
        cacheDir: File?,
        cacheTtlSeconds: (HttpUrl) -> Long? = ProviderCachePolicy::ttlSeconds,
        cacheBytes: Long = DEFAULT_CACHE_BYTES,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor(UserAgentInterceptor(userAgent))
        .addNetworkInterceptor(ApiCacheInterceptor(cacheTtlSeconds))
        .apply { if (cacheDir != null) cache(Cache(cacheDir, cacheBytes)) }
        .build()

    /**
     * Client handed to MapLibre for tiles/glyphs/sprites: same User-Agent, no extra HTTP cache
     * (MapLibre keeps its own ambient cache) and the provider's own caching headers untouched.
     */
    fun createForMap(userAgent: String): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(UserAgentInterceptor(userAgent))
        .build()
}
