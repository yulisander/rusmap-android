package com.alex.rusmap.ui

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alex.rusmap.R
import com.alex.rusmap.core.domain.format.CoordinateFormatter
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.link.ShareTextBuilder
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.Avoidance
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LabelLanguage
import com.alex.rusmap.core.domain.model.MapStyleChoice
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.search.LocalSuggestion
import com.alex.rusmap.core.domain.signal.SignalMarker
import com.alex.rusmap.platform.ExternalActions
import com.alex.rusmap.ui.common.InfoBanner
import com.alex.rusmap.ui.common.toPlace
import com.alex.rusmap.ui.common.toWaypoint
import com.alex.rusmap.ui.map.AttributionLabel
import com.alex.rusmap.ui.map.CameraAction
import com.alex.rusmap.ui.map.CategoryChips
import com.alex.rusmap.ui.map.CenterCrosshair
import com.alex.rusmap.ui.map.FloatingLabel
import com.alex.rusmap.ui.map.FollowMode
import com.alex.rusmap.ui.map.LayersActions
import com.alex.rusmap.ui.map.LayersSheet
import com.alex.rusmap.ui.map.MapControlColumn
import com.alex.rusmap.ui.map.MapHostListener
import com.alex.rusmap.ui.map.MapLibreHost
import com.alex.rusmap.ui.map.MapRenderModel
import com.alex.rusmap.ui.map.MapUiState
import com.alex.rusmap.ui.map.MapViewModel
import com.alex.rusmap.ui.map.MeasurePanel
import com.alex.rusmap.ui.map.ObscuredTracker
import com.alex.rusmap.ui.map.OverlayColors
import com.alex.rusmap.ui.map.PickOnMapPanel
import com.alex.rusmap.ui.map.ReportObscured
import com.alex.rusmap.ui.map.ResultsPanel
import com.alex.rusmap.ui.map.RouteOverlay
import com.alex.rusmap.ui.map.ScaleBar
import com.alex.rusmap.ui.map.SearchAreaOverlay
import com.alex.rusmap.ui.map.SearchBarButton
import com.alex.rusmap.ui.map.StaticSignalFeature
import com.alex.rusmap.ui.map.StyleSpec
import com.alex.rusmap.ui.map.StyleState
import com.alex.rusmap.ui.map.WaypointKind
import com.alex.rusmap.ui.map.controlsMaxHeight
import com.alex.rusmap.ui.map.obscuredArea
import com.alex.rusmap.ui.map.obscuresBottom
import com.alex.rusmap.ui.map.obscuresTop
import com.alex.rusmap.ui.map.panelMaxHeight
import com.alex.rusmap.ui.navigation.NavMode
import com.alex.rusmap.ui.navigation.NavUiState
import com.alex.rusmap.ui.navigation.NavigationActions
import com.alex.rusmap.ui.navigation.NavigationOverlay
import com.alex.rusmap.ui.navigation.NavigationViewModel
import com.alex.rusmap.ui.navigation.navigationSideColumnWidth
import com.alex.rusmap.ui.navigation.navigationUsesSideColumn
import com.alex.rusmap.ui.place.PlaceActions
import com.alex.rusmap.ui.place.PlaceCard
import com.alex.rusmap.ui.route.MyLocationPoint
import com.alex.rusmap.ui.route.RoutePlannerActions
import com.alex.rusmap.ui.route.RoutePlannerCard
import com.alex.rusmap.ui.route.RouteResult
import com.alex.rusmap.ui.route.RouteResultActions
import com.alex.rusmap.ui.route.RouteResultPanel
import com.alex.rusmap.ui.route.RouteUiState
import com.alex.rusmap.ui.route.RouteViewModel
import com.alex.rusmap.ui.route.geometry
import com.alex.rusmap.ui.search.PickTarget
import com.alex.rusmap.ui.search.SearchActions
import com.alex.rusmap.ui.search.SearchPurpose
import com.alex.rusmap.ui.signals.SignalLayerStatusChip
import com.alex.rusmap.ui.signals.StaticLayerStatus
import com.alex.rusmap.ui.signals.StaticSignalCard
import com.alex.rusmap.ui.signals.signalDescription
import com.alex.rusmap.ui.signals.staticSignalDescription

