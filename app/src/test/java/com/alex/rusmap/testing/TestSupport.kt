package com.alex.rusmap.testing

import com.alex.rusmap.core.data.demo.DemoIndoorProvider
import com.alex.rusmap.core.data.demo.DemoPanoramaProvider
import com.alex.rusmap.core.data.demo.DemoTrafficProvider
import com.alex.rusmap.core.data.demo.DemoTransitProvider
import com.alex.rusmap.core.data.demo.ProviderRequired
import com.alex.rusmap.core.data.style.BoundaryColors
import com.alex.rusmap.core.data.style.MapPalette
import com.alex.rusmap.core.data.style.StyleFacts
import com.alex.rusmap.core.data.style.StyleLoad
import com.alex.rusmap.core.data.style.StyleSource
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.model.DataOrigin
import com.alex.rusmap.core.domain.model.LabelLanguage
import com.alex.rusmap.core.domain.model.LocationFix
import com.alex.rusmap.core.domain.model.ProviderEndpoints
import com.alex.rusmap.core.domain.offline.OfflineMapUse
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.provider.AutocompleteProvider
import com.alex.rusmap.core.domain.provider.Geocoder
import com.alex.rusmap.core.domain.provider.PoiProvider
import com.alex.rusmap.core.domain.provider.RouteProvider
import com.alex.rusmap.core.domain.repository.UserDataRepository
import com.alex.rusmap.core.domain.route.VoiceAvailability
import com.alex.rusmap.core.domain.route.VoiceGuide
import com.alex.rusmap.core.domain.testing.FakeGeocoder
import com.alex.rusmap.core.domain.testing.FakePoiProvider
import com.alex.rusmap.core.domain.testing.FakeRouteProvider
import com.alex.rusmap.core.domain.transfer.ImportMode
import com.alex.rusmap.core.domain.transfer.ImportSummary
import com.alex.rusmap.core.domain.transfer.UserDataBundle
import com.alex.rusmap.data.cache.CacheControl
import com.alex.rusmap.data.location.LocationSource
import com.alex.rusmap.data.offline.OfflineImportResult
import com.alex.rusmap.data.offline.OfflineMapsState
import com.alex.rusmap.data.offline.OfflinePackages
import com.alex.rusmap.data.providers.ProviderSource
import com.alex.rusmap.data.providers.Providers
import com.alex.rusmap.platform.TextDocumentStore
import com.alex.rusmap.ui.navigation.InterruptedSession
import com.alex.rusmap.ui.navigation.LiveSessionStore
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Routes Dispatchers.Main (viewModelScope) to a test dispatcher sharing the runTest scheduler. */
class MainDispatcherRule(val dispatcher: TestDispatcher = StandardTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

fun testProviders(
    geocoder: Geocoder = FakeGeocoder(),
    poi: PoiProvider = FakePoiProvider(),
    routes: RouteProvider = FakeRouteProvider(),
    demo: Boolean = false,
    clockMillis: Long = 1_758_790_800_000L,
    autocomplete: AutocompleteProvider? = null,
) = Providers(
    geocoder = geocoder,
    poi = poi,
    routes = routes,
    transit = if (demo) DemoTransitProvider { clockMillis } else ProviderRequired.transit,
    traffic = if (demo) DemoTrafficProvider() else ProviderRequired.traffic,
    panorama = if (demo) DemoPanoramaProvider() else ProviderRequired.panorama,
    indoor = if (demo) DemoIndoorProvider() else ProviderRequired.indoor,
    styleBaseUrl = ProviderEndpoints.DEFAULT.styleBaseUrl,
    demoMode = demo,
    autocomplete = autocomplete,
)

class FakeProviderSource(initial: Providers = testProviders()) : ProviderSource {
    override val providers = MutableStateFlow(initial)
}

class FakeLocationSource(
    var permission: Boolean = false,
    var enabled: Boolean = true,
    /** Precise rather than only approximate location (meaningful only with [permission]). */
    var precise: Boolean = true,
) : LocationSource {
    /** Replays the latest fix to new collectors, like the platform's "last known location". */
    val fixes = MutableSharedFlow<LocationFix>(replay = 1)
    /** (interval, highAccuracy) of every subscription request. */
    val requests = mutableListOf<Pair<Long, Boolean>>()
    override fun hasPermission() = permission
    override fun hasPrecisePermission() = permission && precise
    override fun isLocationEnabled() = enabled
    override fun updates(intervalMillis: Long, highAccuracy: Boolean): Flow<LocationFix> {
        requests += intervalMillis to highAccuracy
        return fixes
    }
}

val TEST_STYLE_FACTS = StyleFacts(hasExtrusionLayer = false, openMapTilesSourceId = "openmaptiles", firstSymbolLayerId = "labels")

class FakeStyleSource(var fail: AppError? = null, var json: String = """{"version":8}""") : StyleSource {
    val requests = mutableListOf<Pair<String, LabelLanguage>>()
    /** The palette of each request (null: the provider's own colours). */
    val palettes = mutableListOf<MapPalette?>()
    /** The border colours of each request. */
    val borders = mutableListOf<BoundaryColors>()
    /** [DataOrigin.CACHED]: the style came as an old copy from the cache (the style server did not answer). */
    var origin: DataOrigin = DataOrigin.LIVE
    override suspend fun load(url: String, language: LabelLanguage, palette: MapPalette?, borders: BoundaryColors): StyleLoad {
        requests += url to language
        palettes += palette
        this.borders += borders
        val error = fail
        return if (error != null) StyleLoad.Unavailable(url, error) else StyleLoad.Remote(url, json, TEST_STYLE_FACTS, origin)
    }
}

class FakeVoiceGuide(ready: Boolean = true) : VoiceGuide {
    private val state = MutableStateFlow(if (ready) VoiceAvailability.READY else VoiceAvailability.NO_RUSSIAN_VOICE)
    override val availability: StateFlow<VoiceAvailability> = state
    val spoken = mutableListOf<String>()
    var prepared = 0
    override fun prepare() {
        prepared++
    }
    override fun speak(text: String) {
        spoken += text
    }
    override fun stop() = Unit
    override fun release() = Unit
}

/**
 * In-memory [LiveSessionStore]. [interruptedOnScreen] stands for a record left by an earlier process that Android ended
 * on screen for a reason the user did not choose; it is handed out once.
 */
class FakeLiveSessionStore(var interruptedOnScreen: InterruptedSession? = null) : LiveSessionStore {
    var saved: InterruptedSession? = null
    override fun save(session: InterruptedSession) {
        saved = session
    }
    override fun clear() {
        saved = null
    }
    override fun takeInterruptedOnScreen(): InterruptedSession? = interruptedOnScreen.also { interruptedOnScreen = null }
}

class FakeCacheControl : CacheControl {
    var apiBytes = 1024L
    var mapCleared = 0
    var limit: Int? = null
    override suspend fun apiCacheBytes() = apiBytes
    override suspend fun clearApiCache() {
        apiBytes = 0
    }
    override suspend fun clearMapCache(): Boolean {
        mapCleared++
        return true
    }
    override suspend fun setMapCacheLimitMb(megabytes: Int): Boolean {
        limit = megabytes
        return true
    }
}

class FakeDocumentStore : TextDocumentStore {
    val files = mutableMapOf<String, String>()
    var failWrites = false
    override suspend fun write(uri: String, text: String) {
        if (failWrites) throw IOException("denied")
        files[uri] = text
    }
    override suspend fun read(uri: String, maxBytes: Long): String = files[uri] ?: throw IOException("missing")
}

class FakeUserDataRepository(var bundle: UserDataBundle = UserDataBundle.EMPTY) : UserDataRepository {
    val imports = mutableListOf<Pair<UserDataBundle, ImportMode>>()
    var cleared = 0
    override suspend fun exportBundle() = bundle
    override suspend fun importBundle(bundle: UserDataBundle, mode: ImportMode): ImportSummary {
        imports += bundle to mode
        return ImportSummary(bundle.groups.size, bundle.favorites.size, 0, bundle.shortcuts.size, bundle.searchHistory.size, bundle.routeHistory.size)
    }
    override suspend fun clearAll() {
        cleared++
    }
}

/** In-memory offline packages; [importResult] is what the next import returns. */
class FakeOfflineMaps(initial: OfflineMapsState = OfflineMapsState()) : OfflinePackages {
    override val state = MutableStateFlow(initial)
    var importResult: OfflineImportResult = OfflineImportResult.Rejected(listOf("тест"))
    val importedNames = mutableListOf<String>()
    override fun fileOf(pkg: OfflinePackage) = File("/data/user/0/com.alex.rusmap/no_backup/offline-maps/${pkg.id}.mbtiles")
    override suspend fun import(displayName: String, declaredSize: Long?, open: () -> InputStream, onProgress: (Long) -> Unit): OfflineImportResult {
        importedNames += displayName
        val bytes = open().use { it.readBytes() }
        onProgress(bytes.size.toLong())
        (importResult as? OfflineImportResult.Imported)?.let { imported ->
            state.update { it.copy(packages = it.packages + imported.pkg, activeId = it.activeId ?: imported.pkg.id) }
        }
        return importResult
    }
    override suspend fun remove(id: String) = state.update { s ->
        s.copy(packages = s.packages.filterNot { it.id == id }, activeId = s.activeId.takeUnless { it == id })
    }
    override suspend fun select(id: String?, use: OfflineMapUse) = state.update { it.copy(activeId = id, use = use) }
}

