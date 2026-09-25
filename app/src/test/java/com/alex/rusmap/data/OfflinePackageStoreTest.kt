package com.alex.rusmap.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.offline.OfflineMapUse
import com.alex.rusmap.core.domain.offline.TileFormat
import com.alex.rusmap.data.offline.OfflineImportResult
import com.alex.rusmap.data.offline.OfflinePackageStore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Import of user-supplied MBTiles packages with real SQLite files (Robolectric). */
@RunWith(AndroidJUnit4::class)
class OfflinePackageStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = File(context.noBackupFilesDir, "offline-maps-test").apply { deleteRecursively() }
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D)

    private fun mbtiles(
        name: String,
        metadata: Map<String, String> = emptyMap(),
        tile: ByteArray? = png,
    ): File {
        val file = File(context.cacheDir, name).apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
            val defaults = mapOf(
                "name" to "Тестовый пакет", "format" to "png", "minzoom" to "0", "maxzoom" to "3",
                "bounds" to "126.8,37.4,127.2,37.7", "attribution" to "© Тестовые данные",
            )
            (defaults + metadata).forEach { (k, v) -> db.execSQL("INSERT INTO metadata VALUES (?, ?)", arrayOf(k, v)) }
            if (tile != null) {
                db.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
                db.execSQL("INSERT INTO tiles VALUES (0, 0, 0, ?)", arrayOf(tile))
            }
        }
        return file
    }

    private var freeSpace = 1L shl 40

    private fun TestScope.store() = OfflinePackageStore(root, { 1_000L }, { freeSpace }, UnconfinedTestDispatcher(testScheduler))

    private fun leftovers() = root.listFiles().orEmpty().map { it.name }.filterNot { it == OfflinePackageStore.INDEX_FILE }

    @Test
    fun `a valid package is copied, validated, indexed and used offline by default`() = runTest {
        val source = mbtiles("seoul.mbtiles")
        val store = store()
        store.load()
        val imported = assertIs<OfflineImportResult.Imported>(store.import(source.name, source.length(), { source.inputStream() }))
        val pkg = imported.pkg
        assertEquals("Тестовый пакет", pkg.name)
        assertEquals(TileFormat.PNG, pkg.format)
        assertEquals("© Тестовые данные", pkg.attribution)
        assertEquals(source.length(), pkg.sizeBytes)
        assertEquals(pkg.id, store.state.value.activeId, "the first package is selected")
        assertEquals(OfflineMapUse.WHEN_OFFLINE, store.state.value.use, "…but only replaces the online map without network")
        assertTrue(store.fileOf(pkg).isFile)
        assertEquals(listOf("${pkg.id}.mbtiles"), leftovers(), "no temporary files remain")

        val reloaded = store()
        reloaded.load()
        assertEquals(store.state.value, reloaded.state.value, "the index survives a restart")
    }

    @Test
    fun `rejected files leave nothing behind`() = runTest {
        val store = store()
        store.load()
        val notSqlite = File(context.cacheDir, "notes.mbtiles").apply { writeText("просто текст") }
        assertTrue(assertIs<OfflineImportResult.Rejected>(store.import(notSqlite.name, notSqlite.length(), { notSqlite.inputStream() })).problems.single().contains("SQLite"))
        val wrongFormat = mbtiles("wrong.mbtiles", metadata = mapOf("format" to "jpg"))
        assertTrue(assertIs<OfflineImportResult.Rejected>(store.import(wrongFormat.name, null, { wrongFormat.inputStream() })).problems.any { it.contains("не соответствуют") })
        val noTiles = mbtiles("empty.mbtiles", tile = null)
        assertTrue(assertIs<OfflineImportResult.Rejected>(store.import(noTiles.name, null, { noTiles.inputStream() })).problems.any { it.contains("tiles") })
        val tooBig = store.import("huge.mbtiles", 5L * 1024 * 1024 * 1024, { fail("a file declared too large must not be read") })
        assertTrue(assertIs<OfflineImportResult.Rejected>(tooBig).problems.single().contains("4 ГБ"))
        freeSpace = 10L * 1024 * 1024
        val valid = mbtiles("valid.mbtiles")
        val noSpace = store.import(valid.name, null, { valid.inputStream() })
        assertTrue(assertIs<OfflineImportResult.Rejected>(noSpace).problems.single().contains("места"), "space is checked while copying")
        assertTrue(store.state.value.packages.isEmpty())
        assertTrue(leftovers().isEmpty(), "${leftovers()}")
    }

    @Test
    fun `selection, removal and a damaged index are handled`() = runTest {
        val store = store()
        store.load()
        val a = assertIs<OfflineImportResult.Imported>(mbtiles("a.mbtiles").let { f -> store.import(f.name, f.length(), { f.inputStream() }) }).pkg
        val b = assertIs<OfflineImportResult.Imported>(mbtiles("b.mbtiles").let { f -> store.import(f.name, f.length(), { f.inputStream() }) }).pkg
        assertEquals(a.id, store.state.value.activeId, "a second import does not steal the selection")
        store.select(b.id, OfflineMapUse.ALWAYS)
        assertEquals(b.id, store.state.value.activeId)
        store.select("unknown", OfflineMapUse.ALWAYS)
        assertNull(store.state.value.activeId, "only known packages can be selected")
        store.select(b.id, OfflineMapUse.ALWAYS)
        store.remove(b.id)
        assertNull(store.state.value.activeId)
        assertTrue(!store.fileOf(b).exists())
        assertEquals(listOf(a.id), store.state.value.packages.map { it.id })

        store.fileOf(a).delete()
        val afterLoss = store()
        afterLoss.load()
        assertTrue(afterLoss.state.value.packages.isEmpty(), "entries whose file vanished are dropped")

        File(root, OfflinePackageStore.INDEX_FILE).writeText("{ повреждено")
        val damaged = store()
        damaged.load()
        assertTrue(damaged.state.value.packages.isEmpty())
    }
}
