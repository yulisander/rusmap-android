package com.alex.rusmap.ui.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PointF
import android.graphics.RectF
import android.location.Location
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alex.rusmap.BuildConfig
import com.alex.rusmap.core.data.style.StyleFacts
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.ui.signals.SignalMarkersOverlay
import com.alex.rusmap.ui.signals.StaticSignalSemantics
import org.maplibre.android.camera.CameraPosition as MlCameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** Callbacks from the native map to the view models. */
interface MapHostListener {
    fun onMapClick(point: GeoPoint, featureId: String?)
    fun onMapLongClick(point: GeoPoint)
    fun onCameraMove(camera: CameraPosition, metersPerPixel: Double?)
    fun onCameraIdle(camera: CameraPosition, visibleArea: BoundingBox?, metersPerPixel: Double?)
    fun onTrackingDismissed()
    fun onMapLoadFailed()
}

/** The style to render and the facts needed for 3D buildings; null json keeps the current style. */
data class StyleSpec(val json: String?, val facts: StyleFacts?)

/**
 * MapLibre Native `MapView` embedded with [AndroidView]. Owns only rendering concerns: lifecycle,
 * style/overlay installation, camera commands and the location puck. All state lives in view models.
 */
@SuppressLint("MissingPermission") // Location component is only enabled after an explicit permission check.
@Composable
fun MapLibreHost(
    startCamera: CameraPosition,
    style: StyleSpec,
    render: MapRenderModel,
    colors: OverlayColors,
    command: CameraCommand?,
    onCommandConsumed: (Long) -> Unit,
    myLocation: LocationFix?,
    locationPermission: Boolean,
    followMode: FollowMode,
    navigationCamera: GeoPoint?,
    navigationBearing: Double?,
    fitPadding: PaddingValues,
    /** Guidance waits for the user to reach its route: this area (the user and the route) instead of [navigationCamera]. */
    navigationFit: BoundingBox?,
    /** Room the guidance cards and panel take, for [navigationFit]. */
    navigationFitPadding: PaddingValues,
    contentDescription: String,
    listener: MapHostListener,
    modifier: Modifier = Modifier,
    /** Traffic signal countdowns drawn over the map (empty unless a live source reports fresh data). */
    signals: List<SignalMarker> = emptyList(),
    /** What TalkBack reads for a countdown (colour and seconds in words). */
    describeSignal: (SignalMarker) -> String = { "" },
    /** What TalkBack reads for an OpenStreetMap traffic light (drawn by the map itself), given the centre of the map. */
    describeStaticSignal: (StaticSignal, GeoPoint?) -> String = { _, _ -> "" },
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val currentListener by rememberUpdatedState(listener)
    val currentFollow by rememberUpdatedState(followMode)
    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
            .camera(startCamera.toMapLibre())
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false)
            .maxPitchPreference(CameraPosition.MAX_TILT)
            .minZoomPreference(1.0)
        MapView(context, options).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    // Changes with every camera move: overlays positioned by the map's projection (signal countdowns) follow it.
    var cameraVersion by remember { mutableIntStateOf(0) }
    // Changes when the camera comes to rest: accessibility nodes of the map's own symbols are placed again.
    var idleVersion by remember { mutableIntStateOf(0) }
    // Increments with every setStyle(): callbacks of superseded style loads are ignored, because a replaced
    // Style throws IllegalStateException ("newer style is loading/has loaded") on any further use.
    val styleGeneration = remember { intArrayOf(0) }

    MapViewLifecycle(mapView)

    LaunchedEffect(mapView) {
        mapView.addOnDidFailLoadingMapListener { currentListener.onMapLoadFailed() }
        mapView.getMapAsync { m ->
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false
            m.addOnMapClickListener { latLng ->
                val screen = m.projection.toScreenLocation(latLng)
                val feature = runCatching {
                    m.queryRenderedFeatures(screen, MapOverlays.LAYER_RESULTS, MapOverlays.LAYER_FAVORITES)
                }.getOrNull()?.firstOrNull { it.hasProperty(MapOverlays.PROP_ID) }
                val id = feature?.getStringProperty(MapOverlays.PROP_ID) ?: staticSignalAt(m, screen, STATIC_TAP_SLACK_DP * density.density)
                currentListener.onMapClick(latLng.toGeoPoint(), id)
                true
            }
            m.addOnMapLongClickListener { latLng ->
                currentListener.onMapLongClick(latLng.toGeoPoint())
                true
            }
            m.addOnCameraMoveListener {
                cameraVersion++
                currentListener.onCameraMove(m.cameraPosition.toDomain(), m.metersPerPixel())
            }
            m.addOnCameraIdleListener {
                cameraVersion++
                idleVersion++
                currentListener.onCameraIdle(m.cameraPosition.toDomain(), m.visibleArea(), m.metersPerPixel())
            }
            map = m
        }
    }

    LaunchedEffect(map, style.json) {
        val m = map ?: return@LaunchedEffect
        val json = style.json ?: return@LaunchedEffect
        val generation = ++styleGeneration[0]
        loadedStyle = null
        m.setStyle(Style.Builder().fromJson(json)) { loaded ->
            if (generation != styleGeneration[0] || m.style !== loaded) return@setStyle
            try {
                MapOverlays.install(context, loaded, style.facts, colors)
                loadedStyle = loaded
            } catch (e: RuntimeException) {
                if (BuildConfig.DEBUG) Log.w(TAG, "Overlay installation failed", e)
                // Degrade to the offline grid (it has no provider layers the overlays depend on).
                currentListener.onMapLoadFailed()
            }
        }
    }

    LaunchedEffect(loadedStyle, render.results) { loadedStyle?.update { MapOverlays.setResults(it, render.results) } }
    LaunchedEffect(loadedStyle, render.selected) { loadedStyle?.update { MapOverlays.setSelected(it, render.selected) } }
    LaunchedEffect(loadedStyle, render.favorites) { loadedStyle?.update { MapOverlays.setFavorites(it, render.favorites) } }
    LaunchedEffect(loadedStyle, render.route) { loadedStyle?.update { MapOverlays.setRoute(it, render.route) } }
    LaunchedEffect(loadedStyle, render.measure) { loadedStyle?.update { MapOverlays.setMeasure(it, render.measure) } }
    LaunchedEffect(loadedStyle, render.simulated) { loadedStyle?.update { MapOverlays.setSimulated(it, render.simulated) } }
    LaunchedEffect(loadedStyle, render.buildings3d) { loadedStyle?.update { MapOverlays.setBuildings3d(it, render.buildings3d) } }
    LaunchedEffect(loadedStyle, render.searchArea) { loadedStyle?.update { MapOverlays.setSearchArea(it, render.searchArea) } }
    LaunchedEffect(loadedStyle, render.staticSignals) {
        loadedStyle?.update { MapOverlays.setStaticSignals(it, render.staticSignals) }
        // The lights come while the map is at rest: draw them now, not some seconds later.
        map?.triggerRepaint()
    }

    // Location puck: activated per style, enabled only with a granted permission.
    LaunchedEffect(map, loadedStyle, locationPermission) {
        val m = map ?: return@LaunchedEffect
        val s = loadedStyle ?: return@LaunchedEffect
        val component = m.locationComponent
        if (!component.isLocationComponentActivated) {
            component.activateLocationComponent(
                LocationComponentActivationOptions.Builder(context, s)
                    .useDefaultLocationEngine(false)
                    .locationComponentOptions(LocationComponentOptions.builder(context).pulseEnabled(false).build())
                    .build(),
            )
            component.addOnCameraTrackingChangedListener(object : OnCameraTrackingChangedListener {
                override fun onCameraTrackingDismissed() {
                    if (currentFollow != FollowMode.NONE) currentListener.onTrackingDismissed()
                }

                override fun onCameraTrackingChanged(currentMode: Int) = Unit
            })
        }
        component.isLocationComponentEnabled = locationPermission && hasLocationPermission(context)
        if (component.isLocationComponentEnabled) component.renderMode = RenderMode.COMPASS
    }

    LaunchedEffect(map, loadedStyle, myLocation) {
        val component = map?.locationComponent ?: return@LaunchedEffect
        val fix = myLocation ?: return@LaunchedEffect
        if (loadedStyle == null || !component.isLocationComponentActivated || !component.isLocationComponentEnabled) {
            return@LaunchedEffect
        }
        component.forceLocationUpdate(fix.toAndroidLocation())
    }

    LaunchedEffect(map, loadedStyle, followMode, locationPermission) {
        val component = map?.locationComponent ?: return@LaunchedEffect
        if (loadedStyle == null || !component.isLocationComponentActivated || !component.isLocationComponentEnabled) {
            return@LaunchedEffect
        }
        component.cameraMode = when (followMode) {
            FollowMode.NONE -> CameraMode.NONE
            FollowMode.FOLLOW -> CameraMode.TRACKING_GPS_NORTH
            FollowMode.FOLLOW_COMPASS -> CameraMode.TRACKING_COMPASS
        }
    }

    // Navigation preview camera follows the simulated vehicle.
    LaunchedEffect(map, navigationCamera, navigationBearing) {
        val m = map ?: return@LaunchedEffect
        val target = navigationCamera ?: return@LaunchedEffect
        val position = MlCameraPosition.Builder()
            .target(LatLng(target.latitude, target.longitude))
            .zoom(maxOf(m.cameraPosition.zoom, 16.0))
            .tilt(45.0)
            .bearing(navigationBearing ?: m.cameraPosition.bearing)
            .build()
        m.easeCamera(CameraUpdateFactory.newCameraPosition(position), 900)
    }

    // Flat and north-up, like a route fit: which way the route lies matters here, not the heading.
    LaunchedEffect(map, navigationFit) {
        val m = map ?: return@LaunchedEffect
        val box = navigationFit ?: return@LaunchedEffect
        val padding = with(density) {
            intArrayOf(
                navigationFitPadding.calculateLeftPadding(layoutDirection).roundToPx(),
                navigationFitPadding.calculateTopPadding().roundToPx(),
                navigationFitPadding.calculateRightPadding(layoutDirection).roundToPx(),
                navigationFitPadding.calculateBottomPadding().roundToPx(),
            )
        }
        val fitted = runCatching {
            m.getCameraForLatLngBounds(LatLngBounds.from(box.north, box.east, box.south, box.west), fitIntoView(padding, m.width, m.height), 0.0, 0.0)
        }.getOrNull() ?: return@LaunchedEffect
        m.easeCamera(CameraUpdateFactory.newCameraPosition(MlCameraPosition.Builder(fitted).zoom(minOf(fitted.zoom, 17.0)).build()), 900)
    }

    val currentFitPadding by rememberUpdatedState(fitPadding)
    LaunchedEffect(map, command?.id) {
        val m = map ?: return@LaunchedEffect
        val cmd = command ?: return@LaunchedEffect
        fun paddingPx() = with(density) {
            intArrayOf(
                currentFitPadding.calculateLeftPadding(layoutDirection).roundToPx(),
                currentFitPadding.calculateTopPadding().roundToPx(),
                currentFitPadding.calculateRightPadding(layoutDirection).roundToPx(),
                currentFitPadding.calculateBottomPadding().roundToPx(),
            )
        }
        // A panel that appears together with a fit (a new route's results) is measured and reported over several
        // frames: fit only once the padding has settled, so the camera uses the space the panels really leave free.
        val padding = if (cmd.action is CameraAction.FitBounds) {
            settledValue(::paddingPx, awaitFrame = { withFrameNanos { } }, same = IntArray::contentEquals)
        } else {
            paddingPx()
        }
        applyCommand(m, cmd.action, fitIntoView(padding, m.width, m.height), cmd.flat)
        onCommandConsumed(cmd.id)
    }

    Box(modifier.semantics { this.contentDescription = contentDescription }) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        val m = map
        if (m != null && render.staticSignals.isNotEmpty() && loadedStyle != null) {
            StaticSignalSemantics(
                signals = render.staticSignals,
                idleVersion = idleVersion,
                center = { m.cameraPosition.target?.let { GeoPoint(it.latitude, it.longitude) } },
                project = { point ->
                    runCatching { m.projection.toScreenLocation(LatLng(point.latitude, point.longitude)) }.getOrNull()?.let { Offset(it.x, it.y) }
                },
                describe = describeStaticSignal,
            )
        }
        if (m != null && signals.isNotEmpty()) {
            SignalMarkersOverlay(
                markers = signals,
                cameraVersion = cameraVersion,
                project = { point ->
                    runCatching { m.projection.toScreenLocation(LatLng(point.latitude, point.longitude)) }.getOrNull()?.let { Offset(it.x, it.y) }
                },
                describe = describeSignal,
            )
        }
    }
}