/** Floating cards stay readable on tablets instead of stretching across the whole map. */
private val PANEL_MAX_WIDTH = 640.dp

/** Lists in the tablet side pane may use (almost) the whole pane height. */
private val PANE_LIST_MAX_HEIGHT = 2_000.dp

/** Route results over the map on a phone; less when the screen is too short to keep some map visible. */
private val ROUTE_PANEL_MAX_HEIGHT = 380.dp

/** The always-present native map with every overlay derived from the view-model states. */
@Composable
fun MapLayer(
    mapState: MapUiState,
    routeState: RouteUiState,
    navState: NavUiState,
    colors: OverlayColors,
    fitPadding: PaddingValues,
    vm: MapViewModel,
    /** Live traffic-signal countdowns to draw (fresh data only). */
    signals: List<SignalMarker> = emptyList(),
    /** Traffic lights from OpenStreetMap: positions only. */
    staticSignals: List<StaticSignal> = emptyList(),
) {
    if (mapState.initialCamera == null) return
    val resources = LocalResources.current
    val style = when (val s = mapState.style) {
        StyleState.Loading -> StyleSpec(null, null)
        is StyleState.Ready -> StyleSpec(s.json, s.facts)
        is StyleState.Fallback -> StyleSpec(s.json, null)
        is StyleState.Package -> StyleSpec(s.json, s.facts)
    }
    val routeOverlay = if (navState.active && navState.route != null) {
        RouteOverlay(
            selected = navState.route.geometry,
            waypoints = listOfNotNull(navState.destination?.let { it.point to WaypointKind.DESTINATION }),
        )
    } else {
        val saved = (routeState.result as? RouteResult.SavedOffline)?.geometry().orEmpty()
        RouteOverlay(
            selected = routeState.selectedRoute?.geometry ?: saved,
            alternatives = routeState.alternativeRoutes.map { it.geometry },
            waypoints = listOfNotNull(routeState.origin?.let { it.point to WaypointKind.ORIGIN }) +
                routeState.via.map { it.point to WaypointKind.VIA } +
                listOfNotNull(routeState.destination?.let { it.point to WaypointKind.DESTINATION }),
            traffic = routeState.traffic,
        )
    }
    // Guidance waits for the user to reach a route that could not start at them (NavUiState.toRouteMeters): show the
    // user and the nearest point of the route — close and heading-up, the map showed only the surroundings.
    val joinArea = if (navState.active && navState.toRouteMeters != null) {
        val here = navState.position?.point
        val nearest = navState.progress?.snapped
        if (here != null && nearest != null) BoundingBox.around(listOf(here, nearest)) else null
    } else {
        null
    }
    val render = MapRenderModel(
        results = mapState.results?.places?.map { it.location }.orEmpty(),
        selected = mapState.sheet?.place?.location,
        favorites = mapState.favoriteMarkers,
        route = routeOverlay,
        measure = mapState.measure?.points.orEmpty(),
        simulated = navState.position?.point?.takeIf { navState.active && navState.mode == NavMode.SIMULATION },
        buildings3d = mapState.settings.buildings3d,
        // Only while a category's results are open (and not under guidance): the ordinary map stays uncluttered.
        searchArea = mapState.results?.anchor?.takeIf { !navState.active }?.let { SearchAreaOverlay(it.point, it.radiusMeters) },
        staticSignals = staticSignals,
    )
    MapLibreHost(
        startCamera = mapState.camera,
        style = style,
        render = render,
        colors = colors,
        command = mapState.cameraCommand,
        onCommandConsumed = vm::onCameraCommandApplied,
        myLocation = mapState.myLocation,
        locationPermission = mapState.hasLocationPermission,
        followMode = if (navState.active) FollowMode.NONE else mapState.followMode,
        navigationCamera = if (navState.active && joinArea == null) navState.position?.let { it.snapped ?: it.point } else null,
        navigationBearing = if (navState.active) navState.position?.bearing else null,
        fitPadding = fitPadding,
        navigationFit = joinArea,
        navigationFitPadding = navigationFitPadding(),
        contentDescription = stringResource(R.string.map_content_description),
        signals = signals,
        describeSignal = { marker -> signalDescription(resources, marker) },
        describeStaticSignal = { signal, center -> staticSignalDescription(resources, signal, center, mapState.settings.unitSystem) },
        listener = object : MapHostListener {
            override fun onMapClick(point: GeoPoint, featureId: String?) = vm.onMapClick(point, featureId)
            override fun onMapLongClick(point: GeoPoint) = vm.onMapLongPress(point)
            override fun onCameraMove(camera: CameraPosition, metersPerPixel: Double?) = vm.onCameraMoved(camera, metersPerPixel)
            override fun onCameraIdle(camera: CameraPosition, visibleArea: BoundingBox?, metersPerPixel: Double?) =
                vm.onCameraIdle(camera, visibleArea, metersPerPixel)
            override fun onTrackingDismissed() = vm.onTrackingDismissed()
            override fun onMapLoadFailed() = vm.onMapLoadFailed()
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/** Room the guidance overlay takes (see NavigationOverlay): a side column on a landscape phone, else top and bottom. */
@Composable
private fun navigationFitPadding(): PaddingValues {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) {
        val width = size.width.toDp()
        val height = size.height.toDp()
        if (navigationUsesSideColumn(width, height)) {
            PaddingValues(start = navigationSideColumnWidth(width) + 24.dp, top = 24.dp, end = 40.dp, bottom = 24.dp)
        } else {
            PaddingValues(start = 40.dp, top = 210.dp, end = 40.dp, bottom = 230.dp)
        }
    }
}

@Composable
fun NavigationLayer(state: NavUiState, units: UnitSystem, vm: NavigationViewModel, onOpenLocationSettings: () -> Unit) {
    NavigationOverlay(
        state = state,
        units = units,
        actions = object : NavigationActions {
            override fun pause() = vm.pause()
            override fun resume() = vm.resume()
            override fun setSpeed(multiplier: Int) = vm.setSpeed(multiplier)
            override fun toggleVoice() = vm.toggleVoice()
            override fun deviate() = vm.simulateDeviation()
            override fun exit() = vm.stop()
            override fun openLocationSettings() = onOpenLocationSettings()
        },
    )
}

/** Status banners over the map: offline, degraded basemap, cached style. */
@Composable
internal fun MapBanners(state: MapUiState, onRetryStyle: () -> Unit) {
    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!state.online) InfoBanner(stringResource(R.string.map_offline_banner), icon = Icons.Filled.CloudOff)
        when (val style = state.style) {
            is StyleState.Fallback -> InfoBanner(
                text = stringResource(R.string.map_fallback_banner),
                icon = Icons.Filled.GridOn,
                actionLabel = stringResource(R.string.action_retry),
                onAction = onRetryStyle,
            )
            // Offline, the banner above already says so; online, an old copy means that the style server did not answer.
            is StyleState.Ready -> if (style.origin == DataOrigin.CACHED && state.online) {
                InfoBanner(stringResource(R.string.map_cached_style_banner), icon = Icons.Filled.CloudOff)
            }
            is StyleState.Package -> InfoBanner(stringResource(R.string.map_offline_package_banner, style.pkg.name), icon = Icons.Filled.Layers)
            StyleState.Loading -> Unit
        }
    }
}

