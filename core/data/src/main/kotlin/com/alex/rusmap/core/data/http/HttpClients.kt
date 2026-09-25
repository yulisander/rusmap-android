package com.alex.rusmap.core.data.http

import okhttp3.Cache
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
 * Makes successful GET responses from API hosts cacheable for [ttlSecondsByHost] even when the provider
 * sends no caching headers (Nominatim requires clients to cache results). Map tiles are not affected.
 */
class ApiCacheInterceptor(private val ttlSecondsByHost: Map<String, Long>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)
        val ttl = ttlSecondsByHost[request.url.host] ?: return response
        if (request.method != "GET" || response.code != 200) return response
        return response.newBuilder()
            .removeHeader("Pragma")
            .header("Cache-Control", "public, max-age=$ttl")
            .build()
    }
}

object HttpClients {
    const val DEFAULT_CACHE_BYTES = 20L * 1024 * 1024

    fun create(
        userAgent: String,
        cacheDir: File?,
        apiCacheTtlSecondsByHost: Map<String, Long> = emptyMap(),
        cacheBytes: Long = DEFAULT_CACHE_BYTES,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor(UserAgentInterceptor(userAgent))
        .addNetworkInterceptor(ApiCacheInterceptor(apiCacheTtlSecondsByHost))
        .apply { if (cacheDir != null) cache(Cache(cacheDir, cacheBytes)) }
        .build()
}
