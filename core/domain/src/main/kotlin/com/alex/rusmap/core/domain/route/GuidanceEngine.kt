package com.alex.rusmap.core.domain.route

import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Route

/** Tunables of [GuidanceEngine]. [SIMULATION] keeps the preview's behaviour; [LIVE] is stricter for real GPS. */
data class GuidanceConfig(
    /** Entering "off route" needs this distance from the route (plus the fix's accuracy allowance). */
    val offRouteEnterMeters: Double = 50.0,
    /** Leaving "off route" again needs this smaller distance (hysteresis against flapping). */
    val offRouteExitMeters: Double = 30.0,
    /** Cap on how much a poor accuracy may widen the thresholds. */
    val maxAccuracyAllowanceMeters: Double = 50.0,
    val arrivalMeters: Double = 25.0,
    val arrivalAccuracyAllowanceMeters: Double = 25.0,
    val rerouteConsecutive: Int = 3,
    val rerouteMinOffRouteMillis: Long = 0L,
    val rerouteIntervalMillis: Long = 15_000L,
    val rerouteMaxBackoffMillis: Long = 120_000L,
    val reroutesPerWindow: Int = 6,
    val rerouteWindowMillis: Long = 10 * 60_000L,
) {
    companion object {
        val SIMULATION = GuidanceConfig()
        val LIVE = GuidanceConfig(rerouteMinOffRouteMillis = 5_000L)
    }
}

/** Result of one position update. */
data class GuidanceUpdate(
    /** Progress with [RouteProgress.offRoute]/[RouteProgress.arrived] reflecting the engine's hysteresis state. */
    val progress: RouteProgress,
    val deviating: Boolean,
    /** The caller should request a new route from the current position now. */
    val requestReroute: Boolean,
    /** Phrases to speak, in order. */
    val speech: List<String>,
    /** True only for the update that reached the destination. */
    val arrivedNow: Boolean,
)

/**
 * Turn-by-turn guidance logic shared by the live GPS mode and the simulated preview: projects positions onto the
 * route ([RouteProgressTracker], robust on out-and-back segments), keeps an off-route state with hysteresis,
 * applies the [RerouteDecider] policy, plans manoeuvre announcements and detects arrival. Pure and deterministic;
 * the caller owns I/O (location, speech, routing requests).
 */
class GuidanceEngine(route: Route, private val config: GuidanceConfig = GuidanceConfig.LIVE) {
    var route: Route = route
        private set

    var arrived: Boolean = false
        private set

    private var tracker = newTracker(route)
    private val announcer = GuidanceAnnouncer(route.mode)
    private val decider = RerouteDecider(
        consecutiveRequired = config.rerouteConsecutive,
        minIntervalMillis = config.rerouteIntervalMillis,
        minOffRouteMillis = config.rerouteMinOffRouteMillis,
        maxBackoffMillis = config.rerouteMaxBackoffMillis,
        maxReroutesPerWindow = config.reroutesPerWindow,
        windowMillis = config.rerouteWindowMillis,
    )
    private var deviating = false

    /**
     * @param trusted whether this fix may change the off-route state and count towards a reroute (false for coarse
     *   fixes: they still move the progress, but cannot prove a departure).
     * @param mayReroute false while a new route would start at the same far road anyway (the user is on their way to
     *   a route that could not start where they are): the off-route state still follows the fixes, but no reroute is
     *   asked for, nor counted against the reroute limits.
     */
    fun update(
        position: GeoPoint,
        nowMillis: Long,
        accuracyMeters: Double? = null,
        headingDegrees: Double? = null,
        trusted: Boolean = true,
        mayReroute: Boolean = true,
    ): GuidanceUpdate {
        val allowance = (accuracyMeters ?: 0.0).coerceIn(0.0, config.maxAccuracyAllowanceMeters)
        val raw = tracker.update(position, allowance, headingDegrees)
        if (trusted) {
            deviating = if (deviating) {
                raw.distanceFromRouteMeters > config.offRouteExitMeters + allowance / 2
            } else {
                raw.distanceFromRouteMeters > config.offRouteEnterMeters + allowance
            }
        }
        val reroute = trusted && mayReroute && !arrived && decider.onProgress(deviating, nowMillis)
        val speech = mutableListOf<String>()
        var arrivedNow = false
        if (!arrived && !deviating) {
            announcer.onProgress(raw, nextIsFinal = raw.currentStepIndex + 1 == route.steps.lastIndex)?.let(speech::add)
            val arrivalRadius = config.arrivalMeters + minOf(allowance, config.arrivalAccuracyAllowanceMeters)
            if (raw.distanceRemainingMeters <= arrivalRadius) {
                arrived = true
                arrivedNow = true
                speech += ARRIVED_SPEECH
            }
        }
        return GuidanceUpdate(
            progress = raw.copy(offRoute = deviating, arrived = arrived),
            deviating = deviating,
            requestReroute = reroute && !arrived,
            speech = speech,
            arrivedNow = arrivedNow,
        )
    }

    /** A new route (reroute result) replaces the current one; the reroute cooldown history is kept. */
    fun replaceRoute(newRoute: Route) {
        route = newRoute
        tracker = newTracker(newRoute)
        announcer.reset()
        deviating = false
        decider.onRerouteSucceeded()
    }

    fun onRerouteFailed() = decider.onRerouteFailed()

    /** Direction of the current route at [distanceAlong] metres (camera heading while standing still). */
    fun routeBearingAt(distanceAlong: Double): Double = tracker.bearingAt(distanceAlong)

    private fun newTracker(route: Route) = RouteProgressTracker(
        route,
        offRouteThresholdMeters = config.offRouteEnterMeters,
        arrivalThresholdMeters = config.arrivalMeters,
    )

    companion object {
        const val ARRIVED_SPEECH = "Вы прибыли в пункт назначения."
    }
}