private fun applyCommand(map: MapLibreMap, action: CameraAction, padding: IntArray, flat: Boolean = false) {
    val current = map.cameraPosition.let { if (flat) MlCameraPosition.Builder(it).bearing(0.0).tilt(0.0).build() else it }
    when (action) {
        is CameraAction.MoveTo -> {
            val position = MlCameraPosition.Builder(current)
                .target(LatLng(action.target.latitude, action.target.longitude))
                .zoom(action.zoom ?: current.zoom)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(position), ANIMATION_MS)
        }
        is CameraAction.FitBounds -> {
            val box = action.box
            if (box.north - box.south < 1e-5 && box.east - box.west < 1e-5) {
                applyCommand(map, CameraAction.MoveTo(box.center, action.maxZoom), padding, flat)
                return
            }
            val bounds = LatLngBounds.from(box.north, box.east, box.south, box.west)
            // Fit for the north-up camera that is shown below: the two-argument overload fits for the current bearing,
            // so on a rotated map the route or results ended up partly off-screen once turned north-up.
            val fitted = runCatching { map.getCameraForLatLngBounds(bounds, padding, 0.0, current.tilt) }.getOrNull()
            if (fitted != null) {
                val position = MlCameraPosition.Builder(fitted).zoom(minOf(fitted.zoom, action.maxZoom)).bearing(0.0).build()
                map.animateCamera(CameraUpdateFactory.newCameraPosition(position), ANIMATION_MS)
            }
        }
        CameraAction.ResetView -> map.animateCamera(
            CameraUpdateFactory.newCameraPosition(MlCameraPosition.Builder(current).bearing(0.0).tilt(0.0).build()),
            ANIMATION_MS,
        )
        CameraAction.ResetNorth -> map.animateCamera(
            CameraUpdateFactory.newCameraPosition(MlCameraPosition.Builder(current).bearing(0.0).build()),
            ANIMATION_MS,
        )
        is CameraAction.Tilt -> map.animateCamera(
            CameraUpdateFactory.newCameraPosition(MlCameraPosition.Builder(current).tilt(action.degrees).build()),
            ANIMATION_MS,
        )
        is CameraAction.ZoomBy -> map.animateCamera(
            if (flat) {
                CameraUpdateFactory.newCameraPosition(MlCameraPosition.Builder(current).zoom(current.zoom + action.delta).build())
            } else {
                CameraUpdateFactory.zoomBy(action.delta)
            },
            ANIMATION_MS,
        )
    }
}

