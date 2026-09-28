package com.alex.rusmap.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.graphics.toColorInt
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.alex.rusmap.BuildConfig
import com.alex.rusmap.R
import com.alex.rusmap.core.data.style.MapStyles
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.format.CoordinateFormatter
import com.alex.rusmap.core.domain.link.DeepLink
import com.alex.rusmap.core.domain.link.LabeledPoint
import com.alex.rusmap.core.domain.link.ShareTextBuilder
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.IndoorBuilding
import com.alex.rusmap.core.domain.model.Panorama
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.Route
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.core.domain.model.ThemeMode
import com.alex.rusmap.core.domain.model.Waypoint
import com.alex.rusmap.core.domain.usecase.PlaceSearchUseCase
import com.alex.rusmap.platform.ExternalActions
import com.alex.rusmap.ui.common.ConfirmDialog
import com.alex.rusmap.ui.common.OneLineLabel
import com.alex.rusmap.ui.common.OneShotMessageEffect
import com.alex.rusmap.ui.common.appContainer
import com.alex.rusmap.ui.common.categoryLabelRes
import com.alex.rusmap.ui.common.errorMessage
import com.alex.rusmap.ui.common.modeLabelRes
import com.alex.rusmap.ui.common.rusMapViewModel
import com.alex.rusmap.ui.common.rusMapViewModelWithState
import com.alex.rusmap.ui.common.shortcutLabelRes
import com.alex.rusmap.ui.common.toPlace
import com.alex.rusmap.ui.common.toWaypoint
import com.alex.rusmap.ui.favorites.FavoritesActions
import com.alex.rusmap.ui.favorites.FavoritesScreen
import com.alex.rusmap.ui.favorites.FavoritesViewModel
import com.alex.rusmap.ui.history.HistoryScreen
import com.alex.rusmap.ui.history.HistoryViewModel
import com.alex.rusmap.ui.indoor.IndoorScreen
import com.alex.rusmap.ui.map.CameraAction
import com.alex.rusmap.ui.map.FloatingLabel
import com.alex.rusmap.ui.map.MapEvent
import com.alex.rusmap.ui.map.MapMessage
import com.alex.rusmap.ui.map.MapViewModel
import com.alex.rusmap.ui.map.OverlayColors
import com.alex.rusmap.ui.navigation.InterruptedNavigationDialog
import com.alex.rusmap.ui.navigation.NavMode
import com.alex.rusmap.ui.navigation.NavMessage
import com.alex.rusmap.ui.navigation.NavigationViewModel
import com.alex.rusmap.ui.panorama.PanoramaScreen
import com.alex.rusmap.ui.place.FavoriteEditorDialog
import com.alex.rusmap.ui.route.MyLocationPoint
import com.alex.rusmap.ui.route.RouteMessage
import com.alex.rusmap.ui.route.RouteResult
import com.alex.rusmap.ui.route.RouteUiState
import com.alex.rusmap.ui.route.geometry
import com.alex.rusmap.ui.route.RouteViewModel
import com.alex.rusmap.ui.search.PickTarget
import com.alex.rusmap.ui.search.SearchActions
import com.alex.rusmap.ui.search.SearchEvent
import com.alex.rusmap.ui.search.SearchOverlay
import com.alex.rusmap.ui.search.SearchPurpose
import com.alex.rusmap.ui.search.SearchViewModel
import com.alex.rusmap.ui.search.SuggestionLabels
import com.alex.rusmap.ui.search.rememberSearchPurpose
import com.alex.rusmap.ui.settings.CachePage
import com.alex.rusmap.ui.settings.DataTransferViewModel
import com.alex.rusmap.ui.settings.GpxLabels
import com.alex.rusmap.ui.settings.LicensesPage
import com.alex.rusmap.ui.settings.MorePage
import com.alex.rusmap.ui.settings.MorePageScaffold
import com.alex.rusmap.ui.settings.MoreRoot
import com.alex.rusmap.ui.settings.OfflineMapsPage
import com.alex.rusmap.ui.settings.OfflineMapsViewModel
import com.alex.rusmap.ui.settings.PrivacyPage
import com.alex.rusmap.ui.settings.ProvidersPage
import com.alex.rusmap.ui.settings.SettingsMessage
import com.alex.rusmap.ui.settings.SettingsViewModel
import com.alex.rusmap.ui.settings.TransferPage
import com.alex.rusmap.ui.signals.SignalMapInputs
import com.alex.rusmap.ui.signals.TrafficSignalsPage
import com.alex.rusmap.ui.signals.TrafficSignalsViewModel
import com.alex.rusmap.ui.transit.TransitScreen
import com.alex.rusmap.ui.transit.TransitViewModel

enum class MainTab { MAP, ROUTE, TRANSIT, FAVORITES, MORE }

sealed interface FullPage {
    data class PanoramaAt(val point: GeoPoint) : FullPage
    data object Indoor : FullPage
}

/** Saves the page as a short string: "indoor" or "panorama:<lat>,<lon>". */
val FullPageSaver: Saver<FullPage?, String> = Saver(
    save = { page ->
        when (page) {
            null -> null
            FullPage.Indoor -> "indoor"
            is FullPage.PanoramaAt -> "panorama:${page.point.latitude},${page.point.longitude}"
        }
    },
    restore = { saved ->
        when {
            saved == "indoor" -> FullPage.Indoor
            saved.startsWith("panorama:") -> saved.removePrefix("panorama:").split(',').takeIf { it.size == 2 }?.let { (lat, lon) ->
                val latitude = lat.toDoubleOrNull()
                val longitude = lon.toDoubleOrNull()
                if (latitude != null && longitude != null && GeoPoint.isValid(latitude, longitude)) {
                    FullPage.PanoramaAt(GeoPoint(latitude, longitude))
                } else {
                    null
                }
            }
            else -> null
        }
    },
)

