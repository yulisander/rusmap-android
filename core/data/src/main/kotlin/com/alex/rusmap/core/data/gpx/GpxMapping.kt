package com.alex.rusmap.core.data.gpx

import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.geo.PolylineCodec
import com.alex.rusmap.core.domain.model.FavoriteGroup
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.GroupColor
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.RouteHistoryEntry
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.transfer.UserDataBundle

/** What a GPX file brings in, shown to the user before anything is imported. */
data class GpxImportPreview(val waypoints: Int, val tracks: Int, val trackPoints: Int, val skippedTracks: Int)

/**
 * Maps between GPX and RusMap user data: favourites ⇄ waypoints, saved routes (with geometry) ⇄ tracks. Imported
 * waypoints land in one favourites group; imported tracks become saved routes that can be viewed offline (their travel
 * time is unknown and stored as 0).
 */
object GpxMapping {
    const val MAX_TITLE = 200
    private const val ROUTE_ARROW = " → "
    private const val MIN_SPACING_METERS = 5.0
    private const val MAX_STORED_POINTS = 10_000

    fun export(bundle: UserDataBundle, modeLabel: (TravelMode) -> String): GpxDocument = GpxDocument(
        waypoints = bundle.favorites.map { f ->
            GpxWaypoint(f.location, f.title, listOfNotNull(f.note.takeIf { it.isNotBlank() }, f.address).joinToString("\n").ifEmpty { null }, f.createdAt)
        },
        tracks = bundle.routeHistory.mapNotNull { r ->
            val points = r.geometryPolyline6?.let { runCatching { PolylineCodec.decode(it) }.getOrNull() }.orEmpty()
            if (points.size < 2) return@mapNotNull null
            GpxTrack("${r.origin.label}$ROUTE_ARROW${r.destination.label}", modeLabel(r.mode), points)
        },
    )

    fun preview(result: GpxParseResult.Valid) = GpxImportPreview(
        waypoints = result.document.waypoints.size,
        tracks = result.document.tracks.size,
        trackPoints = result.document.tracks.sumOf { it.points.size },
        skippedTracks = result.skippedTracks,
    )

    /**
     * @param groupName name of the favourites group for imported waypoints (an existing group with that name is reused).
     * @param untitledPoint title for waypoints without a name, e.g. «Точка GPX»; a number is appended.
     */
    fun toBundle(
        document: GpxDocument,
        groupName: String,
        untitledPoint: String,
        trackStart: String,
        trackEnd: String,
        nowMillis: Long,
    ): UserDataBundle {
        val groupId = 1L
        val groups = if (document.waypoints.isEmpty()) {
            emptyList()
        } else {
            listOf(FavoriteGroup(groupId, groupName.take(MAX_TITLE), GroupColor.INDIGO, GroupIcon.FLAG, 0, nowMillis))
        }
        val favorites = document.waypoints.mapIndexed { index, w ->
            FavoritePlace(
                id = 0,
                groupId = groupId,
                title = (w.name ?: "$untitledPoint ${index + 1}").take(MAX_TITLE),
                note = w.description.orEmpty(),
                location = w.point,
                address = null,
                typeLabel = null,
                sourceId = null,
                createdAt = w.timeMillis ?: nowMillis,
                updatedAt = nowMillis,
            )
        }
        val routes = document.tracks.mapIndexed { index, t ->
            val points = thin(t.points)
            // «Начало → Конец» (how RusMap names exported routes) splits back into the two labels.
            val ends = t.name?.split(ROUTE_ARROW)?.takeIf { it.size == 2 && it.all(String::isNotBlank) }
            RouteHistoryEntry(
                id = 0,
                origin = Waypoint(points.first(), (ends?.get(0) ?: t.name ?: trackStart).trim().take(MAX_TITLE)),
                destination = Waypoint(points.last(), (ends?.get(1) ?: trackEnd).trim().take(MAX_TITLE)),
                via = emptyList(),
                mode = TravelMode.WALK,
                distanceMeters = GeoMath.pathLengthMeters(t.points),
                durationSeconds = 0.0,
                geometryPolyline6 = PolylineCodec.encode(points),
                // Keep the file order in the (newest-first) history.
                createdAt = nowMillis - index,
            )
        }
        return UserDataBundle(groups, favorites, emptyList(), emptyList(), routes)
    }

    /** Drops points closer than 5 m to the previous kept one, then samples evenly down to [MAX_STORED_POINTS]. */
    internal fun thin(points: List<GeoPoint>): List<GeoPoint> {
        if (points.size <= 2) return points
        val spaced = ArrayList<GeoPoint>(points.size)
        spaced += points.first()
        for (i in 1 until points.size - 1) {
            if (GeoMath.distanceMeters(spaced.last(), points[i]) >= MIN_SPACING_METERS) spaced += points[i]
        }
        spaced += points.last()
        if (spaced.size <= MAX_STORED_POINTS) return spaced
        val step = (spaced.size - 1).toDouble() / (MAX_STORED_POINTS - 1)
        return List(MAX_STORED_POINTS) { i -> spaced[kotlin.math.round(i * step).toInt().coerceAtMost(spaced.lastIndex)] }
    }
}
