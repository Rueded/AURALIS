package com.auralis.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoverArtCacheTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CoverArtCache.invalidateAll(context)
    }

    @After
    fun tearDown() {
        CoverArtCache.invalidateAll(context)
    }

    @Test
    fun identicalAlbumCoversDeduplicateToSingleBlobOnDisk() {
        val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(32, 96, 180))
        }
        val tracks = (1..5).map { "/storage/emulated/0/Music/AlbumA/0$it.flac" }
        tracks.forEach { path ->
            CoverArtCache.saveThumb(context, path, bmp)
        }

        val blobsDir = File(context.filesDir, "covers/blobs")
        val thumbBlobs = blobsDir.listFiles()?.filter { it.name.endsWith("_t.webp") }.orEmpty()
        assertEquals(1, thumbBlobs.size)

        // All 5 track paths resolve cleanly to the deduplicated thumbnail
        tracks.forEach { path ->
            assertNotNull(CoverArtCache.loadThumb(context, path))
        }

        // Invalidating one track must not break sibling tracks sharing the same album cover blob
        CoverArtCache.invalidate(context, tracks.first())
        assertNull(CoverArtCache.loadThumb(context, tracks.first()))
        assertNotNull(CoverArtCache.loadThumb(context, tracks[1]))
    }
}
