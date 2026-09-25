package com.alex.rusmap.core.domain.route

/**
 * Reroute hook policy: request a new route only after [consecutiveRequired] off-route updates and
 * no more often than [minIntervalMillis] (protects the rate-limited public routing service).
 */
class RerouteDecider(
    private val consecutiveRequired: Int = 3,
    private val minIntervalMillis: Long = 15_000L,
) {
    private var consecutiveOffRoute = 0
    private var lastRerouteAt: Long? = null

    /** Returns true when the caller should request a new route now. */
    fun onProgress(offRoute: Boolean, nowMillis: Long): Boolean {
        consecutiveOffRoute = if (offRoute) consecutiveOffRoute + 1 else 0
        if (consecutiveOffRoute < consecutiveRequired) return false
        val last = lastRerouteAt
        if (last != null && nowMillis - last < minIntervalMillis) return false
        lastRerouteAt = nowMillis
        consecutiveOffRoute = 0
        return true
    }

    fun reset() {
        consecutiveOffRoute = 0
        lastRerouteAt = null
    }
}