private const val ANIMATION_MS = 600

/**
 * Reads [current] once per frame for at least [minFrames] frames and until it returned the same value for
 * [settledFrames] frames in a row (at most [maxFrames] frames), then returns that value.
 */
internal suspend fun <T> settledValue(
    current: () -> T,
    awaitFrame: suspend () -> Unit,
    same: (T, T) -> Boolean,
    minFrames: Int = 8,
    settledFrames: Int = 3,
    maxFrames: Int = 40,
): T {
    var value = current()
    var stable = 0
    var frames = 0
    while (frames < maxFrames && (frames < minFrames || stable < settledFrames)) {
        awaitFrame()
        frames++
        val next = current()
        if (same(next, value)) {
            stable++
        } else {
            value = next
            stable = 0
        }
    }
    return value
}

/** Share of the map that a camera fit always keeps, however large the overlays are. */
internal const val MIN_FIT_FRACTION = 0.15f

/**
 * Scales [padding] (left, top, right, bottom) down so that at least [MIN_FIT_FRACTION] of the map stays usable. Phone
 * route panels cover ~75 % of the map height: the camera must still fit into the gap between them.
 */
internal fun fitIntoView(padding: IntArray, width: Float, height: Float): IntArray {
    if (width <= 0f || height <= 0f) return padding
    val horizontal = padding[0] + padding[2]
    val vertical = padding[1] + padding[3]
    val usable = 1f - MIN_FIT_FRACTION
    val sx = if (horizontal > width * usable) width * usable / horizontal else 1f
    val sy = if (vertical > height * usable) height * usable / vertical else 1f
    return intArrayOf((padding[0] * sx).toInt(), (padding[1] * sy).toInt(), (padding[2] * sx).toInt(), (padding[3] * sy).toInt())
}
private const val TAG = "RusMapMap"