/** Zoom for a search around a point handed over by another app (`geo:<lat>,<lon>?q=…`). */
private const val SEARCH_NEAR_ZOOM = 15.0

/** Space kept between a fitted route and the panels around it. */
private val FIT_MARGIN = 16.dp

/** The full-screen page shown over the tabs, if any; kept across rotation, window resizing and process death. */
@Composable
fun rememberFullPage(): MutableState<FullPage?> = rememberSaveable(stateSaver = FullPageSaver) { mutableStateOf(null) }

/** Holds every screen-level view model of the main shell (all scoped to the activity). */
class MainViewModels(
    val map: MapViewModel,
    val search: SearchViewModel,
    val route: RouteViewModel,
    val navigation: NavigationViewModel,
    val favorites: FavoritesViewModel,
    val transit: TransitViewModel,
    val settings: SettingsViewModel,
    val history: HistoryViewModel,
    val transfer: DataTransferViewModel,
    val offlineMaps: OfflineMapsViewModel,
    val signals: TrafficSignalsViewModel,
)

@Composable
fun rememberMainViewModels(): MainViewModels = MainViewModels(
    map = rusMapViewModelWithState { c, savedState ->
        MapViewModel(
            c.settingsRepository, c.favoritesRepository, c.shortcutsRepository, c.providerRegistry,
            c.styleLoader, c.locationClient, c.connectivity.isOnline, c.offlinePackages, savedState, c.elapsedRealtimeClock, c.wallClock,
        )
    },
    search = rusMapViewModel { c ->
        SearchViewModel(
            c.historyRepository, c.favoritesRepository, c.shortcutsRepository, c.settingsRepository, c.providerRegistry,
            SuggestionLabels(categoryTitle = { c.string(categoryLabelRes(it)) }, shortcutTitle = { c.string(shortcutLabelRes(it)) }),
        )
    },
    route = rusMapViewModelWithState { c, savedState ->
        RouteViewModel(c.providerRegistry, c.historyRepository, c.settingsRepository, savedState, c.wallClock)
    },
    navigation = rusMapViewModelWithState { c, savedState ->
        NavigationViewModel(
            c.providerRegistry, c.voiceGuide, c.settingsRepository, c.locationClient, savedState, c.liveSessionStore,
            c.elapsedRealtimeClock, c.wallClock,
        )
    },
    favorites = rusMapViewModel { c -> FavoritesViewModel(c.favoritesRepository, c.shortcutsRepository) },
    transit = rusMapViewModel { c -> TransitViewModel(c.providerRegistry, c.settingsRepository) },
    settings = rusMapViewModel { c -> SettingsViewModel(c.settingsRepository, c.historyRepository, c.userDataRepository, c.cacheManager) },
    history = rusMapViewModel { c -> HistoryViewModel(c.historyRepository) },
    transfer = rusMapViewModel { c ->
        DataTransferViewModel(
            c.userDataRepository, c.documentStore, c.wallClock, BuildConfig.VERSION_NAME,
            GpxLabels(
                groupName = c.string(R.string.gpx_group_name),
                untitledPoint = c.string(R.string.gpx_untitled_point),
                trackStart = c.string(R.string.gpx_track_start),
                trackEnd = c.string(R.string.gpx_track_end),
                modeLabel = { c.string(modeLabelRes(it)) },
            ),
        )
    },
    offlineMaps = rusMapViewModel { c -> OfflineMapsViewModel(c.offlinePackages, c.binaryDocuments) },
    signals = rusMapViewModel { c -> TrafficSignalsViewModel(c.providerRegistry, c.settingsRepository, c.elapsedRealtimeClock, c.wallClock) },
)

