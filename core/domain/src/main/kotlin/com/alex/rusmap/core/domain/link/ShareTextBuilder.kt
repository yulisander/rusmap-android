package com.alex.rusmap.core.domain.link

import com.alex.rusmap.core.domain.format.CoordinateFormatter
import com.alex.rusmap.core.domain.format.DistanceFormatter
import com.alex.rusmap.core.domain.format.DurationFormatter
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.UnitSystem

/** Plain-text payloads for the Android Sharesheet (readable without RusMap installed). */
object ShareTextBuilder {

    fun place(title: String, address: String?, point: GeoPoint): String = buildString {
        appendLine(title)
        if (!address.isNullOrBlank() && address != title) appendLine(address)
        appendLine(CoordinateFormatter.decimal(point))
        appendLine("OpenStreetMap: ${DeepLinkBuilder.openStreetMap(point)}")
        append("RusMap: ${DeepLinkBuilder.place(point, title)}")
    }

    fun route(
        from: LabeledPoint?,
        to: LabeledPoint,
        via: List<LabeledPoint>,
        mode: TravelMode,
        distanceMeters: Double?,
        durationSeconds: Double?,
        units: UnitSystem,
    ): String = buildString {
        val fromLabel = from?.label ?: from?.point?.let { CoordinateFormatter.decimal(it) } ?: "моё местоположение"
        val toLabel = to.label ?: CoordinateFormatter.decimal(to.point)
        appendLine("Маршрут: $fromLabel → $toLabel")
        if (via.isNotEmpty()) appendLine("Через: " + via.joinToString(", ") { it.label ?: CoordinateFormatter.decimal(it.point) })
        val modeLabel = when (mode) {
            TravelMode.CAR -> "На автомобиле"
            TravelMode.WALK -> "Пешком"
            TravelMode.BIKE -> "На велосипеде"
            TravelMode.TRANSIT -> "На общественном транспорте"
        }
        if (distanceMeters != null && durationSeconds != null) {
            appendLine("$modeLabel: ${DistanceFormatter.format(distanceMeters, units)}, ${DurationFormatter.format(durationSeconds)}")
        } else {
            appendLine(modeLabel)
        }
        appendLine("Пункт назначения: ${DeepLinkBuilder.openStreetMap(to.point)}")
        append("RusMap: ${DeepLinkBuilder.route(from, to, via, mode)}")
    }
}
