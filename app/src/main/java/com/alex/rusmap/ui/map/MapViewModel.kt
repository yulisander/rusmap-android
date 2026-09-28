package com.alex.rusmap.ui.map

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.alex.rusmap.core.data.offline.OfflineStyles
import com.alex.rusmap.core.data.style.BoundaryColors
import com.alex.rusmap.core.data.style.MapPalette
import com.alex.rusmap.core.data.style.MapStyles
import com.alex.rusmap.core.data.style.OfflineFallbackStyle
import com.alex.rusmap.core.data.style.StyleFacts
import com.alex.rusmap.core.data.style.StyleLoad
import com.alex.rusmap.core.data.style.StylePainter
import com.alex.rusmap.core.data.style.StyleSource
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.error.Outcome
import com.alex.rusmap.core.domain.geo.GeoMath
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.BoundingBox
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.FavoritePlace
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LabelLanguage
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.MapStyleChoice
import com.alex.rusmap.core.domain.model.Place
import com.alex.rusmap.core.domain.model.PlaceNames
import com.alex.rusmap.core.domain.model.PlaceSnapshot
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.Shortcut
import com.alex.rusmap.core.domain.model.ShortcutKind
import com.alex.rusmap.core.domain.offline.OfflineMapUse
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.repository.FavoritesRepository
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.repository.ShortcutsRepository
import com.alex.rusmap.core.domain.signal.StaticSignalPolicy
import com.alex.rusmap.core.domain.usecase.NearbySearchUseCase
import com.alex.rusmap.core.domain.usecase.PlaceSearchUseCase
import com.alex.rusmap.core.domain.util.MonotonicClock
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.data.location.LocationSource
import com.alex.rusmap.data.offline.OfflineMapSource
import com.alex.rusmap.data.providers.ProviderSource
import com.alex.rusmap.ui.common.toPlace
import kotlin.math.cos
import kotlin.math.log2
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One-shot requests from the map view model to the UI. */
sealed interface MapEvent {
    data object RequestLocationPermission : MapEvent
}

/**
 * State holder for the map screen: style (with honest offline fallback), camera, location/follow modes,
 * the place card (incl. reverse geocoding of dropped pins), category/search results, favourites markers,
 * the measuring tool and point picking for the route planner.
 *
 * The open place card survives process death as a bounded snapshot in [savedState] (id, title, position, address — what
 * a search history entry keeps); a dropped pin keeps only its point and is looked up again.
 */
