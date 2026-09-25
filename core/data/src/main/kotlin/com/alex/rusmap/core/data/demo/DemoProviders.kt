package com.alex.rusmap.core.data.demo

import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.AlertSeverity
import com.alex.rusmap.core.domain.model.CongestionLevel
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.FeatureAvailability
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.IndoorBuilding
import com.alex.rusmap.core.domain.model.Panorama
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.ServiceAlert
import com.alex.rusmap.core.domain.model.TrafficSegment
import com.alex.rusmap.core.domain.model.TransitArrival
import com.alex.rusmap.core.domain.model.TransitItinerary
import com.alex.rusmap.core.domain.model.TransitLeg
import com.alex.rusmap.core.domain.model.TransitLine
import com.alex.rusmap.core.domain.model.TransitStop
import com.alex.rusmap.core.domain.model.TransitVehicle
import com.alex.rusmap.core.domain.provider.IndoorProvider
import com.alex.rusmap.core.domain.provider.PanoramaProvider
import com.alex.rusmap.core.domain.provider.TrafficProvider
import com.alex.rusmap.core.domain.provider.TransitProvider
import com.alex.rusmap.core.domain.util.WallClock
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Demo-mode transit provider: fictional lines/stops, deterministic schedules computed from headways.
 * Every returned object is tagged [DataOrigin.DEMO]; stop names are explicitly marked «Демо-».
 */
class DemoTransitProvider(private val clock: WallClock = WallClock.SYSTEM) : TransitProvider {
    override val availability: FeatureAvailability = FeatureAvailability.DemoOnly

    private val lines: Map<String, Pair<TransitLine, Int>> by lazy { DemoFixtures.transitLines.associateBy { it.first.id } }

    override suspend fun planItineraries(from: GeoPoint, to: GeoPoint, departure: Instant): Outcome<List<TransitItinerary>> {
        val distance = GeoMath.distanceMeters(from, to)
        if (distance < MIN_TRANSIT_DISTANCE) {
            val walk = walkLeg("Начало", "Пункт назначения", departure, distance)
            return Outcome.Success(listOf(TransitItinerary("demo-walk", listOf(walk), DataOrigin.DEMO)), DataOrigin.DEMO)
        }
        val itineraries = buildList {
            add(singleRide("demo-it-subway", "demo-d1", departure, distance, walkIn = 450.0, walkOut = 350.0, speed = 9.0, stopSpacing = 1100.0))
            add(singleRide("demo-it-bus", "demo-b101", departure, distance, walkIn = 200.0, walkOut = 250.0, speed = 5.5, stopSpacing = 450.0))
            if (distance > 3000) add(transferRide(departure, distance))
        }
        return Outcome.Success(itineraries.sortedBy { it.arrival }, DataOrigin.DEMO)
    }

    override suspend fun nearbyStops(point: GeoPoint, radiusMeters: Int): Outcome<List<TransitStop>> {
        val stops = DemoFixtures.transit.stops.map { s ->
            val location = GeoMath.destination(GeoMath.destination(point, 0.0, s.offsetNorthMeters), 90.0, s.offsetEastMeters)
            TransitStop(s.id, s.name, location, s.lineIds, DataOrigin.DEMO)
        }.filter { GeoMath.distanceMeters(point, it.location) <= radiusMeters }
            .sortedBy { GeoMath.distanceMeters(point, it.location) }
        return Outcome.Success(stops, DataOrigin.DEMO)
    }

    override suspend fun arrivals(stopId: String): Outcome<List<TransitArrival>> {
        val stop = DemoFixtures.transit.stops.firstOrNull { it.id == stopId }
            ?: return Outcome.Failure(AppError.InvalidInput("unknown-stop"))
        val now = Instant.ofEpochMilli(clock.nowMillis())
        val arrivals = stop.lineIds.mapNotNull { lines[it] }.flatMap { (line, headway) ->
            val first = nextDeparture(now, headway, phaseMinutes = stop.id.length % headway)
            listOf(first, first.plusSeconds(headway * 60L)).map { time ->
                TransitArrival(line, "в сторону «Демо-конечная»", time, DataOrigin.DEMO)
            }
        }.sortedBy { it.arrivesAt }
        return Outcome.Success(arrivals, DataOrigin.DEMO)
    }

