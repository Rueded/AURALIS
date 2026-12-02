package com.auralis.app

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppDatabaseMigrationTest {

    @Test
    fun exportedSchemaV7ExistsAndDeclaresAllEntities() {
        val stream = javaClass.classLoader?.getResourceAsStream("com.auralis.app.AppDatabase/7.json")
            ?: File("schemas/com.auralis.app.AppDatabase/7.json").takeIf { it.exists() }?.inputStream()
            ?: File("app/schemas/com.auralis.app.AppDatabase/7.json").inputStream()
        val schemaText = stream.bufferedReader().use { it.readText() }
        assertTrue(schemaText.contains("\"tableName\": \"songs\""))
        assertTrue(schemaText.contains("\"tableName\": \"play_history\""))
        assertTrue(schemaText.contains("\"tableName\": \"playlists\""))
        assertTrue(schemaText.contains("\"tableName\": \"playlist_songs\""))
        assertTrue(schemaText.contains("\"tableName\": \"eq_presets\""))
        assertTrue(schemaText.contains("\"columnName\": \"cuePath\""))
    }

    @Test
    fun legacyV5DatabaseMigratesToV7PreservingTracks() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_test_v5_to_v7.db"
        ctx.deleteDatabase(dbName)

        // Create legacy v5 database with minimal pre-v6 `songs` table
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(ctx)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE `songs` (
                            `data` TEXT NOT NULL,
                            `id` INTEGER NOT NULL,
                            `title` TEXT NOT NULL,
                            `artist` TEXT NOT NULL,
                            `duration` INTEGER NOT NULL,
                            PRIMARY KEY(`data`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        "INSERT INTO `songs` (`data`, `id`, `title`, `artist`, `duration`) VALUES ('/music/legacy.flac', 42, 'Legacy Song', 'Artist', 180000)"
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()

        FrameworkSQLiteOpenHelperFactory().create(helperConfig).use { helper ->
            helper.writableDatabase.use { db ->
                assertEquals(5, db.version)
            }
        }

        // Open with Room v7 + ALL_MIGRATIONS -> validates full v7 schema & data preservation
        val roomDb = Room.databaseBuilder(ctx, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val songs = roomDb.songDao().getAllSongs().first()
            assertEquals(1, songs.size)
            assertEquals("/music/legacy.flac", songs[0].data)
            assertEquals("Legacy Song", songs[0].title)
            assertEquals(16, songs[0].bitDepth)
            assertEquals(44100, songs[0].samplingRate)

            // Verify newly migrated tables work cleanly
            val playlistId = roomDb.songDao().createPlaylist(Playlist(name = "Migrated"))
            assertTrue(playlistId > 0)
        } finally {
            roomDb.close()
            File(ctx.getDatabasePath(dbName).path).delete()
        }
    }
}
