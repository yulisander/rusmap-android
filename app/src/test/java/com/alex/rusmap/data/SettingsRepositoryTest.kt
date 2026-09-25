package com.alex.rusmap.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
}
