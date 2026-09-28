package com.alex.rusmap.ui.map

import com.alex.rusmap.core.data.style.StyleFacts
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.usecase.NearbySearchUseCase

enum class FollowMode { NONE, FOLLOW, FOLLOW_COMPASS }

sealed interface StyleState {
    data object Loading : StyleState
    data class Ready(val json: String, val facts: StyleFacts, val origin: DataOrigin) : StyleState
    /** Honest degraded mode: coordinate grid only (no basemap could be loaded). */
    data class Fallback(val json: String, val error: AppError?) : StyleState

    /** The basemap comes from a user-supplied offline package (MBTiles); its attribution replaces the online one. */
    data class Package(val json: String, val facts: StyleFacts?, val pkg: OfflinePackage) : StyleState
}

sealed interface CameraAction {
    data class MoveTo(val target: GeoPoint, val zoom: Double? = null) : CameraAction
    data class FitBounds(val box: BoundingBox, val maxZoom: Double = 16.0) : CameraAction

    /** Flat and north-up again (after the tilted, heading-up navigation camera). */
    data object ResetView : CameraAction
    data object ResetNorth : CameraAction
    data class Tilt(val degrees: Double) : CameraAction
    data class ZoomBy(val delta: Double) : CameraAction
}

/**
 * A camera command with a unique id so the map host applies each command exactly once. [flat]: the move ends flat and
 * north-up (a [CameraAction.ResetView] it may replace has not finished yet).
 */
data class CameraCommand(val id: Long, val action: CameraAction, val flat: Boolean = false)

sealed interface ReverseState {
    data object Idle : ReverseState
    data object Loading : ReverseState
    data object NotFound : ReverseState
    data class Failed(val error: AppError) : ReverseState
}

data class PlaceSheet(
    val place: Place,
    val isDroppedPin: Boolean,
    val reverse: ReverseState = ReverseState.Idle,
    val favorite: FavoritePlace? = null,
    val origin: DataOrigin = DataOrigin.LIVE,
)

enum class ResultsKind { SEARCH, CATEGORY }

/** What a category search looks around: the user's current position, or the centre of the map without one. */
enum class NearbyAnchorKind { MY_LOCATION, MAP_CENTER }

/** The centre and radius of a category search ([NearbySearchUseCase.RADIUS_METERS]). */
data class NearbyAnchor(
    val point: GeoPoint,
    val kind: NearbyAnchorKind,
    val radiusMeters: Double = NearbySearchUseCase.RADIUS_METERS,
    /** How far off [point] may be when it is a rough position of the user (see [MapUiState.distanceUncertaintyMeters]). */
    val uncertaintyMeters: Double? = null,
)

data class ResultsState(
    val kind: ResultsKind,
    val query: String?,
    val category: PoiCategory?,
    val loading: Boolean = false,
    val places: List<Place> = emptyList(),
    val origin: DataOrigin = DataOrigin.LIVE,
    val error: AppError? = null,
    /** Category results: where they were looked for. Their distances are measured from it and the map shows its circle. */
    val anchor: NearbyAnchor? = null,
)

data class MeasureState(val points: List<GeoPoint> = emptyList()) {
    val distanceMeters: Double get() = GeoMath.pathLengthMeters(points)
    val areaSquareMeters: Double? get() = if (points.size >= 3) GeoMath.polygonAreaSquareMeters(points) else null
}

data class FavoriteMarker(val id: Long, val title: String, val point: GeoPoint, val colorArgb: Long)

sealed interface MapMessage {
    data class Error(val error: AppError) : MapMessage
    data object LocationDisabled : MapMessage

    /** «Моё местоположение» shows the last known fix, which is too old to stand for where the user is now. */
    data object LocationNotCurrent : MapMessage
    data class LocationDenied(val permanently: Boolean) : MapMessage
    data object FavoriteSaved : MapMessage
    data class FavoriteRemoved(val favorite: FavoritePlace) : MapMessage
    data class ShortcutSaved(val kind: ShortcutKind) : MapMessage
}

data class MapUiState(
    val settings: AppSettings = AppSettings(),
    val style: StyleState = StyleState.Loading,
    val initialCamera: CameraPosition? = null,
    val camera: CameraPosition = CameraPosition.DEFAULT,
    val visibleArea: BoundingBox? = null,
    val metersPerPixel: Double? = null,
    val online: Boolean = true,
    val hasLocationPermission: Boolean = false,
    /** The latest fix, however old: the location puck and «Моё местоположение» on the map show it. */
    val myLocation: LocationFix? = null,
    /**
     * [myLocation] while it is recent enough to stand for where the user is now ([MapViewModel.CURRENT_LOCATION_MAX_AGE_MS],
     * longer with approximate location only).
     * The platform's last known fix comes first and can be hours old, so distances «от вас», nearby ordering and
     * «Моё местоположение» as a route start use only this.
     */
    val currentLocation: LocationFix? = null,
    val followMode: FollowMode = FollowMode.NONE,
    val sheet: PlaceSheet? = null,
    /** A tapped OpenStreetMap light: what it is, and that its colour and seconds are not known. */
    val signalInfo: StaticSignalTap? = null,
    val results: ResultsState? = null,
    val favoriteMarkers: List<FavoriteMarker> = emptyList(),
    val measure: MeasureState? = null,
    val pickingOnMap: Boolean = false,
    val trafficLayer: Boolean = false,
    val message: MapMessage? = null,
    val cameraCommand: CameraCommand? = null,
) {
    /** Reference point for "distance to place": my current location if known, otherwise the map centre. */
    val distanceReference: GeoPoint get() = currentLocation?.point ?: camera.target
    val distanceFromMe: Boolean get() = currentLocation != null

    /**
     * How far off [distanceReference] may be when it is a rough position of the user (approximate location is ±2 km), so
     * that distances and the nearest-first order say they are approximate; null for a good fix or the map centre.
     */
    val distanceUncertaintyMeters: Double?
        get() = currentLocation?.accuracyMeters?.toDouble()?.takeIf { it >= MapViewModel.ROUGH_LOCATION_ACCURACY_METERS }
}
