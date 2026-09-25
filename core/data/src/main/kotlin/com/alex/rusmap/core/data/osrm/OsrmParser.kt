package com.alex.rusmap.core.data.osrm

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.geo.PolylineCodec
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Maneuver
import com.alex.rusmap.core.domain.model.ManeuverModifier
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteStep
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.route.RussianInstructionBuilder
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class OsrmResponse(
    val code: String,
    val message: String? = null,
    val routes: List<OsrmRoute> = emptyList(),
)

@Serializable
internal data class OsrmRoute(
    val distance: Double,
    val duration: Double,
    val geometry: String? = null,
    val legs: List<OsrmLeg> = emptyList(),
)

@Serializable
internal data class OsrmLeg(
    val distance: Double = 0.0,
    val duration: Double = 0.0,
    val summary: String? = null,
    val steps: List<OsrmStep> = emptyList(),
)

@Serializable
internal data class OsrmStep(
    val distance: Double = 0.0,
    val duration: Double = 0.0,
    val name: String? = null,
    val ref: String? = null,
    val maneuver: OsrmManeuver,
)

@Serializable
internal data class OsrmManeuver(
    val location: List<Double>,
    val type: String,
    val modifier: String? = null,
    @SerialName("bearing_before") val bearingBefore: Int = 0,
    @SerialName("bearing_after") val bearingAfter: Int = 0,
    val exit: Int? = null,
)

/** Result of parsing an OSRM answer: routes or a mapped provider error. */
sealed interface OsrmParseResult {
    data class Routes(val routes: List<Route>) : OsrmParseResult
    data class Error(val error: AppError) : OsrmParseResult
}

object OsrmParser {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    fun parse(body: String, mode: TravelMode, providerId: String): OsrmParseResult {
        val response = json.decodeFromString<OsrmResponse>(body)
        if (response.code != "Ok") return OsrmParseResult.Error(mapErrorCode(response.code))
        val routes = response.routes.mapIndexedNotNull { index, route -> route.toDomain(index, mode, providerId) }
        return OsrmParseResult.Routes(routes)
    }

    /** OSRM error codes → structured errors (https://project-osrm.org/docs/v5.24.0/api/#responses). */
    fun mapErrorCode(code: String?): AppError = when (code) {
        "NoRoute" -> AppError.NoRoute
        "NoSegment" -> AppError.PointNotRoutable
        "TooBig" -> AppError.InvalidInput("too-many-points")
        "InvalidValue", "InvalidQuery", "InvalidOptions", "InvalidUrl", "InvalidService", "InvalidVersion" ->
            AppError.InvalidInput(code)
        else -> AppError.Unexpected("osrm:${code ?: "unknown"}")
    }

    private fun OsrmRoute.toDomain(index: Int, mode: TravelMode, providerId: String): Route? {
        val encoded = geometry ?: return null
        val points = runCatching { PolylineCodec.decode(encoded, precision = 6) }.getOrNull() ?: return null
        if (points.size < 2) return null
        val steps = legs.flatMapIndexed { legIndex, leg ->
            leg.steps.mapNotNull { it.toDomain(mode, legIndex, isLastLeg = legIndex == legs.lastIndex) }
        }
        return Route(
            id = "osrm-${mode.name.lowercase()}-$index-${encoded.hashCode().toUInt().toString(16)}",
            mode = mode,
            distanceMeters = distance,
            durationSeconds = duration,
            geometry = points,
            steps = steps,
            summary = legs.mapNotNull { it.summary?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
                .joinToString(", ").ifEmpty { null },
            providerId = providerId,
        )
    }

    private fun OsrmStep.toDomain(mode: TravelMode, legIndex: Int, isLastLeg: Boolean): RouteStep? {
        val loc = maneuver.location
        if (loc.size < 2 || !GeoPoint.isValid(loc[1], loc[0])) return null
        val domainManeuver = Maneuver(
            type = maneuverType(maneuver.type),
            modifier = modifier(maneuver.modifier),
            location = GeoPoint(loc[1], loc[0]),
            bearingBefore = maneuver.bearingBefore,
            bearingAfter = maneuver.bearingAfter,
            exit = maneuver.exit,
        )
        val roadName = name?.trim()?.takeIf { it.isNotEmpty() }
        val roadRef = ref?.trim()?.takeIf { it.isNotEmpty() }
        val instruction = RussianInstructionBuilder.build(domainManeuver, roadName, roadRef, mode, isLastLeg)
        return RouteStep(
            maneuver = domainManeuver,
            roadName = roadName,
            roadRef = roadRef,
            distanceMeters = distance,
            durationSeconds = duration,
            instruction = instruction.text,
            spokenInstruction = instruction.spoken,
            legIndex = legIndex,
        )
    }

    fun maneuverType(value: String): ManeuverType = when (value) {
        "depart" -> ManeuverType.DEPART
        "arrive" -> ManeuverType.ARRIVE
        "turn" -> ManeuverType.TURN
        "new name" -> ManeuverType.NEW_NAME
        "continue" -> ManeuverType.CONTINUE
        "merge" -> ManeuverType.MERGE
        "on ramp" -> ManeuverType.ON_RAMP
        "off ramp" -> ManeuverType.OFF_RAMP
        "fork" -> ManeuverType.FORK
        "end of road" -> ManeuverType.END_OF_ROAD
        "roundabout" -> ManeuverType.ROUNDABOUT
        "rotary" -> ManeuverType.ROTARY
        "roundabout turn" -> ManeuverType.ROUNDABOUT_TURN
        "exit roundabout" -> ManeuverType.EXIT_ROUNDABOUT
        "exit rotary" -> ManeuverType.EXIT_ROTARY
        "use lane" -> ManeuverType.USE_LANE
        "notification" -> ManeuverType.NOTIFICATION
        else -> ManeuverType.UNKNOWN
    }

    fun modifier(value: String?): ManeuverModifier? = when (value) {
        "uturn" -> ManeuverModifier.UTURN
        "sharp right" -> ManeuverModifier.SHARP_RIGHT
        "right" -> ManeuverModifier.RIGHT
        "slight right" -> ManeuverModifier.SLIGHT_RIGHT
        "straight" -> ManeuverModifier.STRAIGHT
        "slight left" -> ManeuverModifier.SLIGHT_LEFT
        "left" -> ManeuverModifier.LEFT
        "sharp left" -> ManeuverModifier.SHARP_LEFT
        else -> null
    }
}
