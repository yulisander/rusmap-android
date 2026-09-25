package com.alex.rusmap.core.data.demo

import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.IndoorBuilding
import com.alex.rusmap.core.domain.model.IndoorFloor
import com.alex.rusmap.core.domain.model.IndoorRoom
import com.alex.rusmap.core.domain.model.IndoorRoomKind
import com.alex.rusmap.core.domain.model.TransitLine
import com.alex.rusmap.core.domain.model.TransitVehicle
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class TransitFixtureDto(
    val notice: String,
    val lines: List<LineDto>,
    val stops: List<StopDto>,
    val alerts: List<AlertDto>,
)

@Serializable
internal data class LineDto(
    val id: String, val shortName: String, val longName: String, val vehicle: String, val color: String, val headwayMinutes: Int,
)

@Serializable
internal data class StopDto(
    val id: String, val name: String, val lineIds: List<String>, val offsetNorthMeters: Double, val offsetEastMeters: Double,
)

@Serializable
internal data class AlertDto(val id: String, val title: String, val description: String, val severity: String, val lineIds: List<String>)

@Serializable
internal data class IndoorFixtureDto(val notice: String, val buildings: List<BuildingDto>)

@Serializable
internal data class BuildingDto(
    val id: String, val name: String, val widthMeters: Double, val depthMeters: Double, val floors: List<FloorDto>,
)

@Serializable
internal data class FloorDto(val level: Int, val name: String, val rooms: List<RoomDto>)

@Serializable
internal data class RoomDto(
    val id: String, val name: String, val kind: String, val x: Double, val y: Double, val width: Double, val height: Double,
)

/** Deterministic fictional fixtures bundled as Java resources (packaged into the APK). */
object DemoFixtures {
    private val json = Json { ignoreUnknownKeys = false }

    private fun read(name: String): String {
        val stream = DemoFixtures::class.java.getResourceAsStream("/com/alex/rusmap/core/data/demo/$name")
            ?: error("missing demo fixture $name")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    internal val transit: TransitFixtureDto by lazy { json.decodeFromString(read("transit.json")) }

    val transitLines: List<Pair<TransitLine, Int>> by lazy {
        transit.lines.map { line ->
            TransitLine(
                id = line.id,
                shortName = line.shortName,
                longName = line.longName,
                vehicle = TransitVehicle.valueOf(line.vehicle),
                color = parseColor(line.color),
            ) to line.headwayMinutes
        }
    }

    val indoorBuildings: List<IndoorBuilding> by lazy {
        json.decodeFromString<IndoorFixtureDto>(read("indoor.json")).buildings.map { b ->
            IndoorBuilding(
                id = b.id,
                name = b.name,
                location = null,
                widthMeters = b.widthMeters,
                depthMeters = b.depthMeters,
                floors = b.floors.sortedBy { it.level }.map { f ->
                    IndoorFloor(
                        level = f.level,
                        name = f.name,
                        rooms = f.rooms.map { r ->
                            IndoorRoom(r.id, r.name, IndoorRoomKind.valueOf(r.kind), r.x, r.y, r.width, r.height)
                        },
                    )
                },
                origin = DataOrigin.DEMO,
            )
        }
    }

    internal fun parseColor(value: String): Long {
        val hex = value.removePrefix("#")
        require(hex.length == 8 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "bad colour $value" }
        return hex.toLong(16)
    }
}
