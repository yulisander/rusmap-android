package com.alex.rusmap.data.cache

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.maplibre.android.offline.OfflineManager
import kotlin.coroutines.resume

/** Cache operations used by settings (fake in tests). */
interface CacheControl {
    suspend fun apiCacheBytes(): Long
    suspend fun clearApiCache()
    suspend fun clearMapCache(): Boolean
    suspend fun setMapCacheLimitMb(megabytes: Int): Boolean
}

/** Local caches: provider API answers (OkHttp) and map tiles (MapLibre ambient cache). */
class CacheManager(private val context: Context, private val apiClient: OkHttpClient) : CacheControl {

    override suspend fun apiCacheBytes(): Long = withContext(Dispatchers.IO) { runCatching { apiClient.cache?.size() ?: 0L }.getOrDefault(0L) }

    override suspend fun clearApiCache() {
        withContext(Dispatchers.IO) { runCatching { apiClient.cache?.evictAll() } }
    }

    /** Clears viewed-area map tiles; returns false if MapLibre reported an error. */
    override suspend fun clearMapCache(): Boolean = withContext(Dispatchers.Main.immediate) { clearMapCacheOnMain() }

    private suspend fun clearMapCacheOnMain(): Boolean = suspendCancellableCoroutine { cont ->
        OfflineManager.getInstance(context).clearAmbientCache(object : OfflineManager.FileSourceCallback {
            override fun onSuccess() {
                if (cont.isActive) cont.resume(true)
            }

            override fun onError(message: String) {
                if (cont.isActive) cont.resume(false)
            }
        })
    }

    override suspend fun setMapCacheLimitMb(megabytes: Int): Boolean =
        withContext(Dispatchers.Main.immediate) { setMapCacheLimitOnMain(megabytes) }

    private suspend fun setMapCacheLimitOnMain(megabytes: Int): Boolean = suspendCancellableCoroutine { cont ->
        OfflineManager.getInstance(context).setMaximumAmbientCacheSize(
            megabytes.toLong() * 1024 * 1024,
            object : OfflineManager.FileSourceCallback {
                override fun onSuccess() {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onError(message: String) {
                    if (cont.isActive) cont.resume(false)
                }
            },
        )
    }
}
