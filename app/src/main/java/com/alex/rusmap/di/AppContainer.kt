package com.alex.rusmap.di

import android.app.Application
import android.os.storage.StorageManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.alex.rusmap.BuildConfig
import com.alex.rusmap.core.data.http.HttpClients
import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.http.UserAgent
import com.alex.rusmap.core.data.signal.FileRequestCountStore
import com.alex.rusmap.core.data.signal.FileSignalSiteCache
import com.alex.rusmap.core.data.signal.FileSignalTileCache
import com.alex.rusmap.core.data.style.MapStyleLoader
import com.alex.rusmap.core.domain.repository.FavoritesRepository
import com.alex.rusmap.core.domain.repository.HistoryRepository
import com.alex.rusmap.core.domain.repository.SettingsRepository
import com.alex.rusmap.core.domain.repository.ShortcutsRepository
import com.alex.rusmap.core.domain.repository.UserDataRepository
import com.alex.rusmap.core.domain.route.VoiceGuide
import com.alex.rusmap.core.domain.util.MonotonicClock
import com.alex.rusmap.core.domain.util.WallClock
import com.alex.rusmap.data.cache.CacheManager
import com.alex.rusmap.data.connectivity.ConnectivityObserver
import com.alex.rusmap.data.local.RusMapDatabase
import com.alex.rusmap.data.location.LocationClient
import com.alex.rusmap.data.navigation.DiskLiveSessionStore
import com.alex.rusmap.data.offline.OfflinePackageStore
import com.alex.rusmap.data.providers.ProviderRegistry
import com.alex.rusmap.data.providers.SignalStorage
import com.alex.rusmap.data.repository.DataStoreSettingsRepository
import com.alex.rusmap.data.repository.RoomFavoritesRepository
import com.alex.rusmap.data.repository.RoomHistoryRepository
import com.alex.rusmap.data.repository.RoomShortcutsRepository
import com.alex.rusmap.data.repository.RoomUserDataRepository
import com.alex.rusmap.data.signals.SignalKeyStore
import com.alex.rusmap.debug.DebugHooks
import com.alex.rusmap.platform.AndroidVoiceGuide
import com.alex.rusmap.platform.BinaryDocumentSource
import com.alex.rusmap.platform.ContentResolverBinarySource
import com.alex.rusmap.platform.ContentResolverDocumentStore
import com.alex.rusmap.platform.TextDocumentStore
import com.alex.rusmap.ui.navigation.LiveSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.io.File

/**
 * Small explicit dependency container (chosen over Hilt/Koin for build reliability and zero reflection).
 * Everything is created lazily on first use.
 */
class AppContainer(private val app: Application) {
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val wallClock: WallClock = WallClock.SYSTEM

    /** Same time base as `Location.elapsedRealtimeNanos` (fix ages for live navigation). */
    val elapsedRealtimeClock: MonotonicClock = MonotonicClock { android.os.SystemClock.elapsedRealtime() }

    val userAgent: String = UserAgent.build(BuildConfig.VERSION_NAME, BuildConfig.PROVIDER_CONTACT)

    val apiHttpClient: OkHttpClient by lazy { HttpClients.create(userAgent, File(app.cacheDir, "provider-http")) }
    val mapHttpClient: OkHttpClient by lazy { HttpClients.createForMap(userAgent) }
    val httpGateway: HttpGateway by lazy { HttpGateway(apiHttpClient, isOnline = { connectivity.isOnlineNow() }) }

    private val database: RusMapDatabase by lazy { RusMapDatabase.build(app) }
    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(produceFile = { app.preferencesDataStoreFile("settings") })
    }

    val settingsRepository: SettingsRepository by lazy { DataStoreSettingsRepository(dataStore) }
    val favoritesRepository: FavoritesRepository by lazy { RoomFavoritesRepository(database, wallClock) }
    val shortcutsRepository: ShortcutsRepository by lazy { RoomShortcutsRepository(database) }
    val historyRepository: HistoryRepository by lazy { RoomHistoryRepository(database, wallClock) }
    val userDataRepository: UserDataRepository by lazy { RoomUserDataRepository(database) }

    /** The user's key for the traffic-signal API: a private file outside backups (see [SignalKeyStore]). */
    val signalKeyStore: SignalKeyStore by lazy {
        SignalKeyStore(File(app.noBackupFilesDir, "signal-api-key"), buildTimeKey = BuildConfig.SIGNAL_API_KEY)
    }

    val providerRegistry: ProviderRegistry by lazy {
        ProviderRegistry(
            settingsRepository.settings, httpGateway, appScope, wallClock,
            signalKey = signalKeyStore.key,
            signalStorage = SignalStorage(
                sites = FileSignalSiteCache(File(app.noBackupFilesDir, "signal-sites.json")),
                requestCounts = FileRequestCountStore(File(app.noBackupFilesDir, "signal-requests.txt")),
                // Public OpenStreetMap positions that can be fetched again: the cache directory.
                staticTiles = FileSignalTileCache(File(app.cacheDir, "osm-signals")),
            ),
            // Debug builds only (the release version returns null): a fake source for checking the markers by eye.
            debugSignals = DebugHooks.trafficSignals(app, wallClock),
        )
    }
    val styleLoader: MapStyleLoader by lazy { MapStyleLoader(httpGateway) }
    val locationClient: LocationClient by lazy { LocationClient(app) }
    val connectivity: ConnectivityObserver by lazy { ConnectivityObserver(app) }
    val voiceGuide: VoiceGuide by lazy { AndroidVoiceGuide(app) }
    val liveSessionStore: LiveSessionStore by lazy { DiskLiveSessionStore(app, wallClock) }
    val documentStore: TextDocumentStore by lazy { ContentResolverDocumentStore(app.contentResolver) }
    val binaryDocuments: BinaryDocumentSource by lazy { ContentResolverBinarySource(app.contentResolver) }

    /** User-supplied offline map packages (MBTiles), kept out of backups like all other user data. */
    val offlinePackages: OfflinePackageStore by lazy {
        val storage = app.getSystemService(StorageManager::class.java)
        // Allocatable bytes include cache the system may clear; if the volume cannot be queried the copy itself still
        // fails cleanly when the disk is full.
        OfflinePackageStore(File(app.noBackupFilesDir, "offline-maps"), wallClock, freeSpaceBytes = { dir ->
            runCatching { storage.getAllocatableBytes(storage.getUuidForPath(dir)) }.getOrDefault(Long.MAX_VALUE)
        })
    }
    val cacheManager: CacheManager by lazy { CacheManager(app, apiHttpClient) }

    /** App-language (Russian) string for view-model helpers that must not hold an Activity context. */
    fun string(id: Int): String = app.getString(id)
}
