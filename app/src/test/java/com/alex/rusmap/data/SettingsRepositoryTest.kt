package com.alex.rusmap.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.alex.rusmap.core.domain.model.AppSettings
import com.alex.rusmap.core.domain.model.CameraPosition
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.LabelLanguage
import com.alex.rusmap.core.domain.model.MapStyleChoice
import com.alex.rusmap.core.domain.model.ThemeMode
import com.alex.rusmap.data.repository.DataStoreSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SettingsRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `defaults, updates, corrupt values and camera persistence`() = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { tmp.newFile("settings.preferences_pb").also { it.delete() } })
        val repo = DataStoreSettingsRepository(store)
        assertEquals(AppSettings(), repo.settings.first())
        assertNull(repo.lastCamera())

        repo.update { it.copy(themeMode = ThemeMode.DARK, mapStyle = MapStyleChoice.FIORD, labelLanguage = LabelLanguage.LOCAL, demoMode = true) }
        val updated = repo.settings.first()
        assertEquals(ThemeMode.DARK, updated.themeMode)
        assertEquals(MapStyleChoice.FIORD, updated.mapStyle)
        assertEquals(LabelLanguage.LOCAL, updated.labelLanguage)
        assertEquals(true, updated.demoMode)

        store.edit { it[stringPreferencesKey("theme")] = "NEON" }
        assertEquals(ThemeMode.SYSTEM, repo.settings.first().themeMode)

        val camera = CameraPosition(GeoPoint(37.5, 127.0), 30.0, bearing = 370.0, tilt = 90.0)
        repo.saveCamera(camera)
        assertEquals(camera.sanitized(), repo.lastCamera())
    }

    @Test
    fun `an update keeps the traffic-light switch as the user left it`() = runTest {
        // Written by 0.1.0/0.2.0 as the user left it: the same key, read by this version.
        val off = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { tmp.newFile("off.preferences_pb").also { it.delete() } })
        off.edit { it[booleanPreferencesKey("traffic_signals")] = false }
        assertEquals(false, DataStoreSettingsRepository(off).settings.first().trafficSignals, "an opt-out is kept, never reset")
        val on = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { tmp.newFile("on.preferences_pb").also { it.delete() } })
        on.edit { it[booleanPreferencesKey("traffic_signals")] = true }
        assertEquals(true, DataStoreSettingsRepository(on).settings.first().trafficSignals)
        val never = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { tmp.newFile("never.preferences_pb").also { it.delete() } })
        never.edit { it[stringPreferencesKey("theme")] = "DARK" }
        assertEquals(true, DataStoreSettingsRepository(never).settings.first().trafficSignals, "never touched: on")
        // Switched on again from the map's chip: stored under the same key.
        DataStoreSettingsRepository(off).update { it.copy(trafficSignals = true) }
        assertEquals(true, off.data.first()[booleanPreferencesKey("traffic_signals")])
    }
}

