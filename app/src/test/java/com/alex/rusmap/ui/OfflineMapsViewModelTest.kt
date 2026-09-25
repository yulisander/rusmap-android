package com.alex.rusmap.ui

import com.alex.rusmap.core.domain.offline.OfflineMapUse
import com.alex.rusmap.core.domain.offline.OfflinePackage
import com.alex.rusmap.core.domain.offline.TileFormat
import com.alex.rusmap.data.offline.OfflineImportResult
import com.alex.rusmap.platform.BinaryDocumentSource
import com.alex.rusmap.platform.DocumentInfo
import com.alex.rusmap.testing.FakeOfflineMaps
import com.alex.rusmap.testing.MainDispatcherRule
import com.alex.rusmap.ui.settings.OfflineImportState
import com.alex.rusmap.ui.settings.OfflineMapsViewModel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineMapsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val pkg = OfflinePackage("p1", "Сеул", null, "© Тест", TileFormat.PNG, 5, 14, null, 3, 0)

    private class Documents(var failOpen: Boolean = false) : BinaryDocumentSource {
        override suspend fun describe(uri: String) = DocumentInfo("seoul.mbtiles", 3)
        override fun open(uri: String): InputStream = if (failOpen) throw IOException("gone") else ByteArrayInputStream(byteArrayOf(1, 2, 3))
    }

    @Test
    fun `import reports the result and choices go to the store`() = runTest(main.dispatcher) {
        val maps = FakeOfflineMaps().apply { importResult = OfflineImportResult.Imported(pkg) }
        val vm = OfflineMapsViewModel(maps, Documents())
        vm.import("content://seoul")
        advanceUntilIdle()
        assertEquals(OfflineImportState.Imported(pkg), vm.state.value.import)
        assertEquals(listOf("seoul.mbtiles"), maps.importedNames)
        assertEquals("p1", vm.state.value.maps.activeId)

        vm.setUse(OfflineMapUse.ALWAYS)
        advanceUntilIdle()
        assertEquals(OfflineMapUse.ALWAYS, maps.state.value.use)
        vm.select(null)
        advanceUntilIdle()
        assertNull(maps.state.value.activeId)
        vm.remove("p1")
        advanceUntilIdle()
        assertTrue(maps.state.value.packages.isEmpty())
        vm.dismissResult()
        advanceUntilIdle()
        assertEquals(OfflineImportState.Idle, vm.state.value.import)
    }

    @Test
    fun `rejections and unreadable documents are reported`() = runTest(main.dispatcher) {
        val maps = FakeOfflineMaps().apply { importResult = OfflineImportResult.Rejected(listOf("тайлы повреждены")) }
        val vm = OfflineMapsViewModel(maps, Documents())
        vm.import("content://bad")
        advanceUntilIdle()
        assertEquals(OfflineImportState.Rejected(listOf("тайлы повреждены")), vm.state.value.import)

        val unreadable = OfflineMapsViewModel(FakeOfflineMaps(), Documents(failOpen = true))
        unreadable.import("content://gone")
        advanceUntilIdle()
        assertEquals(OfflineImportState.Rejected(listOf("не удалось открыть файл")), unreadable.state.value.import)
    }
}