@Composable
private fun BottomCorner(
    state: MapUiState,
    onOpenLicenses: () -> Unit,
    /** Top edge (in root coordinates) of the scale bar and attribution, to know how much map they cover. */
    onChromeTop: (Float) -> Unit = {},
    /** A status over the scale bar (the traffic-light layer's chip). */
    status: @Composable () -> Unit = {},
    controls: @Composable () -> Unit,
) {
    // The map's buttons keep their size (a weighted child is measured last): the chip, scale bar and attribution take
    // what is left beside them — on a 360 dp phone the chip alone used to leave the location button 46 of its 56 dp.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(
            Modifier.weight(1f, fill = false).padding(end = 8.dp).onGloballyPositioned { onChromeTop(it.boundsInRoot().top) },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            status()
            ScaleBar(state.metersPerPixel, state.settings.unitSystem)
            // An offline package carries its own attribution (the user is responsible for the data's licence).
            val packageAttribution = (state.style as? StyleState.Package)?.pkg?.let { pkg ->
                stringResource(R.string.map_offline_package_attribution, pkg.name, pkg.attribution ?: stringResource(R.string.offline_no_attribution))
            }
            AttributionLabel(onOpenLicenses, Modifier.widthIn(max = 260.dp), text = packageAttribution)
        }
        controls()
    }
}

