package com.alex.rusmap.core.domain.route

/**
 * Reroute policy: request a new route only after [consecutiveRequired] off-route updates that also span at least
 * [minOffRouteMillis], no more often than [minIntervalMillis] (doubled after each failed attempt, up to
 * [maxBackoffMillis]) and at most [maxReroutesPerWindow] times per [windowMillis]. Together this protects the
 * rate-limited public routing service from reroute storms caused by GPS noise or a provider outage.
 */
class RerouteDecider(
    private val consecutiveRequired: Int = 3,
    private val minIntervalMillis: Long = 15_000L,
    private val minOffRouteMillis: Long = 0L,
    private val maxBackoffMillis: Long = 120_000L,
    private val maxReroutesPerWindow: Int = 6,
    private val windowMillis: Long = 10 * 60_000L,
) {
    private var consecutiveOffRoute = 0
    private var offRouteSince: Long? = null
    private var lastRerouteAt: Long? = null
    private var failures = 0
    private val recent = ArrayDeque<Long>()

    /** Returns true when the caller should request a new route now. */
    fun onProgress(offRoute: Boolean, nowMillis: Long): Boolean {
        if (!offRoute) {
            consecutiveOffRoute = 0
            offRouteSince = null
            return false
        }
        consecutiveOffRoute++
        val since = offRouteSince ?: nowMillis.also { offRouteSince = it }
        if (consecutiveOffRoute < consecutiveRequired || nowMillis - since < minOffRouteMillis) return false
        val last = lastRerouteAt
        if (last != null && nowMillis - last < currentIntervalMillis()) return false
        while (recent.isNotEmpty() && nowMillis - recent.first() >= windowMillis) recent.removeFirst()
        if (recent.size >= maxReroutesPerWindow) return false
        lastRerouteAt = nowMillis
        recent.addLast(nowMillis)
        consecutiveOffRoute = 0
        offRouteSince = null
        return true
    }

    /** The provider could not deliver a route: wait longer before the next attempt. */
    fun onRerouteFailed() {
        failures++
    }

    fun onRerouteSucceeded() {
        failures = 0
    }

    /** Current minimum spacing between two reroute requests, including the failure backoff. */
    fun currentIntervalMillis(): Long {
        val backedOff = minIntervalMillis shl failures.coerceAtMost(MAX_BACKOFF_STEPS)
        return backedOff.coerceAtMost(maxOf(maxBackoffMillis, minIntervalMillis))
    }

    fun reset() {
        consecutiveOffRoute = 0
        offRouteSince = null
        lastRerouteAt = null
        failures = 0
        recent.clear()
    }

    private companion object {
        const val MAX_BACKOFF_STEPS = 6
    }
}
