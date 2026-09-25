package com.alex.rusmap.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        FavoriteGroupEntity::class,
        FavoritePlaceEntity::class,
        ShortcutEntity::class,
        SearchHistoryEntity::class,
        RouteHistoryEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class RusMapDatabase : RoomDatabase() {
    abstract fun favoritesDao(): FavoritesDao
    abstract fun shortcutsDao(): ShortcutsDao
    abstract fun historyDao(): HistoryDao

    companion object {
        const val NAME = "rusmap.db"

        fun build(context: Context): RusMapDatabase =
            Room.databaseBuilder(context.applicationContext, RusMapDatabase::class.java, NAME)
                .addMigrations(*Migrations.ALL)
                .build()
    }
}