/** What the traffic-light chip and card on the map can do besides moving the map. */
interface SignalLayerActions {
    fun enable()
    fun retry()
    fun openSettings()
}

/**
 * Controls and cards over the map. With [panelsInPane] (tablet two-pane layout) the search bar, chips and cards live in
 * the side pane ([MapPane]) and only map controls, banners and the crosshair stay over the map.
 */
@Composable
fun MapTabOverlay(
    state: MapUiState,
    vm: MapViewModel,
    onSearch: () -> Unit,
    onLayers: () -> Unit,
    onOpenLicenses: () -> Unit,
    placeActions: PlaceActions,
    panelsInPane: Boolean = false,
    /** Heights of the map covered by the search bar/chips (top) and the card or results with the attribution (bottom). */
    onObscuredChange: (top: Dp, bottom: Dp) -> Unit = { _, _ -> },
    /** The OpenStreetMap traffic-light layer's state, said in a chip over the scale bar. */
    signalStatus: StaticLayerStatus = StaticLayerStatus.Hidden,
    signalActions: SignalLayerActions? = null,
) {
    // Search results and category results are fitted between the search bar/chips and the panel below.
    val tracker = remember { ObscuredTracker() }
    val panelShown = !panelsInPane && (state.sheet != null || state.results != null || state.measure != null || state.signalInfo != null)
    ReportObscured(tracker, topShown = true, panelShown = panelShown, onChange = onObscuredChange)
    Box(Modifier.fillMaxSize().obscuredArea(tracker)) {
        Column(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp).obscuresTop(tracker),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!panelsInPane && state.measure == null && !state.pickingOnMap) {
                SearchBarButton(onClick = onSearch, modifier = Modifier.padding(horizontal = 12.dp).widthIn(max = PANEL_MAX_WIDTH))
                CategoryChips(selected = state.results?.category, onSelect = vm::onCategorySelected)
            }
            MapBanners(state, vm::retryStyle)
            if (state.style == StyleState.Loading) FloatingLabel(stringResource(R.string.map_loading), Modifier.padding(horizontal = 12.dp))
        }
        if (state.settings.showCenterCoordinates || state.pickingOnMap) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CenterCrosshair()
                if (state.settings.showCenterCoordinates) {
                    FloatingLabel(
                        stringResource(
                            R.string.map_center_coordinates,
                            CoordinateFormatter.format(state.camera.target, state.settings.coordinateFormat),
                        ),
                    )
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val chip: @Composable () -> Unit = {
                // Not over an open card, results or measuring: those have the user's attention (and the bottom of the map).
                if (signalActions != null && !panelShown && !state.pickingOnMap) {
                    SignalLayerStatusChip(
                        status = signalStatus,
                        onEnable = signalActions::enable,
                        onZoomIn = vm::zoomInForSignals,
                        onRetry = signalActions::retry,
                        onOpenSettings = signalActions::openSettings,
                        modifier = Modifier.widthIn(max = 290.dp),
                    )
                }
            }
            BottomCorner(state, onOpenLicenses, onChromeTop = tracker::onChromeTop, status = chip) {
                MapControlColumn(
                    bearing = state.camera.bearing,
                    tilted = state.camera.tilt > 1.0,
                    followMode = state.followMode,
                    onLayers = onLayers,
                    onToggle3d = vm::toggleTilt,
                    onResetNorth = vm::resetNorth,
                    onZoomIn = { vm.moveCamera(CameraAction.ZoomBy(1.0)) },
                    onZoomOut = { vm.moveCamera(CameraAction.ZoomBy(-1.0)) },
                    onMyLocation = vm::onMyLocationPressed,
                    maxHeight = tracker.controlsMaxHeight(topShown = true, panelShown = panelShown, LocalDensity.current),
                )
            }
            Spacer(Modifier.height(8.dp))
            if (!panelsInPane) {
                MapPanels(
                    state,
                    vm,
                    placeActions,
                    Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp).widthIn(max = PANEL_MAX_WIDTH).obscuresBottom(tracker),
                )
            }
        }
    }
}