@OptIn(FlowPreview::class)
class MapViewModel(
    private val settingsRepository: SettingsRepository,
    private val favoritesRepository: FavoritesRepository,
    private val shortcutsRepository: ShortcutsRepository,
    private val providerSource: ProviderSource,
    private val styleSource: StyleSource,
    private val locationSource: LocationSource,
    connectivity: Flow<Boolean>,
    private val offlineMaps: OfflineMapSource,
    private val savedState: SavedStateHandle,
    /**
     * Must share its time base with [LocationFix.elapsedRealtimeMillis] (Android: `SystemClock.elapsedRealtime`). No default:
     * [MonotonicClock.SYSTEM] stops during deep sleep and would misjudge the age of every fix.
     */
    private val elapsedRealtimeClock: MonotonicClock,
    private val wallClock: WallClock,
) : ViewModel() {

    private val _state = MutableStateFlow(MapUiState(hasLocationPermission = locationSource.hasPermission()))
    val state: StateFlow<MapUiState> = _state.asStateFlow()

    private val events = Channel<MapEvent>(Channel.BUFFERED)
    val eventFlow: Flow<MapEvent> = events.receiveAsFlow()

    private val darkTheme = MutableStateFlow<Boolean?>(null)
    private val styleRetry = MutableStateFlow(0)
    private val cameraToSave = MutableSharedFlow<CameraPosition>(extraBufferCapacity = 1)
    private var commandId = 0L
    private var reverseJob: Job? = null
    private var resultsJob: Job? = null
    private var locationJob: Job? = null
    private var currentLocationExpiry: Job? = null

    /** «Моё местоположение» was asked for before any fix was known: the next fix answers that request. */
    private var locateAwaitingFix = false

    /** Guidance or its preview drives the camera (tilted, heading-up): that camera is not kept for the next start. */
    private var navigationCamera = false

    /**
     * A [CameraAction.ResetView] was asked for and the map has not settled since. Moves asked for meanwhile end flat and
     * north-up too: each starts from the map's current camera, so a link that opened as guidance ended replaced the
     * reset and kept the tilted, heading-up navigation view. The next idle ends it, whatever the camera then is (a
     * gesture that cut the reset short is the user's own tilt, kept by later moves).
     */
    private var resetPending = false

    /** Where the last search that found something looked, per category (see [onCategorySelected]). */
    private val lastCategoryCenters = mutableMapOf<PoiCategory, GeoPoint>()

    private var foreground = false

    private data class StyleRequest(
        val choice: MapStyleChoice,
        val language: LabelLanguage,
        val baseUrl: String,
        val dark: Boolean,
        val retry: Int,
        val offline: OfflineUsage?,
        /** The RusMap colours ([MapStyles.palette]); null keeps the colours of a provider style chosen by name. */
        val palette: MapPalette?,
        /** Country and regional borders ([MapStyles.borders]): RusMap's in every style. */
        val borders: BoundaryColors,
    )

    /** An imported package that currently replaces the online basemap, with its file path. */
    private data class OfflineUsage(val pkg: OfflinePackage, val path: String)

    init {
        viewModelScope.launch {
            val camera = settingsRepository.lastCamera() ?: CameraPosition.DEFAULT
            _state.update { it.copy(initialCamera = camera, camera = camera) }
        }
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _state.update { s ->
                    s.copy(settings = settings, trafficLayer = s.trafficLayer && settings.demoMode)
                }
            }
        }
        viewModelScope.launch {
            // A package is used always, or only while offline, depending on the user's choice.
            val offlineUsage = combine(offlineMaps.state, _state.map { it.online }.distinctUntilChanged()) { maps, online ->
                maps.active?.takeIf { maps.use == OfflineMapUse.ALWAYS || !online }?.let { OfflineUsage(it, offlineMaps.fileOf(it).absolutePath) }
            }.distinctUntilChanged()
            combine(
                settingsRepository.settings,
                darkTheme,
                providerSource.providers.map { it.styleBaseUrl }.distinctUntilChanged(),
                styleRetry,
                offlineUsage,
            ) { settings, dark, base, retry, offline ->
                dark?.let {
                    StyleRequest(
                        MapStyles.resolve(settings.mapStyle, it), settings.labelLanguage, base, it, retry, offline,
                        MapStyles.palette(settings.mapStyle, it), MapStyles.borders(settings.mapStyle, it),
                    )
                }
            }.distinctUntilChanged().collectLatest { request -> request?.let { loadStyle(it) } }
        }
        viewModelScope.launch {
            connectivity.collect { online ->
                val wasOffline = !_state.value.online
                _state.update { it.copy(online = online) }
                // Back online: a basemap that could not be loaded, or only an old copy of its style, is loaded again.
                val degraded = _state.value.style.let { it is StyleState.Fallback || (it is StyleState.Ready && it.origin == DataOrigin.CACHED) }
                if (online && wasOffline && degraded) styleRetry.update { it + 1 }
            }
        }
        viewModelScope.launch {
            combine(favoritesRepository.observeFavorites(), favoritesRepository.observeGroups()) { favorites, groups ->
                val colors = groups.associate { it.id to it.color.argb }
                favorites.map { FavoriteMarker(it.id, it.title, it.location, colors[it.groupId] ?: DEFAULT_MARKER_COLOR) }
            }.collect { markers -> _state.update { it.copy(favoriteMarkers = markers) } }
        }
        viewModelScope.launch {
            cameraToSave.debounce(CAMERA_SAVE_DEBOUNCE_MS).collect { settingsRepository.saveCamera(it) }
        }
        restoreCard()
        viewModelScope.launch {
            _state.map { it.sheet }.distinctUntilChanged().collect(::saveCard)
        }
    }

    // --- Style ---------------------------------------------------------------------------------

    fun setDarkTheme(dark: Boolean) {
        darkTheme.value = dark
    }

    private suspend fun loadStyle(request: StyleRequest) {
        _state.update { it.copy(style = StyleState.Loading) }
        val url = MapStyles.styleUrl(request.baseUrl, request.choice)
        val offline = request.offline
        val style = if (offline != null) {
            packageStyle(offline, url, request)
        } else {
            when (val loaded = styleSource.load(url, request.language, request.palette, request.borders)) {
                is StyleLoad.Remote -> StyleState.Ready(loaded.json, loaded.facts, loaded.origin)
                is StyleLoad.Unavailable -> StyleState.Fallback(OfflineFallbackStyle.json(request.dark), loaded.error)
            }
        }
        _state.update { it.copy(style = style) }
    }

    /**
     * Raster packages get a plain raster style. OpenMapTiles vector packages reuse the regular localised style (from the
     * network or its cache) with the tile source pointed at the file; without it a minimal built-in style is used.
     */
    private suspend fun packageStyle(offline: OfflineUsage, url: String, request: StyleRequest): StyleState {
        val pkg = offline.pkg
        if (!pkg.format.vector) return StyleState.Package(OfflineStyles.raster(pkg, offline.path, request.dark), null, pkg)
        val regular = styleSource.load(url, request.language, request.palette, request.borders) as? StyleLoad.Remote
        if (regular != null) {
            val patched = regular.facts.openMapTilesSourceId?.let { OfflineStyles.vectorFromStyle(regular.json, it, offline.path) }
            if (patched != null) return StyleState.Package(patched, regular.facts, pkg)
        }
        val facts = StyleFacts(hasExtrusionLayer = false, openMapTilesSourceId = OfflineStyles.SOURCE_ID, firstSymbolLayerId = null)
        val minimal = OfflineStyles.vectorMinimal(pkg, offline.path, request.dark)
        return StyleState.Package(request.palette?.let { StylePainter.paint(minimal, it) } ?: StylePainter.borders(minimal, request.borders), facts, pkg)
    }

    fun retryStyle() = styleRetry.update { it + 1 }

    /** The renderer could not use the style (e.g. corrupt answer): degrade to the offline grid. */
    fun onMapLoadFailed() {
        val dark = darkTheme.value ?: false
        _state.update { it.copy(style = StyleState.Fallback(OfflineFallbackStyle.json(dark), AppError.Parse)) }
    }

    fun setMapStyle(choice: MapStyleChoice) = updateSettings { it.copy(mapStyle = choice) }
    fun setLabelLanguage(language: LabelLanguage) = updateSettings { it.copy(labelLanguage = language) }
    fun setBuildings3d(enabled: Boolean) = updateSettings { it.copy(buildings3d = enabled) }
    fun setShowCenterCoordinates(enabled: Boolean) = updateSettings { it.copy(showCenterCoordinates = enabled) }

    fun setTrafficLayer(enabled: Boolean) {
        _state.update { it.copy(trafficLayer = enabled && it.settings.demoMode) }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }

    // --- Camera ----------------------------------------------------------------------------------

    fun onCameraMoved(camera: CameraPosition, metersPerPixel: Double?) {
        _state.update { it.copy(camera = camera, metersPerPixel = metersPerPixel) }
    }

    fun onCameraIdle(camera: CameraPosition, visibleArea: BoundingBox?, metersPerPixel: Double?) {
        _state.update { it.copy(camera = camera, visibleArea = visibleArea, metersPerPixel = metersPerPixel) }
        if (!navigationCamera) cameraToSave.tryEmit(camera)
        resetPending = false
    }

    /**
     * While guidance runs, its tilted camera is not saved: if guidance ends with the process (a kill, a crash), the next
     * start opens with the map as it was before, not tilted — a tilted camera also made route fits on small phones miss
     * both ends of the route.
     */
    fun setNavigationActive(active: Boolean) {
        navigationCamera = active
    }

    /**
     * The area a search should look at: the visible part of the map, waiting up to [timeoutMillis] for the map to report
     * it (a link that starts RusMap arrives before the map is laid out), else the smallest nearby area around the camera.
     * Never the whole world: without an area, «аптека» in Seoul listed pharmacies in Yalta and Chuvashia.
     */
    suspend fun searchArea(timeoutMillis: Long = SEARCH_AREA_WAIT_MS): BoundingBox =
        _state.value.visibleArea
            ?: withTimeoutOrNull(timeoutMillis) { _state.map { it.visibleArea }.filterNotNull().first() }
            ?: PlaceSearchUseCase.nearbyArea(_state.value.camera.target)

    fun moveCamera(action: CameraAction) {
        commandId += 1
        if (action == CameraAction.ResetView) resetPending = true
        _state.update { it.copy(cameraCommand = CameraCommand(commandId, action, flat = resetPending)) }
    }

    /** The map host applied [id]; forget it so a re-created map does not replay it. */
    fun onCameraCommandApplied(id: Long) {
        _state.update { if (it.cameraCommand?.id == id) it.copy(cameraCommand = null) else it }
    }

    fun resetNorth() = moveCamera(CameraAction.ResetNorth)

    fun toggleTilt() = moveCamera(CameraAction.Tilt(if (_state.value.camera.tilt > 1.0) 0.0 else TILT_3D))

    // --- Location ---------------------------------------------------------------------------------

    fun onForeground() {
        foreground = true
        val granted = locationSource.hasPermission()
        _state.update { it.copy(hasLocationPermission = granted, followMode = if (granted) it.followMode else FollowMode.NONE) }
        if (granted) startLocationUpdates()
    }

    fun onBackground() {
        foreground = false
        locationJob?.cancel()
        locationJob = null
    }

    fun onMyLocationPressed() {
        if (!locationSource.hasPermission()) {
            events.trySend(MapEvent.RequestLocationPermission)
            return
        }
        if (!locationSource.isLocationEnabled()) {
            showMessage(MapMessage.LocationDisabled)
            return
        }
        startLocationUpdates()
        val next = when (_state.value.followMode) {
            FollowMode.NONE -> FollowMode.FOLLOW
            FollowMode.FOLLOW -> FollowMode.FOLLOW_COMPASS
            FollowMode.FOLLOW_COMPASS -> FollowMode.NONE
        }
        _state.update { it.copy(followMode = next, hasLocationPermission = true) }
        if (next == FollowMode.FOLLOW) {
            // The map follows the puck, which may show an old last-known fix: then it says so instead of passing it off
            // as the current position.
            val fix = _state.value.myLocation
            if (fix == null) {
                locateAwaitingFix = true
            } else {
                moveCamera(CameraAction.MoveTo(fix.point, locateZoom(_state.value.camera.zoom, fix)))
                if (_state.value.currentLocation == null) showMessage(MapMessage.LocationNotCurrent)
            }
        }
        if (next == FollowMode.NONE) locateAwaitingFix = false
        if (next == FollowMode.NONE) moveCamera(CameraAction.ResetNorth)
    }

    /** @param announce false when another flow (live navigation) reports the outcome itself. */
    fun onLocationPermissionResult(granted: Boolean, permanentlyDenied: Boolean, announce: Boolean = true) {
        _state.update { it.copy(hasLocationPermission = granted) }
        if (!granted) {
            if (announce) showMessage(MapMessage.LocationDenied(permanentlyDenied))
            return
        }
        if (!locationSource.isLocationEnabled()) {
            if (announce) showMessage(MapMessage.LocationDisabled)
            return
        }
        startLocationUpdates()
        // Granted for «Моё местоположение» (not for live navigation, which reports its own signal): the first fix answers it.
        locateAwaitingFix = announce && _state.value.myLocation == null
        _state.update { it.copy(followMode = FollowMode.FOLLOW) }
    }

    /** The user moved the map by hand: stop following. */
    fun onTrackingDismissed() {
        if (_state.value.followMode != FollowMode.NONE) _state.update { it.copy(followMode = FollowMode.NONE) }
    }

    private fun startLocationUpdates() {
        if (!foreground || locationJob?.isActive == true || !locationSource.hasPermission()) return
        locationJob = viewModelScope.launch {
            var first = true
            locationSource.updates().collect { fix ->
                onLocationFix(fix)
                if (first && _state.value.followMode == FollowMode.FOLLOW) {
                    moveCamera(CameraAction.MoveTo(fix.point, locateZoom(_state.value.camera.zoom, fix)))
                }
                // Only an explicit request gets the remark: coming back to the app while following restarts updates
                // with the last known fix, often a few minutes old, and a fresh one follows within seconds.
                if (locateAwaitingFix) {
                    locateAwaitingFix = false
                    if (_state.value.currentLocation == null && _state.value.followMode != FollowMode.NONE) {
                        showMessage(MapMessage.LocationNotCurrent)
                    }
                }
                first = false
            }
        }
    }

    /**
     * Every fix moves the puck; only a recent one is the current location, and only until it gets too old without a
     * newer one (no signal, app in the background). Field QA: right after launch a pin at the user's position said
     * «870 м от вас» and a route from «Моё местоположение» started where the user had been 26 minutes earlier.
     */
    private fun onLocationFix(fix: LocationFix) {
        // With approximate location only, Android delivers a fix every 10 minutes at most: that is as current as it gets.
        val maxAge = if (locationSource.hasPrecisePermission()) CURRENT_LOCATION_MAX_AGE_MS else APPROXIMATE_LOCATION_MAX_AGE_MS
        val age = fix.ageMillis(elapsedRealtimeClock.nowMillis(), wallClock.nowMillis())
        val current = fix.takeIf { age <= maxAge }
        _state.update { it.copy(myLocation = fix, currentLocation = current) }
        currentLocationExpiry?.cancel()
        currentLocationExpiry = current?.let {
            viewModelScope.launch {
                delay(maxAge - age + 1)
                _state.update { s -> if (s.currentLocation == fix) s.copy(currentLocation = null) else s }
            }
        }
    }

    // --- Place card -------------------------------------------------------------------------------

    fun selectPlace(place: Place, moveCamera: Boolean = true) {
        reverseJob?.cancel()
        _state.update { it.copy(sheet = PlaceSheet(place, isDroppedPin = false), measure = null, signalInfo = null) }
        if (moveCamera) moveCamera(CameraAction.MoveTo(place.location, maxOf(_state.value.camera.zoom, PLACE_ZOOM)))
        refreshFavoriteState(place)
    }

    fun showPoint(point: GeoPoint, name: String? = null, zoom: Double? = null) {
        if (name.isNullOrBlank()) {
            dropPin(point)
        } else {
            selectPlace(Place.droppedPin(point).copy(names = PlaceNames(local = name)), moveCamera = false)
        }
        moveCamera(CameraAction.MoveTo(point, zoom ?: maxOf(_state.value.camera.zoom, PLACE_ZOOM)))
    }

    fun onMapLongPress(point: GeoPoint) {
        if (_state.value.measure != null || _state.value.pickingOnMap) return
        dropPin(point)
    }

    private fun dropPin(point: GeoPoint) {
        reverseJob?.cancel()
        val pin = Place.droppedPin(point)
        _state.update { it.copy(sheet = PlaceSheet(pin, isDroppedPin = true, reverse = ReverseState.Loading), signalInfo = null) }
        reverseJob = viewModelScope.launch {
            val result = providerSource.current().geocoder.reverse(point)
            _state.update { s ->
                val sheet = s.sheet?.takeIf { it.place.id == pin.id } ?: return@update s
                val updated = when (result) {
                    is Outcome.Success -> {
                        val found = result.value
                        if (found == null) {
                            sheet.copy(reverse = ReverseState.NotFound)
                        } else {
                            sheet.copy(
                                place = pin.copy(
                                    names = found.names,
                                    address = found.address,
                                    typeLabel = found.typeLabel,
                                    contact = found.contact,
                                    openingHours = found.openingHours,
                                    osmRef = found.osmRef,
                                    providerId = found.providerId,
                                ),
                                reverse = ReverseState.Idle,
                                origin = result.origin,
                            )
                        }
                    }
                    is Outcome.Failure -> sheet.copy(reverse = ReverseState.Failed(result.error))
                }
                s.copy(sheet = updated)
            }
        }
        refreshFavoriteState(pin)
    }

    fun retryReverse() {
        val sheet = _state.value.sheet ?: return
        if (sheet.isDroppedPin) dropPin(sheet.place.location)
    }

    fun closeSheet() {
        reverseJob?.cancel()
        _state.update { it.copy(sheet = null) }
    }

    fun closeSignalInfo() = _state.update { it.copy(signalInfo = null) }

    /** A symbol that stands for several lights: the map comes closer until they are told apart. */
    fun zoomToSignals(tap: StaticSignalTap) {
        closeSignalInfo()
        moveCamera(CameraAction.MoveTo(tap.location, maxOf(_state.value.camera.zoom + 2.0, StaticSignalPolicy.CROSSING_MIN_ZOOM)))
    }

    /** Brings the map close enough for traffic lights ([StaticSignalPolicy.MIN_ZOOM]) around its centre. */
    fun zoomInForSignals() {
        val zoom = _state.value.camera.zoom
        moveCamera(CameraAction.MoveTo(_state.value.camera.target, if (zoom < StaticSignalPolicy.MIN_ZOOM) StaticSignalPolicy.MIN_ZOOM + 0.5 else zoom + 1.0))
    }

    /** Keeps the open card in the saved state: a bounded snapshot, or only the point of a dropped pin. */
    private fun saveCard(sheet: PlaceSheet?) {
        if (sheet == null) {
            CARD_KEYS.forEach { savedState.remove<Any>(it) }
            return
        }
        val place = sheet.place
        savedState[KEY_CARD_ID] = place.id.take(MAX_CARD_TEXT)
        savedState[KEY_CARD_LAT] = place.location.latitude
        savedState[KEY_CARD_LON] = place.location.longitude
        savedState[KEY_CARD_TITLE] = place.names.primary?.take(MAX_CARD_TEXT)
        savedState[KEY_CARD_ADDRESS] = place.address?.shortLine()?.take(MAX_CARD_TEXT)
        savedState[KEY_CARD_PIN] = sheet.isDroppedPin
    }

    /** Reopens the card that was open when Android ended the process (nothing if the saved values are unusable). */
    private fun restoreCard() {
        val id = savedState.get<String>(KEY_CARD_ID)?.takeIf { it.isNotBlank() } ?: return
        val lat = savedState.get<Double>(KEY_CARD_LAT) ?: return
        val lon = savedState.get<Double>(KEY_CARD_LON) ?: return
        if (!GeoPoint.isValid(lat, lon)) return
        val point = GeoPoint(lat, lon)
        if (savedState.get<Boolean>(KEY_CARD_PIN) == true) {
            dropPin(point) // Its address is looked up again, as when the pin was dropped.
            return
        }
        val title = savedState.get<String>(KEY_CARD_TITLE).orEmpty().take(MAX_CARD_TEXT)
        val address = savedState.get<String>(KEY_CARD_ADDRESS)?.take(MAX_CARD_TEXT)
        selectPlace(PlaceSnapshot(id.take(MAX_CARD_TEXT), title, point, address).toPlace(), moveCamera = false)
    }

    private fun refreshFavoriteState(place: Place) {
        viewModelScope.launch {
            val favorite = favoritesRepository.findBySourceId(place.id)
            _state.update { s -> if (s.sheet?.place?.id == place.id) s.copy(sheet = s.sheet.copy(favorite = favorite)) else s }
        }
    }

    fun saveFavorite(title: String, note: String, groupId: Long?) {
        val sheet = _state.value.sheet ?: return
        viewModelScope.launch {
            val existing = sheet.favorite
            val now = wallClock.nowMillis()
            val favorite = FavoritePlace(
                id = existing?.id ?: 0,
                groupId = groupId,
                title = title,
                note = note,
                location = sheet.place.location,
                address = sheet.place.address?.shortLine(),
                typeLabel = sheet.place.typeLabel,
                sourceId = sheet.place.id,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            )
            favoritesRepository.saveFavorite(favorite)
            refreshFavoriteState(sheet.place)
            showMessage(MapMessage.FavoriteSaved)
        }
    }

    fun removeFavorite() {
        val favorite = _state.value.sheet?.favorite ?: return
        viewModelScope.launch {
            favoritesRepository.deleteFavorite(favorite.id)
            _state.update { s -> s.copy(sheet = s.sheet?.copy(favorite = null)) }
            showMessage(MapMessage.FavoriteRemoved(favorite))
        }
    }

    /** Undo for [removeFavorite]: stores the place again (as a new row) and refreshes the card. */
    fun restoreFavorite(favorite: FavoritePlace) {
        viewModelScope.launch {
            favoritesRepository.saveFavorite(favorite.copy(id = 0))
            _state.value.sheet?.place?.let(::refreshFavoriteState)
        }
    }

    /** Makes the open place Home/Work, remembering the place's own name ([fallbackTitle] only for unnamed points). */
    fun setShortcut(kind: ShortcutKind, fallbackTitle: String) {
        val place = _state.value.sheet?.place ?: return
        viewModelScope.launch {
            val shortcut = Shortcut(kind, place.title(fallbackTitle), place.location, place.address?.shortLine(), wallClock.nowMillis())
            shortcutsRepository.setShortcut(shortcut)
            showMessage(MapMessage.ShortcutSaved(kind))
        }
    }

    // --- Map taps -----------------------------------------------------------------------------------

    fun onMapClick(point: GeoPoint, featureId: String?) {
        val s = _state.value
        val signal = StaticSignalFeature.parse(featureId, point)
        when {
            s.measure != null -> _state.update { it.copy(measure = it.measure?.copy(points = it.measure.points + point)) }
            s.pickingOnMap -> Unit
            signal != null -> {
                closeSheet()
                _state.update { it.copy(signalInfo = signal) }
            }
            featureId != null && featureId.startsWith(FEATURE_RESULT) -> {
                val index = featureId.removePrefix(FEATURE_RESULT).toIntOrNull()
                s.results?.places?.getOrNull(index ?: -1)?.let { selectPlace(it, moveCamera = false) }
            }
            featureId != null && featureId.startsWith(FEATURE_FAVORITE) -> {
                viewModelScope.launch {
                    val id = featureId.removePrefix(FEATURE_FAVORITE).toLongOrNull() ?: return@launch
                    val favorite = favoritesRepository.observeFavorites().first().firstOrNull { it.id == id } ?: return@launch
                    selectPlace(favorite.toPlace(), moveCamera = false)
                }
            }
            // A tap on the empty map closes what is open (a result or favourite tapped above replaced it already).
            s.signalInfo != null || s.sheet != null -> {
                closeSignalInfo()
                closeSheet()
            }
        }
    }

    // --- Results ------------------------------------------------------------------------------------

    /**
     * Looks for places of [category] within 2 km ([NearbySearchUseCase.RADIUS_METERS]) of the user's current position, or
     * of the centre of the map without one — never in the whole visible area or city. Each choice measures from where
     * the user or the map is now. The map shows the searched circle while the results are open.
     */
    fun onCategorySelected(category: PoiCategory) {
        val s = _state.value
        val anchor = s.currentLocation?.let { NearbyAnchor(it.point, NearbyAnchorKind.MY_LOCATION, uncertaintyMeters = s.distanceUncertaintyMeters) }
            ?: NearbyAnchor(s.camera.target, NearbyAnchorKind.MAP_CENTER)
        resultsJob?.cancel()
        closeSheet()
        _state.update { it.copy(results = ResultsState(ResultsKind.CATEGORY, null, category, loading = true, anchor = anchor)) }
        // While it looks, the map shows where: the whole 2 km circle (the results found then are framed instead).
        moveCamera(CameraAction.FitBounds(GeoMath.boxAround(anchor.point, anchor.radiusMeters)))
        resultsJob = viewModelScope.launch {
            val search = NearbySearchUseCase { providerSource.current().poi }
            var answer = search(category, anchor.point)
            var answered = anchor.point
            // No network: the results fit moved the map (or the user walked a little), so the same category asks around
            // another point than the one just searched. Around that point its answer is still in the cache — shown as
            // such, and only its places within 2 km of the new point, rather than «Нет соединения».
            val earlier = lastCategoryCenters[category]
                ?.takeIf { it != anchor.point && GeoMath.distanceMeters(it, anchor.point) <= OFFLINE_REUSE_METERS }
            val failed = answer as? Outcome.Failure
            if (earlier != null && (failed?.error == AppError.Network || failed?.error == AppError.Timeout)) {
                val cached = search(category, earlier)
                if (cached is Outcome.Success) {
                    answer = Outcome.Success(NearbySearchUseCase.withinRadius(cached.value, anchor.point), cached.origin)
                    answered = earlier
                }
            }
            when (val result = answer) {
                is Outcome.Success -> {
                    if (result.value.isNotEmpty()) lastCategoryCenters[category] = answered
                    _state.update { it.copy(results = it.results?.copy(loading = false, places = result.value, origin = result.origin)) }
                    // Nothing within 2 km: the circle shows where it was looked for.
                    val shown = result.value.map { it.location }.ifEmpty { GeoMath.circle(anchor.point, anchor.radiusMeters, 4) }
                    BoundingBox.around(shown + anchor.point)?.let { moveCamera(CameraAction.FitBounds(it)) }
                }
                is Outcome.Failure -> _state.update { it.copy(results = it.results?.copy(loading = false, error = result.error)) }
            }
        }
    }

    fun retryResults() {
        val results = _state.value.results ?: return
        results.category?.let { onCategorySelected(it) }
    }

    fun showSearchResults(query: String, places: List<Place>, origin: DataOrigin) {
        resultsJob?.cancel()
        closeSheet()
        _state.update { it.copy(results = ResultsState(ResultsKind.SEARCH, query, null, places = places, origin = origin)) }
        if (places.size == 1) selectPlace(places.single()) else fitTo(places)
    }

    fun clearResults() {
        resultsJob?.cancel()
        _state.update { it.copy(results = null) }
    }

    private fun fitTo(places: List<Place>) {
        val box = BoundingBox.around(places.map { it.location }) ?: return
        moveCamera(CameraAction.FitBounds(box))
    }

    // --- Measuring & picking ------------------------------------------------------------------------

    fun startMeasure() {
        closeSheet()
        _state.update { it.copy(measure = MeasureState(), pickingOnMap = false, signalInfo = null) }
    }

    fun undoMeasurePoint() = _state.update { it.copy(measure = it.measure?.copy(points = it.measure.points.dropLast(1))) }

    fun stopMeasure() = _state.update { it.copy(measure = null) }

    fun startPickOnMap() {
        closeSheet()
        _state.update { it.copy(pickingOnMap = true, measure = null) }
    }

    /** Returns the point under the crosshair (the camera target) and leaves picking mode. */
    fun finishPickOnMap(): GeoPoint {
        _state.update { it.copy(pickingOnMap = false) }
        return _state.value.camera.target
    }

    fun cancelPickOnMap() = _state.update { it.copy(pickingOnMap = false) }

    // --- Messages -----------------------------------------------------------------------------------

    private fun showMessage(message: MapMessage) = _state.update { it.copy(message = message) }

    fun onMessageShown() = _state.update { it.copy(message = null) }

    companion object {
        const val FEATURE_RESULT = "res:"
        const val FEATURE_FAVORITE = "fav:"
        const val PLACE_ZOOM = 16.0
        const val TILT_3D = 60.0
        const val CAMERA_SAVE_DEBOUNCE_MS = 800L
        const val DEFAULT_MARKER_COLOR = 0xFF00897B
        const val LOCATE_ZOOM = 15.0

        /** How long a search waits for a map that is still being laid out (it usually reports within a second or two). */
        const val SEARCH_AREA_WAIT_MS = 5_000L

        /** Offline, a category search this close to an earlier one of the same category shows that one's cached places. */
        const val OFFLINE_REUSE_METERS = 1_000.0


        private const val KEY_CARD_ID = "map.card.id"
        private const val KEY_CARD_LAT = "map.card.lat"
        private const val KEY_CARD_LON = "map.card.lon"
        private const val KEY_CARD_TITLE = "map.card.title"
        private const val KEY_CARD_ADDRESS = "map.card.address"
        private const val KEY_CARD_PIN = "map.card.pin"
        private val CARD_KEYS = listOf(KEY_CARD_ID, KEY_CARD_LAT, KEY_CARD_LON, KEY_CARD_TITLE, KEY_CARD_ADDRESS, KEY_CARD_PIN)
        private const val MAX_CARD_TEXT = 300

        /**
         * A fix older than this does not stand for where the user is now (like the platform's «current location», which
         * accepts cached fixes up to about a minute old); the next fresh fix usually arrives within seconds.
         */
        const val CURRENT_LOCATION_MAX_AGE_MS = 60_000L

        /** Approximate location: Android's 10-minute minimum interval for such apps plus a margin. */
        const val APPROXIMATE_LOCATION_MAX_AGE_MS = 12 * 60_000L

        /** From this accuracy on, distances from the user are only approximate (cell towers, approximate location ±2 km). */
        const val ROUGH_LOCATION_ACCURACY_METERS = 250.0

        /** Width (dp) the accuracy circle of a rough fix may take on screen: fits a phone next to the map controls. */
        private const val ACCURACY_CIRCLE_DP = 280.0
        private const val EARTH_CIRCUMFERENCE_M = 40_075_016.686
        private const val MAX_MERCATOR_LATITUDE = 85.05112878

        /** The farthest «Моё местоположение» zooms out (about a continent), whatever the accuracy. */
        const val MIN_LOCATE_ZOOM = 2.0

        /**
         * Zoom for showing the user: street level ([LOCATE_ZOOM] or closer) for a precise fix, but far enough out to show
         * the whole accuracy circle of a rough one. Approximate location is ±2 km: at street level the circle covered the
         * screen around a point kilometres away, and nothing told the user where they were.
         */
        fun locateZoom(currentZoom: Double, fix: LocationFix): Double {
            val street = maxOf(currentZoom, LOCATE_ZOOM)
            val accuracy = fix.accuracyMeters?.takeIf { it > 0f } ?: return street
            // Web Mercator with 512-dp tiles: metres per dp at zoom 0 at this latitude (the map ends at about ±85°).
            val latitude = fix.point.latitude.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE)
            val metersPerDpAtZoom0 = EARTH_CIRCUMFERENCE_M * cos(Math.toRadians(latitude)) / 512
            // Near a pole cos(latitude) is almost 0, and a huge accuracy needs more than the whole map: stay in range.
            return minOf(street, log2(metersPerDpAtZoom0 * ACCURACY_CIRCLE_DP / (2 * accuracy))).coerceAtLeast(MIN_LOCATE_ZOOM)
        }
    }
}
