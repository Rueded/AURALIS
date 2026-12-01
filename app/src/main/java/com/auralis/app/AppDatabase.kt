package com.auralis.app

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ Song::class, PlayHistory::class, Playlist::class, PlaylistSong::class, EqPreset::class ],
    version = 7,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun songDao(): SongDao
    abstract fun eqPresetDao(): EqPresetDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private fun migrateToV6(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `play_history` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `songPath` TEXT NOT NULL,
                    `timestamp` INTEGER NOT NULL,
                    `durationListened` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlists` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlist_songs` (
                    `playlistId` INTEGER NOT NULL,
                    `songPath` TEXT NOT NULL,
                    PRIMARY KEY(`playlistId`, `songPath`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `eq_presets` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `bandLevels` TEXT NOT NULL
                )
                """.trimIndent()
            )

            val cols = HashSet<String>()
            db.query("PRAGMA table_info(`songs`)").use { c ->
                val nameIdx = c.getColumnIndex("name")
                while (c.moveToNext()) {
                    if (nameIdx >= 0) cols.add(c.getString(nameIdx))
                }
            }
            if ("size" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `size` INTEGER NOT NULL DEFAULT 0")
            if ("dateModified" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `dateModified` INTEGER NOT NULL DEFAULT 0")
            if ("albumId" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `albumId` INTEGER NOT NULL DEFAULT 0")
            if ("album" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `album` TEXT NOT NULL DEFAULT '未知专辑'")
            if ("isFavorite" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `isFavorite` INTEGER NOT NULL DEFAULT 0")
            if ("playCount" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `playCount` INTEGER NOT NULL DEFAULT 0")
            if ("lastPlayed" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `lastPlayed` INTEGER NOT NULL DEFAULT 0")
            if ("replayGain" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `replayGain` REAL NOT NULL DEFAULT 0")
            if ("albumReplayGain" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `albumReplayGain` REAL NOT NULL DEFAULT 0")
            if ("trackNumber" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `trackNumber` INTEGER NOT NULL DEFAULT 0")
            if ("discNumber" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `discNumber` INTEGER NOT NULL DEFAULT 1")
            if ("bitDepth" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `bitDepth` INTEGER NOT NULL DEFAULT 16")
            if ("samplingRate" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `samplingRate` INTEGER NOT NULL DEFAULT 44100")
            if ("startMs" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `startMs` INTEGER NOT NULL DEFAULT 0")
            if ("endMs" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `endMs` INTEGER NOT NULL DEFAULT 0")
            if ("cuePath" !in cols) db.execSQL("ALTER TABLE `songs` ADD COLUMN `cuePath` TEXT NOT NULL DEFAULT ''")
        }

        private fun migrationFrom(startVersion: Int) = object : Migration(startVersion, 7) {
            override fun migrate(db: SupportSQLiteDatabase) = migrateToV6(db)
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            migrationFrom(1),
            migrationFrom(2),
            migrationFrom(3),
            migrationFrom(4),
            migrationFrom(5),
            migrationFrom(6)
        )

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "music_library_db"
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