/** The measuring panel, place card or results list — floating over the map, or stacked in the tablet pane. */
@Composable
private fun MapPanels(state: MapUiState, vm: MapViewModel, placeActions: PlaceActions, modifier: Modifier, inPane: Boolean = false) {
    val sheet = state.sheet
    val results = state.results
    val measure = state.measure
    val signal = state.signalInfo
    val context = LocalContext.current
    when {
        measure != null -> MeasurePanel(measure, state.settings.unitSystem, vm::undoMeasurePoint, vm::stopMeasure, modifier)
        signal != null -> StaticSignalCard(
            tap = signal,
            onClose = vm::closeSignalInfo,
            onZoom = { vm.zoomToSignals(signal) },
            onOpenOsm = { node -> ExternalActions.openWeb(context, StaticSignalFeature.osmUrl(node)) },
            modifier = modifier,
        )
        sheet != null -> PlaceCard(
            sheet = sheet,
            settings = state.settings,
            distanceMeters = GeoMath.distanceMeters(state.distanceReference, sheet.place.location),
            distanceFromMe = state.distanceFromMe,
            actions = placeActions,
            modifier = modifier,
            tall = inPane,
            distanceUncertaintyMeters = state.distanceUncertaintyMeters,
        )
        results != null -> ResultsPanel(
            results = results,
            reference = state.distanceReference,
            units = state.settings.unitSystem,
            onSelect = { vm.selectPlace(it, moveCamera = true) },
            onRetry = vm::retryResults,
            onClose = vm::clearResults,
            modifier = modifier,
            listMaxHeight = if (inPane) PANE_LIST_MAX_HEIGHT else 260.dp,
            referenceUncertaintyMeters = state.distanceUncertaintyMeters,
        )
        inPane -> Text(
            stringResource(R.string.pane_map_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** Tablet side pane of the map tab: search, categories and the active card, next to the map. */
@Composable
fun MapPane(state: MapUiState, vm: MapViewModel, onSearch: () -> Unit, placeActions: PlaceActions) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.measure == null && !state.pickingOnMap) {
            SearchBarButton(onClick = onSearch, modifier = Modifier.fillMaxWidth())
            CategoryChips(selected = state.results?.category, onSelect = vm::onCategorySelected)
        }
        MapPanels(state, vm, placeActions, Modifier.fillMaxWidth(), inPane = true)
    }
}

@Composable
fun RouteTabOverlay(
    mapState: MapUiState,
    routeState: RouteUiState,
    units: UnitSystem,
    mapVm: MapViewModel,
    routeVm: RouteViewModel,
    onPick: (PickTarget, Int?) -> Unit,
    onConfirmPick: () -> Unit,
    onFitRoute: () -> Unit,
    onStartNavigation: (Route) -> Unit,
    onStartPreview: (Route) -> Unit,
    onShare: () -> Unit,
    onEnableDemo: () -> Unit,
    onOpenLicenses: () -> Unit,
    panelsInPane: Boolean = false,
    /** Heights of the map covered by the planner (top) and the results panel (bottom), for camera fits. */
    onObscuredChange: (top: Dp, bottom: Dp) -> Unit = { _, _ -> },
) {
    // The planner, the results panel and the scale bar/attribution above it cover parts of the map: route fits avoid them.
    val tracker = remember { ObscuredTracker() }
    val cardsShown = !panelsInPane && !mapState.pickingOnMap
    ReportObscured(tracker, topShown = cardsShown, panelShown = cardsShown, onChange = onObscuredChange)
    Box(Modifier.fillMaxSize().obscuredArea(tracker)) {
        if (panelsInPane) {
            Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(8.dp)) { MapBanners(mapState, mapVm::retryStyle) }
            if (mapState.pickingOnMap) Box(Modifier.align(Alignment.Center)) { CenterCrosshair() }
        } else if (!mapState.pickingOnMap) {
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(8.dp)
                    .widthIn(max = PANEL_MAX_WIDTH)
                    .obscuresTop(tracker),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RoutePlannerCard(state = routeState, actions = routePlannerActions(routeVm, onPick))
                MapBanners(mapState, mapVm::retryStyle)
            }
        } else {
            Box(Modifier.align(Alignment.Center)) { CenterCrosshair() }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            BottomCorner(mapState, onOpenLicenses, onChromeTop = tracker::onChromeTop) {
                MapControlColumn(
                    bearing = mapState.camera.bearing,
                    tilted = mapState.camera.tilt > 1.0,
                    followMode = mapState.followMode,
                    onLayers = {},
                    onToggle3d = mapVm::toggleTilt,
                    onResetNorth = mapVm::resetNorth,
                    onZoomIn = { mapVm.moveCamera(CameraAction.ZoomBy(1.0)) },
                    onZoomOut = { mapVm.moveCamera(CameraAction.ZoomBy(-1.0)) },
                    onMyLocation = mapVm::onMyLocationPressed,
                    showLayers = false,
                    maxHeight = tracker.controlsMaxHeight(topShown = cardsShown, panelShown = cardsShown, LocalDensity.current),
                )
            }
            Spacer(Modifier.height(8.dp))
            val panelModifier = Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp).widthIn(max = PANEL_MAX_WIDTH)
            if (panelsInPane) {
                // Confirm/cancel stay next to the crosshair they act on, also in the two-pane layout.
                if (mapState.pickingOnMap) PickOnMapPanel(onConfirm = onConfirmPick, onCancel = mapVm::cancelPickOnMap, modifier = panelModifier)
            } else {
                if (mapState.pickingOnMap) {
                    PickOnMapPanel(onConfirm = onConfirmPick, onCancel = mapVm::cancelPickOnMap, modifier = panelModifier)
                } else {
                    RouteResultPanel(
                        state = routeState,
                        units = units,
                        actions = routeResultActions(routeVm, onFitRoute, onStartNavigation, onStartPreview, onShare, onEnableDemo),
                        modifier = panelModifier.obscuresBottom(tracker),
                        maxHeight = tracker.panelMaxHeight(topShown = true, preferred = ROUTE_PANEL_MAX_HEIGHT, LocalDensity.current),
                    )
                }
            }
        }
    }
}

