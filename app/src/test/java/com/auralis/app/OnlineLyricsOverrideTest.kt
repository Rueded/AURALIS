package com.auralis.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnlineLyricsOverrideTest {

    @Test
    fun manualSelectionBeatsLocalSidecarLrcAndPersistsUntilCleared() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = File(context.cacheDir, "override_test_${System.nanoTime()}").apply { mkdirs() }
        val audioFile = File(tempDir, "song.flac").apply { writeText("stub") }
        val sidecarLrc = File(tempDir, "song.lrc").apply {
            writeText("[00:10.00]Local line without translation\n")
        }
        val audioPath = audioFile.absolutePath
        try {
            val manualRaw = "[00:10.00]Original online line\n[00:10.00]Translated online line\n"
            val manualLines = LrcParser.parseRaw(manualRaw)
            val manualRes = LyricsResult(manualLines, LyricsSource.NETEASE, manualRaw)

            OnlineLyricsRepository.updateCacheMemoryAndDisk(audioPath, manualRes, context, markManual = true)
            assertTrue(OnlineLyricsRepository.hasManualOverride(audioPath, context))

            // Simulate reopening FullScreenPlayer / app restart via disk lookup in getLyrics
            val loaded = OnlineLyricsRepository.getLyrics(
                audioPath = audioPath,
                title = "song",
                artist = "artist",
                context = context,
                durationMs = 180_000L
            )
            assertEquals(LyricsSource.NETEASE, loaded.source)
            assertEquals("Original online line", loaded.lines.first().text)
            assertEquals("Translated online line", loaded.lines.first().translation)

            // Clearing cache removes the manual override so local sidecar takes back priority
            OnlineLyricsRepository.clearCache(audioPath, context)
            assertFalse(OnlineLyricsRepository.hasManualOverride(audioPath, context))
            val reverted = OnlineLyricsRepository.getLyrics(
                audioPath = audioPath,
                title = "song",
                artist = "artist",
                context = context,
                durationMs = 180_000L
            )
            assertEquals(LyricsSource.LOCAL, reverted.source)
            assertEquals("Local line without translation", reverted.lines.first().text)
        } finally {
            OnlineLyricsRepository.clearCache(audioPath, context)
            sidecarLrc.delete()
            audioFile.delete()
            tempDir.delete()
        }
    }
}
