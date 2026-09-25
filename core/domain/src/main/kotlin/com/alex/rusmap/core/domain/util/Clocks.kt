package com.alex.rusmap.core.domain.util

/** Monotonic milliseconds for rate limiting/caching; injectable for virtual-time tests. */
fun interface MonotonicClock {
    fun nowMillis(): Long

    companion object {
        val SYSTEM = MonotonicClock { System.nanoTime() / 1_000_000L }
    }
}

/** Wall-clock milliseconds since epoch (timestamps stored in history/favourites). */
fun interface WallClock {
    fun nowMillis(): Long

    companion object {
        val SYSTEM = WallClock { System.currentTimeMillis() }
    }
}
