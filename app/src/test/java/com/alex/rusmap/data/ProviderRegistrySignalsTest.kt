package com.alex.rusmap.data

import com.alex.rusmap.core.data.http.HttpGateway
import com.alex.rusmap.core.data.signal.CachedSignalSites
import com.alex.rusmap.core.data.signal.NoTrafficSignals
import com.alex.rusmap.core.data.signal.OverpassStaticSignalProvider
import com.alex.rusmap.core.data.signal.RequestCountStore
import com.alex.rusmap.core.data.signal.SeoulSignalProvider
import com.alex.rusmap.core.data.signal.SignalSiteCache
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.ProviderEndpoints
import com.alex.rusmap.core.domain.model.SignalSourceStatus
import com.alex.rusmap.data.providers.ProviderRegistry
import com.alex.rusmap.data.providers.SignalStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Where traffic signals come from: the user's key or nothing — never demo data. */
class ProviderRegistrySignalsTest {
    private class NoFiles : SignalSiteCache, RequestCountStore {
        override fun load(): CachedSignalSites? = null
        override fun save(sites: CachedSignalSites) = Unit
        override fun read(): Pair<LocalDate, Int>? = null
        override fun write(day: LocalDate, count: Int) = Unit
    }

    @Test
    fun `a key gives the Seoul source, no key gives none, and demo mode never makes signals up`() = runTest {
        val settings = MutableStateFlow(AppSettings())
        val key = MutableStateFlow<String?>(null)
        val files = NoFiles()
        val registry = ProviderRegistry(
            settings, HttpGateway(OkHttpClient()), backgroundScope, { 0L },
            signalKey = key, signalStorage = SignalStorage(files, files),
        )
        runCurrent()
        assertSame(NoTrafficSignals, registry.current().trafficSignals)
        settings.value = AppSettings(demoMode = true)
        runCurrent()
        assertSame(NoTrafficSignals, registry.current().trafficSignals, "demo mode has no signal fixtures")
        key.value = "user-key"
        runCurrent()
        val live = assertIs<SeoulSignalProvider>(registry.current().trafficSignals)
        assertIs<SignalSourceStatus.Live>(live.status)
        settings.value = AppSettings(demoMode = true, signalDailyLimit = 100_000)
        runCurrent()
        assertIs<SeoulSignalProvider>(registry.current().trafficSignals)
        key.value = null
        runCurrent()
        assertTrue(registry.current().trafficSignals.status is SignalSourceStatus.NotConfigured)
    }

    @Test
    fun `OpenStreetMap lights ask both servers behind the default Overpass address, a server of the user's alone`() = runTest {
        val settings = MutableStateFlow(AppSettings())
        val registry = ProviderRegistry(settings, HttpGateway(OkHttpClient()), backgroundScope, { 0L })
        runCurrent()
        val default = assertIs<OverpassStaticSignalProvider>(registry.current().staticSignals)
        assertEquals(listOf("overpass-api.de", "z.overpass-api.de", "lz4.overpass-api.de"), default.endpoints.map { it.interpreterBase.host })
        assertEquals(3, default.endpoints.map { it.limiter }.toSet().size, "each server has its own request pace")

        // The default address typed without its last slash is the same service; the pace of a server survives the change.
        settings.value = AppSettings(endpoints = ProviderEndpoints.DEFAULT.copy(overpassUrl = "https://overpass-api.de/api"))
        runCurrent()
        val retyped = assertIs<OverpassStaticSignalProvider>(registry.current().staticSignals)
        assertEquals(3, retyped.endpoints.size)
        assertSame(default.endpoints.first().limiter, retyped.endpoints.first().limiter)

        settings.value = AppSettings(endpoints = ProviderEndpoints.DEFAULT.copy(overpassUrl = "https://overpass.example.org/api/"))
        runCurrent()
        val custom = assertIs<OverpassStaticSignalProvider>(registry.current().staticSignals)
        assertEquals(listOf("https://overpass.example.org/api/"), custom.endpoints.map { it.interpreterBase.toString() }, "no other server is asked instead")

        // The address of the query itself, as some services publish it, is the same server (no «…/interpreter/interpreter»).
        settings.value = AppSettings(endpoints = ProviderEndpoints.DEFAULT.copy(overpassUrl = "https://overpass.example.org/api/interpreter"))
        runCurrent()
        val written = assertIs<OverpassStaticSignalProvider>(registry.current().staticSignals)
        assertEquals(listOf("https://overpass.example.org/api/"), written.endpoints.map { it.interpreterBase.toString() })
    }
}
