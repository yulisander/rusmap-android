package com.alex.rusmap.core.domain.util

/**
 * Small thread-safe LRU cache with per-entry time-to-live. Used to honour provider caching requirements
 * (Nominatim: "results must be cached on your side") and to avoid repeated identical requests.
 */
class TtlLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMillis: Long,
    private val clock: MonotonicClock = MonotonicClock.SYSTEM,
) {
    private data class Entry<V>(val value: V, val storedAt: Long)

    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean = size > maxEntries
    }

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(ttlMillis > 0) { "ttl must be positive" }
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = map[key] ?: return null
        if (clock.nowMillis() - entry.storedAt > ttlMillis) {
            map.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V) {
        map[key] = Entry(value, clock.nowMillis())
    }

    @Synchronized
    fun clear() = map.clear()

    @get:Synchronized
    val size: Int get() = map.size
}
