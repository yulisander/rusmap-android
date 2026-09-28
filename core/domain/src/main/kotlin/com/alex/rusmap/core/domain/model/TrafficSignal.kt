package com.alex.rusmap.core.domain.model

/** Colour of a vehicle signal indication. */
enum class SignalPhase { RED, YELLOW, GREEN }

/** The movement of an approach that a signal indication governs. */
enum class SignalMovement {
    STRAIGHT,
    LEFT_TURN,
    U_TURN,

    /** A single signal for every movement of the approach. */
    ALL,

    PEDESTRIAN,
}

/**
 * One signal indication reported by a live signal phase and timing (SPaT) source, as it was at [observedAtMillis]
 * on the provider's clock. Never produced locally from a cycle plan: without a live source there are none.
 */
data class SignalIndication(
    val intersectionId: String,
    /** Where the marker belongs: the intersection (its centre as the source gives it). */
    val location: GeoPoint,
    /**
     * Direction of travel (degrees clockwise from north) of the vehicles that face this indication: traffic arriving from
     * the south and heading north is 0°. Null when the source does not say which approach it belongs to — such an
     * indication is never shown to a driver.
     */
    val travelBearingDegrees: Double?,
    val movement: SignalMovement,
    val phase: SignalPhase,
    /** Time left in [phase] at [observedAtMillis]; null when the source gives no countdown. */
    val remainingMillis: Long?,
    /** When the source measured this state (UTC epoch milliseconds, provider clock). */
    val observedAtMillis: Long,
)

/** What a traffic-light node of OpenStreetMap stands for. */
enum class StaticSignalKind {
    /** `highway=traffic_signals`: lights for vehicles, at a junction or at a crossing on the road. */
    VEHICLE,

    /**
     * `crossing=traffic_signals` or `crossing:signals=yes` without `highway=traffic_signals`: a crossing with lights for
     * pedestrians (the node is the crossing; lights for vehicles may be mapped apart or not at all).
     */
    CROSSING,
}

/**
 * A traffic light mapped in OpenStreetMap: where it stands and what it is for — nothing about its colour or timing,
 * which OpenStreetMap does not know.
 */
data class StaticSignal(val id: String, val location: GeoPoint, val kind: StaticSignalKind = StaticSignalKind.VEHICLE)

/** A signalised intersection covered by a live source. */
data class SignalSite(val id: String, val name: String?, val location: GeoPoint)

/** A provider's answer: indications plus, when known, the provider's own clock at the time of the answer. */
data class SignalSnapshot(
    val indications: List<SignalIndication>,
    /** The provider's clock when it answered (e.g. the HTTP `Date` header), to measure ages without trusting the phone's clock. */
    val providerNowMillis: Long? = null,
)

/** Whether a live signal source is available. */
sealed interface SignalSourceStatus {
    /** A real source is configured (its name is shown in the settings). */
    data class Live(val sourceName: String) : SignalSourceStatus

    /** No source: e.g. the official API needs a key that has not been entered. [reason] is a stable code for the UI. */
    data class NotConfigured(val reason: String) : SignalSourceStatus

    /** Debug builds only: fictional timing for UI tests, labelled as such on the map; absent from release builds. */
    data object DebugFake : SignalSourceStatus
}