private fun routeResultActions(
    routeVm: RouteViewModel,
    onFitRoute: () -> Unit,
    onStartNavigation: (Route) -> Unit,
    onStartPreview: (Route) -> Unit,
    onShare: () -> Unit,
    onEnableDemo: () -> Unit,
) = object : RouteResultActions {
    override fun select(index: Int) = routeVm.selectRoute(index)
    override fun fitRoute() = onFitRoute()
    override fun startNavigation(route: Route) = onStartNavigation(route)
    override fun startPreview(route: Route) = onStartPreview(route)
    override fun share() = onShare()
    override fun retry() = routeVm.retry()
    override fun enableDemo() = onEnableDemo()
}

private fun routePlannerActions(routeVm: RouteViewModel, onPick: (PickTarget, Int?) -> Unit) = object : RoutePlannerActions {
    override fun pick(target: PickTarget, viaIndex: Int?) = onPick(target, viaIndex)
    override fun removeVia(index: Int) = routeVm.removeVia(index)
    override fun swap() = routeVm.swap()
    override fun clear() = routeVm.clear()
    override fun setMode(mode: TravelMode) = routeVm.setMode(mode)
    override fun toggleAvoid(avoidance: Avoidance) = routeVm.toggleAvoid(avoidance)
}

/** Tablet side pane of the route tab: the planner above the results (picking a point on the map is confirmed there). */
@Composable
fun RoutePane(
    mapState: MapUiState,
    routeState: RouteUiState,
    units: UnitSystem,
    routeVm: RouteViewModel,
    onPick: (PickTarget, Int?) -> Unit,
    onFitRoute: () -> Unit,
    onStartNavigation: (Route) -> Unit,
    onStartPreview: (Route) -> Unit,
    onShare: () -> Unit,
    onEnableDemo: () -> Unit,
) {
    // Scrolls as a whole: on a phone in landscape the planner card took nearly all of the pane's height, and the results
    // with «Начать навигацию» were left a strip of a few dozen dp.
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RoutePlannerCard(state = routeState, actions = routePlannerActions(routeVm, onPick))
        if (!mapState.pickingOnMap) {
            RouteResultPanel(
                state = routeState,
                units = units,
                actions = routeResultActions(routeVm, onFitRoute, onStartNavigation, onStartPreview, onShare, onEnableDemo),
                maxHeight = PANE_LIST_MAX_HEIGHT,
            )
        }
    }
}

