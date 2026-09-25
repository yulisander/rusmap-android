package com.alex.rusmap.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Explicit schema migrations (schemas are exported to app/schemas and verified in tests). */
object Migrations {
    /** v2: route history remembers intermediate points. Existing rows get an empty list. */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE route_history ADD COLUMN viaJson TEXT NOT NULL DEFAULT '[]'")
        }
    }

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2)
}