/**
 * Applies an overlay update unless the style was replaced meanwhile (MapLibre then throws
 * IllegalStateException); the replacement style re-installs and re-populates all overlays itself.
 */
private inline fun Style.update(block: (Style) -> Unit) {
    if (!isFullyLoaded) return
    try {
        block(this)
    } catch (_: IllegalStateException) {
        // Superseded style: nothing to update.
    }
}

@Composable
private fun MapViewLifecycle(mapView: MapView) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!started) {
                    mapView.onStart()
                    started = true
                }
                Lifecycle.Event.ON_RESUME -> if (started && !resumed) {
                    mapView.onResume()
                    resumed = true
                }
                Lifecycle.Event.ON_PAUSE -> if (resumed) {
                    mapView.onPause()
                    resumed = false
                }
                Lifecycle.Event.ON_STOP -> if (started) {
                    mapView.onStop()
                    started = false
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) mapView.onPause()
            if (started) mapView.onStop()
            mapView.onDestroy()
        }
    }
}

private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

private fun LatLng.toGeoPoint() = GeoPoint(latitude.coerceIn(-90.0, 90.0), GeoMath.normalizeLongitude(longitude))

private fun MlCameraPosition.toDomain(): CameraPosition {
    val t = target ?: LatLng(CameraPosition.DEFAULT.target.latitude, CameraPosition.DEFAULT.target.longitude)
    return CameraPosition(GeoPoint(t.latitude.coerceIn(-90.0, 90.0), GeoMath.normalizeLongitude(t.longitude)), zoom, bearing, tilt)
        .sanitized()
}