@Composable
fun LayersLayer(
    settings: AppSettings,
    trafficOn: Boolean,
    hasRoute: Boolean,
    vms: MainViewModels,
    onDismiss: () -> Unit,
    onPanorama: () -> Unit,
    onIndoor: () -> Unit,
    onTransit: () -> Unit,
    onTrafficSignals: () -> Unit,
    signalStatus: SignalSourceStatus,
) {
    LayersSheet(
        settings = settings,
        trafficOn = trafficOn,
        hasRoute = hasRoute,
        signalStatus = signalStatus,
        actions = object : LayersActions {
            override fun setStyle(choice: MapStyleChoice) = vms.map.setMapStyle(choice)
            override fun setLabels(language: LabelLanguage) = vms.map.setLabelLanguage(language)
            override fun setBuildings3d(enabled: Boolean) = vms.map.setBuildings3d(enabled)
            override fun setTraffic(enabled: Boolean) {
                vms.map.setTrafficLayer(enabled)
                vms.route.setTrafficEnabled(enabled && settings.demoMode)
            }
            override fun setCenterCoordinates(enabled: Boolean) = vms.map.setShowCenterCoordinates(enabled)
            override fun openPanorama() = onPanorama()
            override fun openIndoor() = onIndoor()
            override fun openTransit() = onTransit()
            override fun setTrafficSignals(enabled: Boolean) = vms.signals.setEnabled(enabled)
            override fun openTrafficSignals() = onTrafficSignals()
            override fun startMeasure() {
                onDismiss()
                vms.map.startMeasure()
            }
            override fun dismiss() = onDismiss()
        },
    )
}