@Composable
fun MainScreen(appVm: AppViewModel, vms: MainViewModels = rememberMainViewModels()) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val container = appContainer()
    val mapState by vms.map.state.collectAsStateWithLifecycle()
    val searchState by vms.search.state.collectAsStateWithLifecycle()
    val routeState by vms.route.state.collectAsStateWithLifecycle()
    val navState by vms.navigation.state.collectAsStateWithLifecycle()
    // The navigation camera leaves the map tilted and heading-up: once guidance ends, the map is flat and north-up again.
    var wasNavigating by rememberSaveable { mutableStateOf(false) }
    // A link opened during guidance, or while an interrupted one is being resumed, waits for it to end.
    val guiding = navState.active || navState.resuming
    LaunchedEffect(guiding) { appVm.setNavigating(guiding) }
    LaunchedEffect(navState.active) {
        vms.map.setNavigationActive(navState.active)
        if (navState.active) {
            wasNavigating = true
        } else if (wasNavigating) {
            wasNavigating = false
            vms.map.moveCamera(CameraAction.ResetView)
        }
    }
    val favoritesState by vms.favorites.state.collectAsStateWithLifecycle()
    val transitState by vms.transit.state.collectAsStateWithLifecycle()
    val settingsState by vms.settings.state.collectAsStateWithLifecycle()
    val historyState by vms.history.state.collectAsStateWithLifecycle()
    val transferState by vms.transfer.state.collectAsStateWithLifecycle()
    val offlineMapsState by vms.offlineMaps.state.collectAsStateWithLifecycle()
    val signalsState by vms.signals.state.collectAsStateWithLifecycle()
    val pendingLink by appVm.pendingLink.collectAsStateWithLifecycle()
    val settings = mapState.settings

    var tab by rememberSaveable { mutableStateOf(MainTab.MAP) }
    var morePage by rememberSaveable { mutableStateOf(MorePage.ROOT) }
    // Saveable: rotating the phone or resizing the window must not close the search screen, the route-point picker
    // or a full-screen page.
    var searchPurpose by rememberSearchPurpose()
    var pickTarget by rememberSaveable { mutableStateOf<PickTarget?>(null) }
    var pickViaIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var layersOpen by rememberSaveable { mutableStateOf(false) }
    var fullPage by rememberFullPage()
    // Saveable like the other dialogs: a rotation closed «Сохранить в избранное» and lost what was typed.
    var favoriteEditorOpen by rememberSaveable { mutableStateOf(false) }
    // Saveable: a rotation or window resize while the permission dialog is open must not lose the user's intent.
    var showLocationRationale by rememberSaveable { mutableStateOf(false) }
    var showNavigationRationale by rememberSaveable { mutableStateOf(false) }
    var pendingNavigationRouteId by rememberSaveable { mutableStateOf<String?>(null) }
    // «Продолжить» on an interrupted session waits for the precise-location permission (rationale + system request).
    var pendingNavigationResume by rememberSaveable { mutableStateOf(false) }
    var confirmDemo by rememberSaveable { mutableStateOf(false) }
    // Map height covered by the route planner (top) and results panel (bottom), measured on phones for camera fits.
    var routeObscured by remember { mutableStateOf<Pair<Dp, Dp>?>(null) }
    var mapObscured by remember { mutableStateOf<Pair<Dp, Dp>?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val unnamed = stringResource(R.string.place_unnamed)
    val myLocationLabel = stringResource(R.string.map_my_location)

    val dark = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    LaunchedEffect(dark) { vms.map.setDarkTheme(dark) }
    LifecycleResumeEffect(Unit) {
        vms.map.onForeground()
        vms.signals.onForeground()
        onPauseOrDispose {
            vms.map.onBackground()
            vms.signals.onBackground()
        }
    }
    // Traffic lights follow the map (its centre, area and zoom) and, under live guidance, the user and the route's direction.
    val liveGuidance = navState.active && navState.mode == NavMode.LIVE
    val guidanceBearing = navState.position?.bearing?.takeIf { liveGuidance }
    LaunchedEffect(mapState.currentLocation, mapState.camera.zoom, mapState.camera.target, mapState.visibleArea, liveGuidance, guidanceBearing) {
        vms.signals.onMapInputs(
            SignalMapInputs(
                fix = mapState.currentLocation,
                zoom = mapState.camera.zoom,
                center = mapState.camera.target,
                visibleArea = mapState.visibleArea,
                guidance = liveGuidance,
                routeBearing = guidanceBearing,
            ),
        )
    }
    // Live guidance runs only while the app is visible (no background navigation): stop/start follow onStop/onStart.
    LifecycleStartEffect(Unit) {
        vms.navigation.onForeground()
        onStopOrDispose { vms.navigation.onBackground() }
    }

    fun showLocationDisabled() {
        scope.launch {
            val result = snackbar.showSnackbar(
                resources.getString(R.string.location_disabled),
                actionLabel = resources.getString(R.string.location_enable),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) ExternalActions.openLocationSettings(context)
        }
    }

    fun showPreciseLocationRequired() {
        scope.launch {
            val result = snackbar.showSnackbar(
                resources.getString(R.string.nav_precise_required),
                actionLabel = resources.getString(R.string.action_settings),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) ExternalActions.openAppSettings(context)
        }
    }

    /**
     * Live GPS navigation: the precise location permission is requested here, in context, with its own explanation
     * (approximate location is not enough to guide).
     */
    fun startLiveNavigation(route: Route) {
        val destination = routeState.destination ?: return
        when {
            !container.locationClient.hasPrecisePermission() -> {
                pendingNavigationRouteId = route.id
                showNavigationRationale = true
            }
            !container.locationClient.isLocationEnabled() -> showLocationDisabled()
            else -> vms.navigation.startLive(
                route, destination, routeState.via, fromMyLocation = MyLocationPoint.matches(routeState.origin, myLocationLabel),
            )
        }
    }

    /** Continues a session that Android interrupted; like starting, it needs precise location, asked for in context. */
    fun resumeInterruptedNavigation() {
        if (container.locationClient.hasPrecisePermission()) {
            vms.navigation.resumeInterrupted()
        } else {
            pendingNavigationResume = true
            showNavigationRationale = true
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result.values.any { it }
        val activity = context.findActivity()
        val permanently = !granted && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_FINE_LOCATION) &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
        val navigationRouteId = pendingNavigationRouteId
        val resumeNavigation = pendingNavigationResume
        pendingNavigationRouteId = null
        pendingNavigationResume = false
        vms.map.onLocationPermissionResult(granted, permanently, announce = navigationRouteId == null && !resumeNavigation)
        if (navigationRouteId != null || resumeNavigation) {
            // The route itself lives in RouteViewModel (kept across recreation); start it only if it is still selected.
            val route = routeState.selectedRoute?.takeIf { it.id == navigationRouteId }
            when {
                !granted -> scope.launch { snackbar.showSnackbar(resources.getString(R.string.nav_permission_denied)) }
                // Approximate location kept in the system dialog: asking again right away would only repeat the dialog.
                result[Manifest.permission.ACCESS_FINE_LOCATION] != true -> showPreciseLocationRequired()
                resumeNavigation -> vms.navigation.resumeInterrupted()
                route != null -> startLiveNavigation(route)
            }
        }
    }
    LaunchedEffect(Unit) {
        vms.map.eventFlow.collect { event -> if (event == MapEvent.RequestLocationPermission) showLocationRationale = true }
    }

    // --- Shared actions -----------------------------------------------------------------------------
    fun applyPick(waypoint: Waypoint) {
        when (pickTarget) {
            PickTarget.ORIGIN -> vms.route.setOrigin(waypoint)
            PickTarget.DESTINATION -> vms.route.setDestination(waypoint)
            PickTarget.VIA -> pickViaIndex?.let { vms.route.setVia(it, waypoint) } ?: vms.route.addVia(waypoint)
            null -> Unit
        }
        pickTarget = null
        pickViaIndex = null
        searchPurpose = null
        tab = MainTab.ROUTE
    }

    fun routeTo(place: Place) {
        vms.route.setDestination(place.toWaypoint(unnamed))
        if (routeState.origin == null) mapState.currentLocation?.let { vms.route.setOriginToMyLocation(it, myLocationLabel) }
        vms.map.closeSheet()
        tab = MainTab.ROUTE
    }

    fun routeFrom(place: Place) {
        vms.route.setOrigin(place.toWaypoint(unnamed))
        vms.map.closeSheet()
        tab = MainTab.ROUTE
    }

    fun showOnMap(place: Place) {
        tab = MainTab.MAP
        vms.map.selectPlace(place)
    }

    // --- One-shot messages ------------------------------------------------------------------------------
    OneShotMessageEffect(mapState.message, onConsumed = vms.map::onMessageShown) { message ->
        when (message) {
            is MapMessage.Error -> snackbar.showSnackbar(errorMessage(resources, message.error))
            MapMessage.FavoriteSaved -> snackbar.showSnackbar(resources.getString(R.string.favorites_saved))
            is MapMessage.FavoriteRemoved -> {
                val result = snackbar.showSnackbar(
                    resources.getString(R.string.favorites_deleted),
                    actionLabel = resources.getString(R.string.action_undo),
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) vms.map.restoreFavorite(message.favorite)
            }
            is MapMessage.ShortcutSaved -> snackbar.showSnackbar(
                resources.getString(R.string.shortcut_saved, resources.getString(shortcutLabelRes(message.kind))),
            )
            MapMessage.LocationNotCurrent -> snackbar.showSnackbar(resources.getString(R.string.location_not_current))
            MapMessage.LocationDisabled -> {
                val result = snackbar.showSnackbar(
                    resources.getString(R.string.location_disabled),
                    actionLabel = resources.getString(R.string.location_enable),
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) ExternalActions.openLocationSettings(context)
            }
            is MapMessage.LocationDenied -> if (message.permanently) {
                val result = snackbar.showSnackbar(
                    resources.getString(R.string.location_denied_permanently),
                    actionLabel = resources.getString(R.string.action_settings),
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) ExternalActions.openAppSettings(context)
            } else {
                snackbar.showSnackbar(resources.getString(R.string.location_denied))
            }
        }
    }
    val linkWaits by appVm.linkWaits.collectAsStateWithLifecycle()
    OneShotMessageEffect(linkWaits.takeIf { it }, onConsumed = appVm::onLinkWaitsShown) {
        snackbar.showSnackbar(resources.getString(R.string.link_waits_for_navigation))
    }
    OneShotMessageEffect(routeState.message, onConsumed = vms.route::onMessageShown) { message ->
        if (message == RouteMessage.MyLocationUnknown) snackbar.showSnackbar(resources.getString(R.string.route_my_location_unknown))
    }
    OneShotMessageEffect(navState.message, onConsumed = vms.navigation::onMessageShown) { message ->
        when (message) {
            NavMessage.Rerouted -> snackbar.showSnackbar(resources.getString(R.string.nav_preview_rerouted))
            NavMessage.RoutedFromHere -> snackbar.showSnackbar(resources.getString(R.string.nav_routed_from_here))
            is NavMessage.RerouteFailed -> snackbar.showSnackbar(
                resources.getString(R.string.nav_preview_reroute_failed) + ": " + errorMessage(resources, message.error),
            )
            NavMessage.LocationPermissionRequired -> snackbar.showSnackbar(resources.getString(R.string.nav_permission_denied))
            NavMessage.PreciseLocationRequired -> showPreciseLocationRequired()
            NavMessage.LocationDisabled -> showLocationDisabled()
            NavMessage.ResumedAfterBackground -> snackbar.showSnackbar(resources.getString(R.string.nav_live_resumed))
            NavMessage.NoLocationFix -> snackbar.showSnackbar(resources.getString(R.string.nav_no_fix))
        }
    }
    OneShotMessageEffect(settingsState.message, onConsumed = vms.settings::onMessageShown) { message ->
        val text = when (message) {
            SettingsMessage.Cleared -> R.string.settings_cleared
            SettingsMessage.CacheCleared -> R.string.cache_cleared
            SettingsMessage.CacheFailed -> R.string.cache_failed
            SettingsMessage.EndpointsSaved -> R.string.providers_saved
            SettingsMessage.EndpointsInvalid -> R.string.providers_invalid
        }
        snackbar.showSnackbar(resources.getString(text))
    }
    LaunchedEffect(favoritesState.lastDeleted) {
        favoritesState.lastDeleted ?: return@LaunchedEffect
        val result = snackbar.showSnackbar(
            resources.getString(R.string.favorites_deleted),
            actionLabel = resources.getString(R.string.action_undo),
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) vms.favorites.undoDelete() else vms.favorites.onUndoWindowClosed()
    }
    LaunchedEffect(Unit) {
        vms.search.eventFlow.collect { event ->
            when (event) {
                is SearchEvent.ShowCoordinates -> if (searchPurpose is SearchPurpose.PickPoint) {
                    applyPick(Waypoint(event.point, event.label))
                } else {
                    searchPurpose = null
                    vms.map.showPoint(event.point)
                }
            }
        }
    }

    // --- Deep links ----------------------------------------------------------------------------------
    LaunchedEffect(pendingLink, mapState.initialCamera) {
        val link = pendingLink ?: return@LaunchedEffect
        if (mapState.initialCamera == null) return@LaunchedEffect
        appVm.onDeepLinkHandled()
        if (link !is DeepLink.Invalid) {
            // The link replaces whatever was open (a stale search screen or page would hide the linked place/route).
            searchPurpose = null
            pickTarget = null
            pickViaIndex = null
            fullPage = null
            layersOpen = false
        }
        when (link) {
            is DeepLink.ShowPlace -> {
                tab = MainTab.MAP
                vms.map.showPoint(link.point, link.name, link.zoom)
            }
            is DeepLink.Route -> {
                fun LabeledPoint.toWaypoint() = Waypoint(point, label ?: CoordinateFormatter.decimal(point, 4))
                vms.route.openLink(
                    origin = link.from?.toWaypoint() ?: mapState.currentLocation?.let { MyLocationPoint.waypoint(it.point, myLocationLabel) },
                    via = link.via.map { it.toWaypoint() },
                    destination = link.to.toWaypoint(),
                    mode = link.mode,
                )
                tab = MainTab.ROUTE
            }
            is DeepLink.Search -> {
                tab = MainTab.MAP
                searchPurpose = SearchPurpose.Explore
                val near = link.near
                if (near != null) {
                    vms.map.moveCamera(CameraAction.MoveTo(near, SEARCH_NEAR_ZOOM))
                    vms.search.runQuery(link.query, PlaceSearchUseCase.nearbyArea(near), mapState.distanceReference)
                } else {
                    // A link that starts RusMap arrives before the map reports its area: the search waits for it.
                    vms.search.runQueryWhenReady(link.query, { vms.map.searchArea() }) { vms.map.state.value.distanceReference }
                }
            }
            // onDeepLinkHandled() restarts this effect: the snackbar must outlive it.
            is DeepLink.Invalid -> scope.launch { snackbar.showSnackbar(resources.getString(R.string.error_deep_link, link.reason)) }
        }
    }

    // Frame each newly computed or selected route (also routes reopened from history).
    val routeKey = routeState.selectedRoute?.id ?: (routeState.result as? RouteResult.SavedOffline)?.entry?.id?.let { "saved-$it" }
    LaunchedEffect(routeKey) {
        // During guidance the navigation camera owns the map: a rotation re-runs this effect, and the fit of the whole
        // route replaced the guidance view until the next different fix.
        if (routeKey == null || navState.active) return@LaunchedEffect
        routeBounds(routeState)?.let { vms.map.moveCamera(CameraAction.FitBounds(it, maxZoom = 17.0)) }
    }

    // Rank optional autocomplete suggestions around the visible map (only sent, rounded, to a configured service).
    LaunchedEffect(searchPurpose) {
        if (searchPurpose != null) vms.search.setNear(mapState.camera.target)
    }

    LaunchedEffect(tab, transitState.availability) {
        if (tab == MainTab.TRANSIT) vms.transit.refresh(mapState.camera.target)
    }

    // --- Back handling for map-level modes ------------------------------------------------------------
    val mapModeActive = tab == MainTab.MAP &&
        (mapState.measure != null || mapState.pickingOnMap || mapState.sheet != null || mapState.results != null || mapState.signalInfo != null)
    BackHandler(enabled = searchPurpose == null && fullPage == null && !navState.active && mapModeActive) {
        when {
            mapState.measure != null -> vms.map.stopMeasure()
            mapState.pickingOnMap -> vms.map.cancelPickOnMap()
            mapState.signalInfo != null -> vms.map.closeSignalInfo()
            mapState.sheet != null -> vms.map.closeSheet()
            mapState.results != null -> vms.map.clearResults()
        }
    }
    BackHandler(
        enabled = searchPurpose == null && fullPage == null && !navState.active &&
            (tab == MainTab.ROUTE || tab == MainTab.TRANSIT || tab == MainTab.FAVORITES || (tab == MainTab.MORE && morePage == MorePage.ROOT)),
    ) {
        if (tab == MainTab.ROUTE && mapState.pickingOnMap) vms.map.cancelPickOnMap() else tab = MainTab.MAP
    }

    val paneLayout = rememberPaneLayout()
    val paneContent = AdaptivePolicy.paneContent(paneLayout, tab, searchPurpose != null, navState.active, fullPage != null)
    val twoPane = paneContent != null
    // Full-screen modes hide the navigation bar/rail; on wide screens search stays in the pane next to the rail.
    val layoutType = if (navState.active || fullPage != null || (searchPurpose != null && !twoPane)) {
        NavigationSuiteType.None
    } else {
        NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfoV2())
    }
    val colors = MaterialTheme.colorScheme
    // 3D buildings the app adds to a style without its own take the RusMap palette's colour when the map uses it.
    val palette = MapStyles.palette(settings.mapStyle, dark)
    val overlayColors = remember(colors, palette) {
        OverlayColors(
            route = colors.primary.toArgb(),
            routeCasing = colors.surface.toArgb(),
            alternative = colors.outline.toArgb(),
            pin = colors.primary.toArgb(),
            selectedPin = 0xFFC62828.toInt(),
            measure = colors.tertiary.toArgb(),
            simulated = 0xFFEF6C00.toInt(),
            building = palette?.buildingExtrusion?.toColorInt() ?: colors.surfaceVariant.toArgb(),
            searchArea = colors.primary.toArgb(),
        )
    }

    NavigationSuiteScaffold(
        layoutType = layoutType,
        navigationSuiteItems = {
            MainTab.entries.forEach { item ->
                item(
                    selected = item == tab,
                    onClick = {
                        // Wide screens keep the tabs next to the search in the pane, where the search covered every
                        // tab's content: choosing a tab leaves it, like its back arrow (phones hide the tabs while
                        // searching).
                        if (searchPurpose != null) {
                            searchPurpose = null
                            pickTarget = null
                            pickViaIndex = null
                        }
                        // The same for «Выбрать на карте»: left running, the map ignored taps, and the map tab showed
                        // neither its search bar nor the pick panel to cancel it.
                        if (mapState.pickingOnMap) {
                            vms.map.cancelPickOnMap()
                            pickTarget = null
                            pickViaIndex = null
                        }
                        tab = item
                        if (item == MainTab.MORE) morePage = MorePage.ROOT
                    },
                    icon = {
                        Icon(
                            when (item) {
                                MainTab.MAP -> Icons.Filled.Map
                                MainTab.ROUTE -> Icons.Filled.Directions
                                MainTab.TRANSIT -> Icons.Filled.DirectionsBus
                                MainTab.FAVORITES -> Icons.Filled.Star
                                MainTab.MORE -> Icons.Filled.MoreHoriz
                            },
                            contentDescription = null,
                        )
                    },
                    label = {
                        OneLineLabel(
                            stringResource(
                                when (item) {
                                    MainTab.MAP -> R.string.nav_map
                                    MainTab.ROUTE -> R.string.nav_route
                                    MainTab.TRANSIT -> R.string.nav_transit
                                    MainTab.FAVORITES -> R.string.nav_favorites
                                    MainTab.MORE -> R.string.nav_more
                                },
                            ),
                        )
                    },
                )
            }
        },
    ) {
        val signalLayerActions = remember(vms) {
            object : SignalLayerActions {
                override fun enable() = vms.signals.setEnabled(true)
                override fun retry() = vms.signals.retryStatic()
                override fun openSettings() {
                    tab = MainTab.MORE
                    morePage = MorePage.SIGNALS
                }
            }
        }
        val mapPlaceActions = placeActions(
            context = context,
            resources = resources,
            vms = vms,
            unnamed = unnamed,
            onRouteTo = ::routeTo,
            onRouteFrom = ::routeFrom,
            onSave = { favoriteEditorOpen = true },
            onPanorama = { fullPage = FullPage.PanoramaAt(it.location) },
            shortcutLabel = { resources.getString(shortcutLabelRes(it)) },
        )
        val openLicenses = {
            tab = MainTab.MORE
            morePage = MorePage.LICENSES
        }
        val pickRoutePoint: (PickTarget, Int?) -> Unit = { target, index ->
            pickTarget = target
            pickViaIndex = index
            vms.search.reset()
            searchPurpose = SearchPurpose.PickPoint(target)
        }
        val confirmPick = {
            val point = vms.map.finishPickOnMap()
            applyPick(Waypoint(point, unnamed + " · " + CoordinateFormatter.decimal(point, 4)))
        }
        val fitRoute: () -> Unit = { routeBounds(routeState)?.let { vms.map.moveCamera(CameraAction.FitBounds(it, maxZoom = 17.0)) } }
        val startPreview: (Route) -> Unit = { route -> routeState.destination?.let { vms.navigation.startSimulation(route, it, routeState.via) } }
        val shareRoute = {
            val destination = routeState.destination
            if (destination != null) {
                val route = routeState.selectedRoute
                ExternalActions.share(
                    context,
                    ShareTextBuilder.route(
                        from = routeState.origin?.let { LabeledPoint(it.point, it.label) },
                        to = LabeledPoint(destination.point, destination.label),
                        via = routeState.via.map { LabeledPoint(it.point, it.label) },
                        mode = routeState.mode,
                        distanceMeters = route?.distanceMeters,
                        durationSeconds = route?.durationSeconds,
                        units = settings.unitSystem,
                    ),
                    resources.getString(R.string.route_share_title),
                )
            }
        }
        val enableDemo = { confirmDemo = true }
        val searchOverlay: @Composable () -> Unit = {
            searchPurpose?.let { purpose ->
                SearchOverlay(
                    purpose = purpose,
                    state = searchState,
                    reference = mapState.distanceReference,
                    referenceUncertaintyMeters = mapState.distanceUncertaintyMeters,
                    units = settings.unitSystem,
                    onQueryChange = vms.search::onQueryChange,
                    onDeleteHistory = vms.search::deleteHistoryEntry,
                    onClearHistory = vms.search::clearHistory,
                    actions = searchActions(
                        purpose = purpose,
                        vms = vms,
                        mapState = mapState,
                        unnamed = unnamed,
                        myLocationLabel = myLocationLabel,
                        closeOverlay = {
                            searchPurpose = null
                            pickTarget = null
                            pickViaIndex = null
                        },
                        applyPick = ::applyPick,
                        requestLocation = { showLocationRationale = true },
                        startPickOnMap = {
                            searchPurpose = null
                            vms.map.startPickOnMap()
                            tab = MainTab.ROUTE
                        },
                        onLocationUnknown = { scope.launch { snackbar.showSnackbar(resources.getString(R.string.route_my_location_unknown)) } },
                    ),
                )
            }
        }
        val transitScreen: @Composable () -> Unit = {
            TransitScreen(
                state = transitState,
                units = settings.unitSystem,
                nowMillis = container.wallClock.nowMillis(),
                onRefresh = { vms.transit.refresh(mapState.camera.target) },
                onEnableDemo = vms.transit::enableDemoMode,
            )
        }
        val favoritesScreen: @Composable () -> Unit = {
            FavoritesScreen(
                state = favoritesState,
                vm = vms.favorites,
                actions = object : FavoritesActions {
                    override fun showOnMap(favorite: FavoritePlace) = showOnMap(favorite.toPlace())
                    override fun routeTo(favorite: FavoritePlace) = routeTo(favorite.toPlace())
                    override fun showShortcut(shortcut: Shortcut) =
                        showOnMap(shortcut.toPlace(resources.getString(shortcutLabelRes(shortcut.kind))))
                    override fun routeToShortcut(shortcut: Shortcut) =
                        routeTo(shortcut.toPlace(resources.getString(shortcutLabelRes(shortcut.kind))))
                },
            )
        }

        Box(Modifier.fillMaxSize()) {
            AdaptiveMapFrame(
                pane = paneContent?.let { content ->
                    {
                        when (content) {
                            PaneContent.MAP_PANEL -> MapPane(
                                state = mapState,
                                vm = vms.map,
                                onSearch = { searchPurpose = SearchPurpose.Explore },
                                placeActions = mapPlaceActions,
                            )
                            PaneContent.SEARCH -> searchOverlay()
                            PaneContent.ROUTE_PLANNER -> RoutePane(
                                mapState = mapState,
                                routeState = routeState,
                                units = settings.unitSystem,
                                routeVm = vms.route,
                                onPick = pickRoutePoint,
                                onFitRoute = fitRoute,
                                onStartNavigation = ::startLiveNavigation,
                                onStartPreview = startPreview,
                                onShare = shareRoute,
                                onEnableDemo = enableDemo,
                            )
                            PaneContent.TRANSIT -> Box(Modifier.statusBarsPadding()) { transitScreen() }
                            PaneContent.FAVORITES -> Box(Modifier.statusBarsPadding()) { favoritesScreen() }
                        }
                    }
                },
                paneTitle = paneTitle(paneContent),
                map = {
                    MapLayer(
                        mapState = mapState,
                        routeState = routeState,
                        navState = navState,
                        colors = overlayColors,
                        fitPadding = when {
                            twoPane -> PaddingValues(start = 48.dp, top = 96.dp, end = 72.dp, bottom = 96.dp)
                            tab == MainTab.ROUTE -> routeObscured?.let { (top, bottom) ->
                                PaddingValues(start = 48.dp, top = top + FIT_MARGIN, end = 72.dp, bottom = bottom + FIT_MARGIN)
                            } ?: PaddingValues(start = 48.dp, top = 300.dp, end = 72.dp, bottom = 360.dp)
                            else -> mapObscured?.let { (top, bottom) ->
                                PaddingValues(start = 48.dp, top = top + FIT_MARGIN, end = 72.dp, bottom = bottom + FIT_MARGIN)
                            } ?: PaddingValues(start = 48.dp, top = 180.dp, end = 72.dp, bottom = 340.dp)
                        },
                        vm = vms.map,
                        signals = signalsState.markers.takeIf { signalsState.enabled }.orEmpty(),
                        staticSignals = signalsState.staticSignals.takeIf { signalsState.enabled }.orEmpty(),
                    )
                    when {
                        navState.active -> NavigationLayer(navState, settings.unitSystem, vms.navigation) {
                            ExternalActions.openLocationSettings(context)
                        }
                        tab == MainTab.ROUTE -> RouteTabOverlay(
                            mapState = mapState,
                            routeState = routeState,
                            units = settings.unitSystem,
                            mapVm = vms.map,
                            routeVm = vms.route,
                            onPick = pickRoutePoint,
                            onFitRoute = fitRoute,
                            onConfirmPick = confirmPick,
                            onStartNavigation = ::startLiveNavigation,
                            onStartPreview = startPreview,
                            onShare = shareRoute,
                            onEnableDemo = enableDemo,
                            onOpenLicenses = openLicenses,
                            panelsInPane = twoPane,
                            onObscuredChange = { top, bottom -> routeObscured = top to bottom },
                        )
                        tab == MainTab.MAP || twoPane -> MapTabOverlay(
                            state = mapState,
                            vm = vms.map,
                            onSearch = { searchPurpose = SearchPurpose.Explore },
                            onLayers = { layersOpen = true },
                            onOpenLicenses = openLicenses,
                            placeActions = mapPlaceActions,
                            panelsInPane = twoPane,
                            onObscuredChange = { top, bottom -> mapObscured = top to bottom },
                            signalStatus = signalsState.staticStatus,
                            signalActions = signalLayerActions,
                        )
                    }
                },
            )

            // Where live countdowns come from (and, in a debug build, that they are test data): only while any are shown.
            if (signalsState.enabled && signalsState.markers.isNotEmpty() && fullPage == null && searchPurpose == null &&
                (tab == MainTab.MAP || navState.active)
            ) {
                FloatingLabel(
                    stringResource(if (signalsState.status == SignalSourceStatus.DebugFake) R.string.signals_debug_badge else R.string.signals_attribution),
                    if (navState.active) {
                        Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 12.dp, bottom = 232.dp)
                    } else {
                        Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 124.dp)
                    },
                )
            }

            if (!twoPane && !navState.active && (tab == MainTab.TRANSIT || tab == MainTab.FAVORITES || tab == MainTab.MORE)) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) {
                        when (tab) {
                            MainTab.TRANSIT -> transitScreen()
                            MainTab.FAVORITES -> favoritesScreen()
                            MainTab.MORE -> when (morePage) {
                                MorePage.ROOT -> MoreRoot(settingsState, vms.settings) { morePage = it }
                                MorePage.HISTORY -> MorePageScaffold(stringResource(R.string.history_title), { morePage = MorePage.ROOT }) {
                                    HistoryScreen(
                                        state = historyState,
                                        units = settings.unitSystem,
                                        vm = vms.history,
                                        onOpenSearch = { entry ->
                                            val place = entry.place
                                            if (place != null) {
                                                showOnMap(place.toPlace())
                                            } else {
                                                tab = MainTab.MAP
                                                searchPurpose = SearchPurpose.Explore
                                                vms.search.runQuery(entry.query, mapState.visibleArea, mapState.distanceReference)
                                            }
                                        },
                                        onOpenRoute = { entry ->
                                            vms.route.openFromHistory(entry)
                                            tab = MainTab.ROUTE
                                        },
                                    )
                                }
                                MorePage.PROVIDERS -> ProvidersPage(settingsState, vms.settings, container.userAgent) { morePage = MorePage.ROOT }
                                MorePage.PRIVACY -> PrivacyPage(vms.settings) { morePage = MorePage.ROOT }
                                MorePage.LICENSES -> LicensesPage { morePage = MorePage.ROOT }
                                MorePage.TRANSFER -> TransferPage(transferState, vms.transfer) { morePage = MorePage.ROOT }
                                MorePage.CACHE -> CachePage(settingsState, vms.settings) { morePage = MorePage.ROOT }
                                MorePage.OFFLINE -> OfflineMapsPage(offlineMapsState, vms.offlineMaps) { morePage = MorePage.ROOT }
                                MorePage.SIGNALS -> TrafficSignalsPage(
                                    state = signalsState,
                                    keyStore = container.signalKeyStore,
                                    dailyLimit = settings.signalDailyLimit,
                                    onDailyLimit = vms.settings::setSignalDailyLimit,
                                    onEnabled = vms.signals::setEnabled,
                                    onRetryStatic = vms.signals::retryStatic,
                                ) { morePage = MorePage.ROOT }
                            }
                            else -> Unit
                        }
                    }
                }
            }

            // Phones: search covers the screen; on wide screens it lives in the side pane.
            if (!twoPane) searchOverlay()

            fullPage?.let { page ->
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.systemBarsPadding()) {
                        when (page) {
                            is FullPage.PanoramaAt -> {
                                val providers by container.providerRegistry.providers.collectAsStateWithLifecycle()
                                val panorama by produceState<Panorama?>(null, providers, page) {
                                    value = (providers.panorama.nearest(page.point, 50) as? Outcome.Success)?.value
                                }
                                PanoramaScreen(providers.panorama.availability, panorama, onEnableDemo = { confirmDemo = true }) { fullPage = null }
                            }
                            FullPage.Indoor -> {
                                val providers by container.providerRegistry.providers.collectAsStateWithLifecycle()
                                val buildings by produceState(emptyList<IndoorBuilding>(), providers) {
                                    value = (providers.indoor.buildings() as? Outcome.Success)?.value.orEmpty()
                                }
                                IndoorScreen(providers.indoor.availability, buildings, onEnableDemo = { confirmDemo = true }) { fullPage = null }
                            }
                        }
                    }
                }
            }
            if (navState.resuming) {
                FloatingLabel(
                    stringResource(R.string.nav_resuming),
                    Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 72.dp),
                )
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
        }
    }

    if (layersOpen) {
        LayersLayer(
            settings = settings,
            trafficOn = mapState.trafficLayer,
            hasRoute = routeState.selectedRoute != null,
            vms = vms,
            onDismiss = { layersOpen = false },
            onPanorama = {
                layersOpen = false
                fullPage = FullPage.PanoramaAt(mapState.camera.target)
            },
            onIndoor = {
                layersOpen = false
                fullPage = FullPage.Indoor
            },
            onTransit = {
                layersOpen = false
                tab = MainTab.TRANSIT
            },
            onTrafficSignals = {
                layersOpen = false
                tab = MainTab.MORE
                morePage = MorePage.SIGNALS
            },
            signalStatus = signalsState.status,
        )
    }

    if (favoriteEditorOpen) {
        val sheet = mapState.sheet
        if (sheet == null) {
            favoriteEditorOpen = false
        } else {
            FavoriteEditorDialog(
                isNew = sheet.favorite == null,
                initialTitle = sheet.favorite?.title ?: sheet.place.title(unnamed),
                initialNote = sheet.favorite?.note.orEmpty(),
                initialGroupId = sheet.favorite?.groupId,
                groups = favoritesState.groups,
                onDismiss = { favoriteEditorOpen = false },
                onSave = { title, note, groupId ->
                    vms.map.saveFavorite(title, note, groupId)
                    favoriteEditorOpen = false
                },
            )
        }
    }

    if (showLocationRationale) {
        AlertDialog(
            onDismissRequest = { showLocationRationale = false },
            title = { Text(stringResource(R.string.location_rationale_title)) },
            text = { Text(stringResource(R.string.location_rationale_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showLocationRationale = false
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }) { Text(stringResource(R.string.location_rationale_allow)) }
            },
            dismissButton = {
                TextButton(onClick = { showLocationRationale = false }) { Text(stringResource(R.string.location_rationale_not_now)) }
            },
        )
    }

    if (showNavigationRationale) {
        AlertDialog(
            onDismissRequest = {
                showNavigationRationale = false
                pendingNavigationRouteId = null
                pendingNavigationResume = false
            },
            title = { Text(stringResource(R.string.nav_permission_title)) },
            text = { Text(stringResource(R.string.nav_permission_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showNavigationRationale = false
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }) { Text(stringResource(R.string.location_rationale_allow)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showNavigationRationale = false
                    pendingNavigationRouteId = null
                    pendingNavigationResume = false
                }) { Text(stringResource(R.string.location_rationale_not_now)) }
            },
        )
    }

    val interrupted = navState.interrupted
    if (interrupted != null && !navState.active && !navState.resuming) {
        InterruptedNavigationDialog(
            session = interrupted,
            snackbar = snackbar,
            // Waits for the rationale and the permission request of «Продолжить», and for a message about continuing.
            hidden = showNavigationRationale || pendingNavigationResume || navState.message != null,
            onResume = ::resumeInterruptedNavigation,
            onDismiss = vms.navigation::dismissInterrupted,
        )
    }

    if (confirmDemo) {
        ConfirmDialog(
            title = stringResource(R.string.demo_enable_confirm_title),
            text = stringResource(R.string.demo_enable_confirm_text),
            confirmLabel = stringResource(R.string.demo_enable),
            onConfirm = { vms.settings.setDemoMode(true) },
            onDismiss = { confirmDemo = false },
        )
    }
}

@Composable
private fun paneTitle(content: PaneContent?): String = stringResource(
    when (content) {
        PaneContent.MAP_PANEL, null -> R.string.pane_map_title
        PaneContent.SEARCH -> R.string.search_field_label
        PaneContent.ROUTE_PLANNER -> R.string.nav_route
        PaneContent.TRANSIT -> R.string.nav_transit
        PaneContent.FAVORITES -> R.string.nav_favorites
    },
)

private fun routeBounds(state: RouteUiState): BoundingBox? {
    val geometry = state.selectedRoute?.geometry ?: (state.result as? RouteResult.SavedOffline)?.geometry()
    // With the chosen points: one far from roads lies beyond the end of its route (RouteUiState.farEndMeters).
    val chosen = listOfNotNull(state.origin?.point) + state.via.map { it.point } + listOfNotNull(state.destination?.point)
    return geometry?.let { BoundingBox.around(it + chosen) }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
