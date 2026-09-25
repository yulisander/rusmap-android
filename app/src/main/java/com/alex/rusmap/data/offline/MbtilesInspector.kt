package com.alex.rusmap.data.offline

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.alex.rusmap.core.domain.offline.MbtilesFacts
import java.io.File

/**
 * Reads the facts [com.alex.rusmap.core.data.offline.MbtilesValidator] needs from an MBTiles (SQLite) file. The file is
 * opened read-only with fixed queries; only small, bounded amounts of metadata and a single tile prefix are read.
 */
object MbtilesInspector {
    private const val MAX_METADATA_ROWS = 200
    private const val MAX_VALUE_CHARS = 2_000_000
    private const val SAMPLE_BYTES = 16

    /** Returns null when the file is not a readable SQLite database. */
    fun inspect(file: File, fallbackName: String): MbtilesFacts? {
        val db = try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        } catch (_: SQLiteException) {
            return null
        }
        return try {
            val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type IN ('table','view')", null).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(0)) }
            }
            val metadata = if ("metadata" in tables) {
                db.rawQuery("SELECT name, value FROM metadata LIMIT $MAX_METADATA_ROWS", null).use { c ->
                    buildMap {
                        while (c.moveToNext()) {
                            val name = c.getString(0) ?: continue
                            val value = c.getString(1) ?: continue
                            if (value.length <= MAX_VALUE_CHARS) put(name.trim().lowercase(), value)
                        }
                    }
                }
            } else {
                emptyMap()
            }
            val hasTiles = "tiles" in tables
            val sample = if (hasTiles) {
                db.rawQuery("SELECT substr(tile_data, 1, $SAMPLE_BYTES) FROM tiles LIMIT 1", null).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
            } else {
                null
            }
            val zooms = if (hasTiles && (metadata["minzoom"] == null || metadata["maxzoom"] == null)) {
                db.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { c ->
                    if (c.moveToFirst() && !c.isNull(0) && !c.isNull(1)) c.getInt(0)..c.getInt(1) else null
                }
            } else {
                null
            }
            MbtilesFacts(metadata, hasTiles, zooms, sample, file.length(), fallbackName)
        } catch (_: SQLiteException) {
            null
        } finally {
            db.close()
        }
    }
}