    override suspend fun serviceAlerts(): Outcome<List<ServiceAlert>> = Outcome.Success(
        DemoFixtures.transit.alerts.map {
            ServiceAlert(it.id, it.title, it.description, AlertSeverity.valueOf(it.severity), it.lineIds, DataOrigin.DEMO)
        },
        DataOrigin.DEMO,
    )

    private fun singleRide(
        id: String,
        lineId: String,
        departure: Instant,
        distance: Double,
        walkIn: Double,
        walkOut: Double,
        speed: Double,
        stopSpacing: Double,
    ): TransitItinerary {
        val (line, headway) = lines.getValue(lineId)
        val rideDistance = distance * DETOUR
        val walk1 = walkLeg("Начало", STATION_A, departure, walkIn)
        val board = nextDeparture(walk1.arrival, headway, phaseMinutes = 2)
        val ride = rideLeg(line, STATION_A, STATION_B, board, rideDistance, speed, stopSpacing)
        val walk2 = walkLeg(STATION_B, "Пункт назначения", ride.arrival, walkOut)
        return TransitItinerary(id, listOf(walk1, ride, walk2), DataOrigin.DEMO)
    }

    private fun transferRide(departure: Instant, distance: Double): TransitItinerary {
        val (subway, subwayHeadway) = lines.getValue("demo-d2")
        val (bus, busHeadway) = lines.getValue("demo-b7")
        val walk1 = walkLeg("Начало", STATION_A, departure, 300.0)
        val board1 = nextDeparture(walk1.arrival, subwayHeadway, phaseMinutes = 1)
        val ride1 = rideLeg(subway, STATION_A, STATION_TRANSFER, board1, distance * 0.7, 9.5, 1200.0)
        val transfer = walkLeg(STATION_TRANSFER, STOP_TRANSFER, ride1.arrival, 150.0)
        val board2 = nextDeparture(transfer.arrival, busHeadway, phaseMinutes = 3)
        val ride2 = rideLeg(bus, STOP_TRANSFER, STATION_B, board2, distance * 0.45, 5.0, 450.0)
        val walk2 = walkLeg(STATION_B, "Пункт назначения", ride2.arrival, 200.0)
        return TransitItinerary("demo-it-transfer", listOf(walk1, ride1, transfer, ride2, walk2), DataOrigin.DEMO)
    }

    private fun walkLeg(from: String, to: String, start: Instant, meters: Double) = TransitLeg(
        vehicle = TransitVehicle.WALK,
        line = null,
        fromName = from,
        toName = to,
        departure = start,
        arrival = start.plusSeconds(ceil(meters / WALK_SPEED).toLong()),
        distanceMeters = meters,
    )

    private fun rideLeg(line: TransitLine, from: String, to: String, board: Instant, meters: Double, speed: Double, spacing: Double) =
        TransitLeg(
            vehicle = line.vehicle,
            line = line,
            fromName = from,
            toName = to,
            departure = board,
            arrival = board.plusSeconds(maxOf(240L, ceil(meters / speed).toLong())),
            stopCount = maxOf(1, (meters / spacing).roundToInt()),
            distanceMeters = meters,
        )

    private fun nextDeparture(after: Instant, headwayMinutes: Int, phaseMinutes: Int): Instant {
        val period = headwayMinutes * 60L
        val phase = phaseMinutes * 60L
        val t = after.epochSecond
        val k = ceil((t - phase).toDouble() / period).toLong()
        return Instant.ofEpochSecond(k * period + phase)
    }

    companion object {
        const val MIN_TRANSIT_DISTANCE = 700.0
        private const val WALK_SPEED = 1.3
        private const val DETOUR = 1.25
        private const val STATION_A = "Демо-станция «Центральная»"
        private const val STATION_B = "Демо-станция «Северная»"
        private const val STATION_TRANSFER = "Демо-станция «Пересадочная»"
        private const val STOP_TRANSFER = "Демо-остановка «Пересадочная»"
    }
}