/** Place-card actions: view-model calls plus intents to other apps (share, browser, dialer, e-mail). */
fun placeActions(
    context: Context,
    resources: Resources,
    vms: MainViewModels,
    unnamed: String,
    onRouteTo: (Place) -> Unit,
    onRouteFrom: (Place) -> Unit,
    onSave: () -> Unit,
    onPanorama: (Place) -> Unit,
    shortcutLabel: (ShortcutKind) -> String,
): PlaceActions = object : PlaceActions {
    override fun close() = vms.map.closeSheet()
    override fun routeTo(place: Place) = onRouteTo(place)
    override fun routeFrom(place: Place) = onRouteFrom(place)
    override fun save() = onSave()
    override fun removeFavorite() = vms.map.removeFavorite()
    override fun share(place: Place) = ExternalActions.share(
        context,
        ShareTextBuilder.place(place.title(unnamed), place.address?.formatted ?: place.address?.shortLine(), place.location),
        resources.getString(R.string.place_share_title),
    )
    override fun copyCoordinates(text: String) {
        ExternalActions.copy(context, resources.getString(R.string.place_coordinates), text)
        android.widget.Toast.makeText(context, R.string.place_copied, android.widget.Toast.LENGTH_SHORT).show()
    }
    override fun openWeb(url: String) {
        ExternalActions.openWeb(context, url)
    }
    override fun dial(phone: String) {
        ExternalActions.dial(context, phone)
    }
    override fun email(address: String) {
        ExternalActions.email(context, address)
    }
    override fun setShortcut(kind: ShortcutKind) = vms.map.setShortcut(kind, shortcutLabel(kind))
    override fun retryReverse() = vms.map.retryReverse()
    override fun openPanorama(place: Place) = onPanorama(place)
}

/** Search-screen actions for exploring the map or picking a route point. */
fun searchActions(
    purpose: SearchPurpose,
    vms: MainViewModels,
    mapState: MapUiState,
    unnamed: String,
    myLocationLabel: String,
    closeOverlay: () -> Unit,
    applyPick: (Waypoint) -> Unit,
    requestLocation: () -> Unit,
    startPickOnMap: () -> Unit,
    onLocationUnknown: () -> Unit,
): SearchActions {
    val picking = purpose is SearchPurpose.PickPoint
    fun show(place: Place) {
        if (picking) {
            applyPick(place.toWaypoint(unnamed))
        } else {
            closeOverlay()
            vms.map.selectPlace(place)
        }
    }
    return object : SearchActions {
        override fun close() {
            closeOverlay()
            vms.search.reset()
        }

        override fun submit() = vms.search.submit(mapState.visibleArea, reference = mapState.distanceReference)

        override fun searchEverywhere() = vms.search.submit(mapState.visibleArea, everywhere = true)

        override fun placeChosen(place: Place) {
            vms.search.onPlaceChosen(place, unnamed)
            show(place)
        }

        override fun showAllOnMap(places: List<Place>, query: String, origin: DataOrigin) {
            closeOverlay()
            vms.map.showSearchResults(query, places, origin)
        }

        override fun suggestionChosen(suggestion: LocalSuggestion) {
            when (suggestion) {
                is LocalSuggestion.Coordinates -> if (picking) {
                    applyPick(Waypoint(suggestion.point, CoordinateFormatter.decimal(suggestion.point, 5)))
                } else {
                    closeOverlay()
                    vms.map.showPoint(suggestion.point)
                }
                is LocalSuggestion.Category -> {
                    closeOverlay()
                    vms.map.onCategorySelected(suggestion.category)
                }
                is LocalSuggestion.ShortcutPlace -> show(suggestion.shortcut.toPlace(suggestion.title))
                is LocalSuggestion.Favorite -> show(suggestion.favorite.toPlace())
                is LocalSuggestion.History -> {
                    val snapshot = suggestion.entry.place
                    if (snapshot != null) {
                        show(snapshot.toPlace())
                    } else {
                        vms.search.runQuery(suggestion.entry.query, mapState.visibleArea, mapState.distanceReference)
                    }
                }
            }
        }

        override fun pickMyLocation() {
            // Only a current fix: an old last-known one would start the route where the user was, not where they are.
            val fix = mapState.currentLocation
            when {
                fix != null -> applyPick(MyLocationPoint.waypoint(fix.point, myLocationLabel))
                !mapState.hasLocationPermission -> requestLocation()
                else -> onLocationUnknown()
            }
        }

        override fun pickOnMap() = startPickOnMap()
    }
}
