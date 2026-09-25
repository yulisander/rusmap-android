package com.alex.rusmap.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.model.TravelMode
import com.alex.rusmap.data.local.Migrations
import com.alex.rusmap.data.local.RusMapDatabase
import com.alex.rusmap.data.repository.RoomHistoryRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Builds a version-1 database exactly as described by the exported schema (app/schemas/…/1.json), then opens
 * it with the current Room database. Room runs [Migrations.MIGRATION_1_2] and validates the resulting tables
 * against the version-2 schema it was compiled with (it throws on any mismatch).
 * (MigrationTestHelper cannot be used here: AGP does not merge test assets into Robolectric's asset set.)
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val schemaDir = File("schemas/com.alex.rusmap.data.local.RusMapDatabase")

    @Test
    fun exportedSchemasExistForEveryVersion() {
        assertTrue(File(schemaDir, "1.json").isFile)
        assertTrue(File(schemaDir, "2.json").isFile)
        val v2 = Json.parseToJsonElement(File(schemaDir, "2.json").readText()).jsonObject
        val routeColumns = v2["database"]!!.jsonObject["entities"]!!.jsonArray
            .map { it.jsonObject }
            .first { it["tableName"]!!.jsonPrimitive.content == "route_history" }["fields"]!!.jsonArray
            .map { it.jsonObject["columnName"]!!.jsonPrimitive.content }
        assertTrue("viaJson" in routeColumns)
    }

    @Test
    fun migrate1To2KeepsRoutesAndAddsEmptyViaList() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = context.getDatabasePath("migration-test.db").also { it.parentFile?.mkdirs(); it.delete() }
        createVersion1(file)

        val db = Room.databaseBuilder(context, RusMapDatabase::class.java, file.absolutePath)
            .addMigrations(*Migrations.ALL)
            .allowMainThreadQueries()
            .build()
        try {
            val routes = RoomHistoryRepository(db) { 0L }.observeRouteHistory().first()
            val route = routes.single()
            assertEquals("Мэрия", route.destination.label)
            assertEquals(TravelMode.CAR, route.mode)
            assertEquals(emptyList(), route.via)
            assertEquals(2, db.openHelper.readableDatabase.version)
        } finally {
            db.close()
        }
    }

    private fun createVersion1(file: File) {
        val schema = Json.parseToJsonElement(File(schemaDir, "1.json").readText()).jsonObject["database"]!!.jsonObject
        assertEquals(1, schema["version"]!!.jsonPrimitive.content.toInt())
        val sqlite = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            schema["entities"]!!.jsonArray.map { it.jsonObject }.forEach { entity ->
                val table = entity["tableName"]!!.jsonPrimitive.content
                sqlite.execSQL(entity["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity["indices"]?.jsonArray?.forEach { index ->
                    sqlite.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach { sqlite.execSQL(it.jsonPrimitive.content) }
            sqlite.execSQL(
                "INSERT INTO route_history (originLabel, originLatitude, originLongitude, destinationLabel, " +
                    "destinationLatitude, destinationLongitude, mode, distanceMeters, durationSeconds, geometry, createdAt) " +
                    "VALUES ('Вокзал', 37.55, 126.97, 'Мэрия', 37.57, 126.99, 'car', 1988.0, 154.0, NULL, 1758790800000)",
            )
            sqlite.version = 1
        } finally {
            sqlite.close()
        }
    }
}