private fun CameraPosition.toMapLibre(): MlCameraPosition = MlCameraPosition.Builder()
    .target(LatLng(target.latitude, target.longitude))
    .zoom(zoom)
    .bearing(bearing)
    .tilt(tilt)
    .build()

private fun MapLibreMap.metersPerPixel(): Double? {
    val lat = cameraPosition.target?.latitude ?: return null
    return runCatching { projection.getMetersPerPixelAtLatitude(lat) }.getOrNull()
}

private fun MapLibreMap.visibleArea(): BoundingBox? = runCatching {
    val bounds = projection.visibleRegion.latLngBounds
    BoundingBox(
        south = bounds.latitudeSouth.coerceIn(-90.0, 90.0),
        west = bounds.longitudeWest.coerceIn(-180.0, 180.0),
        north = bounds.latitudeNorth.coerceIn(-90.0, 90.0),
        east = bounds.longitudeEast.coerceIn(-180.0, 180.0),
    )
}.getOrNull()

private fun LocationFix.toAndroidLocation(): Location = Location("rusmap").apply {
    latitude = point.latitude
    longitude = point.longitude
    time = timeMillis
    accuracyMeters?.let { accuracy = it }
    bearingDegrees?.let { bearing = it }
    speedMetersPerSecond?.let { speed = it }
}

/** A small symbol is hard to hit: a tap this close to an OpenStreetMap light still finds it. */
private const val STATIC_TAP_SLACK_DP = 12f

/**
 * The OpenStreetMap light symbol under a tap at [screen] (within [slackPx]), as a feature id of [StaticSignalFeature]: one
 * light, or a symbol that stands for several ([StaticSignalFeature.clusterIdOf]).
 */
private fun staticSignalAt(m: MapLibreMap, screen: PointF, slackPx: Float): String? {
    val box = RectF(screen.x - slackPx, screen.y - slackPx, screen.x + slackPx, screen.y + slackPx)
    val layers = listOf(MapOverlays.LAYER_STATIC_SIGNALS to StaticSignalKind.VEHICLE, MapOverlays.LAYER_STATIC_CROSSINGS to StaticSignalKind.CROSSING)
    for ((layer, kind) in layers) {
        val feature = runCatching { m.queryRenderedFeatures(box, layer) }.getOrNull()?.firstOrNull() ?: continue
        if (feature.hasProperty(MapOverlays.PROP_ID)) return feature.getStringProperty(MapOverlays.PROP_ID)
        val count = runCatching { feature.getNumberProperty("point_count")?.toInt() }.getOrNull() ?: continue
        return StaticSignalFeature.clusterIdOf(kind, count)
    }
    return null
}