/** Demo congestion colouring along the active route (deterministic per route id and segment index). */
class DemoTrafficProvider : TrafficProvider {
    override val availability: FeatureAvailability = FeatureAvailability.DemoOnly

    override suspend fun trafficAlong(route: Route): Outcome<List<TrafficSegment>> {
        val points = route.geometry
        if (points.size < 2) return Outcome.Success(emptyList(), DataOrigin.DEMO)
        val segments = mutableListOf<TrafficSegment>()
        var current = mutableListOf(points.first())
        var length = 0.0
        for (i in 1 until points.size) {
            length += GeoMath.distanceMeters(points[i - 1], points[i])
            current += points[i]
            if (length >= SEGMENT_METERS || i == points.lastIndex) {
                segments += TrafficSegment(current.toList(), levelFor(route.id, segments.size), DataOrigin.DEMO)
                current = mutableListOf(points[i])
                length = 0.0
            }
        }
        return Outcome.Success(segments, DataOrigin.DEMO)
    }

    internal fun levelFor(routeId: String, index: Int): CongestionLevel {
        val bucket = Math.floorMod(routeId.hashCode() * 31 + index * 17, 10)
        return when {
            bucket <= 4 -> CongestionLevel.FREE
            bucket <= 7 -> CongestionLevel.MODERATE
            else -> CongestionLevel.HEAVY
        }
    }

    private companion object {
        const val SEGMENT_METERS = 250.0
    }
}

/** Demo street-level view: a locally generated synthetic scene, never a photograph. */
class DemoPanoramaProvider : PanoramaProvider {
    override val availability: FeatureAvailability = FeatureAvailability.DemoOnly

    override suspend fun nearest(point: GeoPoint, radiusMeters: Int): Outcome<Panorama?> = Outcome.Success(
        Panorama(
            id = "demo-%.4f-%.4f".format(java.util.Locale.ROOT, point.latitude, point.longitude),
            location = point,
            headingDegrees = 0.0,
            capturedAtIso = null,
            synthetic = true,
            origin = DataOrigin.DEMO,
        ),
        DataOrigin.DEMO,
    )
}

class DemoIndoorProvider : IndoorProvider {
    override val availability: FeatureAvailability = FeatureAvailability.DemoOnly
    override suspend fun buildings(): Outcome<List<IndoorBuilding>> = Outcome.Success(DemoFixtures.indoorBuildings, DataOrigin.DEMO)
}

/** Used when demo mode is off and no licensed provider is configured: always «Требуется поставщик данных». */
object ProviderRequired {
    val transit: TransitProvider = object : TransitProvider {
        override val availability = FeatureAvailability.ProviderRequired
        override suspend fun planItineraries(from: GeoPoint, to: GeoPoint, departure: Instant): Outcome<List<TransitItinerary>> =
            unavailable("transit")
        override suspend fun nearbyStops(point: GeoPoint, radiusMeters: Int): Outcome<List<TransitStop>> = unavailable("transit")
        override suspend fun arrivals(stopId: String): Outcome<List<TransitArrival>> = unavailable("transit")
        override suspend fun serviceAlerts(): Outcome<List<ServiceAlert>> = unavailable("transit")
    }

    val traffic: TrafficProvider = object : TrafficProvider {
        override val availability = FeatureAvailability.ProviderRequired
        override suspend fun trafficAlong(route: Route): Outcome<List<TrafficSegment>> = unavailable("traffic")
    }

    val panorama: PanoramaProvider = object : PanoramaProvider {
        override val availability = FeatureAvailability.ProviderRequired
        override suspend fun nearest(point: GeoPoint, radiusMeters: Int): Outcome<Panorama?> = unavailable("panorama")
    }

    val indoor: IndoorProvider = object : IndoorProvider {
        override val availability = FeatureAvailability.ProviderRequired
        override suspend fun buildings(): Outcome<List<IndoorBuilding>> = unavailable("indoor")
    }

    private fun <T> unavailable(feature: String): Outcome<T> = Outcome.Failure(AppError.ProviderRequired(feature))
}
