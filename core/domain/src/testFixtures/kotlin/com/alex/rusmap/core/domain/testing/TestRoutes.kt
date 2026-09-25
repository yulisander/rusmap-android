package com.alex.rusmap.core.domain.testing

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.Maneuver
import com.alex.rusmap.core.domain.model.ManeuverModifier
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.RouteStep
import com.alex.rusmap.core.domain.model.TravelMode

/**
 * An L-shaped test route in Seoul: ~1 km east, then ~1 km north, with depart/turn/arrive steps.
 */
fun testLRoute(id: String = "r1", durationSeconds: Double = 300.0): Route {
    val start = GeoPoint(37.5600, 126.9700)
    val corner = GeoMath.destination(start, 90.0, 1000.0)
    val end = GeoMath.destination(corner, 0.0, 1000.0)
    val geometry = buildList {
        for (i in 0..10) add(GeoMath.interpolate(start, corner, i / 10.0))
        for (i in 1..10) add(GeoMath.interpolate(corner, end, i / 10.0))
    }
    fun step(type: ManeuverType, modifier: ManeuverModifier?, at: GeoPoint, text: String, dist: Double) = RouteStep(
        maneuver = Maneuver(type, modifier, at),
        roadName = "Тестовая улица",
        roadRef = null,
        distanceMeters = dist,
        durationSeconds = dist / 10.0,
        instruction = text,
        spokenInstruction = text,
    )
    return Route(
        id = id,
        mode = TravelMode.CAR,
        distanceMeters = GeoMath.pathLengthMeters(geometry),
        durationSeconds = durationSeconds,
        geometry = geometry,
        steps = listOf(
            step(ManeuverType.DEPART, null, start, "Двигайтесь на восток", 1000.0),
            step(ManeuverType.TURN, ManeuverModifier.LEFT, corner, "Поверните налево", 1000.0),
            step(ManeuverType.ARRIVE, null, end, "Вы прибыли в пункт назначения", 0.0),
        ),
        providerId = "fake",
    )
}
