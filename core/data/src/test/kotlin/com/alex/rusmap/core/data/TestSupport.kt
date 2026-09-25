package com.alex.rusmap.core.data

import com.alex.rusmap.core.data.http.HttpClients
import com.alex.rusmap.core.data.http.HttpGateway
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import java.io.File

internal object Fixtures {
    fun read(name: String): String =
        requireNotNull(Fixtures::class.java.getResourceAsStream("/fixtures/$name")) { "missing fixture $name" }
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
}

internal fun jsonResponse(body: String, code: Int = 200) = MockResponse()
    .setResponseCode(code)
    .setHeader("Content-Type", "application/json; charset=utf-8")
    .setBody(body)

internal const val TEST_UA = "RusMap-Android/test (com.alex.rusmap; open-data map client)"

internal fun testClient(cacheDir: File? = null, ttlByHost: Map<String, Long> = emptyMap()): OkHttpClient =
    HttpClients.create(TEST_UA, cacheDir, { url -> ttlByHost[url.host] })

internal fun testGateway(cacheDir: File? = null, ttlByHost: Map<String, Long> = emptyMap()) =
    HttpGateway(testClient(cacheDir, ttlByHost))
