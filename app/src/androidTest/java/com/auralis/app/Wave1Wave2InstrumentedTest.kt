package com.auralis.app

import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class Wave1Wave2InstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @OptIn(UnstableApi::class)
    @Test
    fun testRealDeviceDsd64ExoPlayerAudioTrackPlayback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dsfFile = File(context.cacheDir, "auralis_device_dsd64_test.dsf")
        try {
            // Generate valid 2.0s DSD64 stereo DSF clip (2.8224 MHz = 352800 B/s per ch -> 172 blocks * 4096 bytes)
            val blockSize = 4096
            val channels = 2
            val blocks = 172
            val dataBytes = blocks * blockSize * channels
            val sampleRate = 2_822_400
            val samplesPerCh = blocks * blockSize * 8L
            val headerSize = 28 + 52 + 12
            val buf = ByteBuffer.allocate(headerSize + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.put("DSD ".toByteArray(Charsets.US_ASCII))
            buf.putLong(28L)
            buf.putLong((headerSize + dataBytes).toLong())
            buf.putLong(0L)
            buf.put("fmt ".toByteArray(Charsets.US_ASCII))
            buf.putLong(52L)
            buf.putInt(1); buf.putInt(0); buf.putInt(2); buf.putInt(channels)
            buf.putInt(sampleRate); buf.putInt(1); buf.putLong(samplesPerCh)
            buf.putInt(blockSize); buf.putInt(0)
            buf.put("data".toByteArray(Charsets.US_ASCII))
            buf.putLong((12 + dataBytes).toLong())
            // Alternating 0x55 zero-crossing DSD noise-shaped pattern
            for (i in 0 until dataBytes) buf.put(if ((i and 1) == 0) 0x55.toByte() else 0xAA.toByte())
            dsfFile.writeBytes(buf.array())

            val readyLatch = CountDownLatch(1)
            val errorRef = AtomicReference<PlaybackException?>(null)
            val renderInfoRef = AtomicReference<DsdRenderInfo?>(null)
            val playerRef = AtomicReference<ExoPlayer?>(null)
            val inst = InstrumentationRegistry.getInstrumentation()

            inst.runOnMainSync {
                val rf = object : DefaultRenderersFactory(context) {
                    override fun buildAudioSink(
                        ctx: ContextAlias,
                        enableFloatOutput: Boolean,
                        enableAudioOutputPlaybackParams: Boolean
                    ): AudioSink = DefaultAudioSink.Builder(ctx)
                        .setEnableFloatOutput(false)
                        .setEnableAudioTrackPlaybackParams(false)
                        .build()

                    override fun buildAudioRenderers(
                        ctx: ContextAlias,
                        extensionRendererMode: Int,
                        mediaCodecSelector: MediaCodecSelector,
                        enableDecoderFallback: Boolean,
                        audioSink: AudioSink,
                        eventHandler: Handler,
                        eventListener: AudioRendererEventListener,
                        out: ArrayList<Renderer>
                    ) {
                        super.buildAudioRenderers(
                            ctx, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                            audioSink, eventHandler, eventListener, out
                        )
                        out.add(
                            DsdAudioRenderer(
                                eventHandler = eventHandler,
                                eventListener = eventListener,
                                audioSink = audioSink,
                                dsdModeProvider = { DsdOutputMode.PCM },
                                isBitPerfectDoPReady = { false },
                                onRenderInfoChanged = { info -> if (info.active) renderInfoRef.set(info) }
                            )
                        )
                    }
                }
                val ef = object : ExtractorsFactory {
                    private val base = DefaultExtractorsFactory()
                    override fun createExtractors(): Array<Extractor> = base.createExtractors() + DsdExtractor()
                    override fun createExtractors(
                        uri: Uri,
                        responseHeaders: MutableMap<String, MutableList<String>>
                    ): Array<Extractor> = base.createExtractors(uri, responseHeaders) + DsdExtractor()
                }
                val attrs = AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build()
                val p = ExoPlayer.Builder(context, rf)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(context, ef))
                    .setAudioAttributes(attrs, true)
                    .build()
                p.volume = 0.01f // quiet during test
                p.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) readyLatch.countDown()
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        errorRef.set(error)
                        readyLatch.countDown()
                    }
                })
                p.setMediaItem(MediaItem.fromUri(Uri.fromFile(dsfFile)))
                p.prepare()
                p.playWhenReady = true
                playerRef.set(p)
            }

            assertTrue("Timed out waiting for ExoPlayer DSD STATE_READY", readyLatch.await(10, TimeUnit.SECONDS))
            assertNull("Unexpected ExoPlayer DSD error: ${errorRef.get()}", errorRef.get())

            // Poll up to 2.5s for AudioTrack / BT A2DP position advancement
            var durationMs = 0L
            var posBeforeSeek = 0L
            var posAfterSeek = 0L
            val pollDeadline = System.currentTimeMillis() + 2500L
            while (System.currentTimeMillis() < pollDeadline) {
                Thread.sleep(250)
                inst.runOnMainSync {
                    val p = playerRef.get()!!
                    durationMs = p.duration
                    posBeforeSeek = p.currentPosition
                }
                if (posBeforeSeek > 100L) break
            }
            inst.runOnMainSync {
                playerRef.get()!!.seekTo(900L)
            }
            Thread.sleep(500)
            inst.runOnMainSync {
                val p = playerRef.get()!!
                posAfterSeek = p.currentPosition
                p.release()
            }

            val info = renderInfoRef.get()
            assertNotNull("DsdRenderInfo must be reported on Android device", info)
            assertEquals(2_822_400, info!!.dsdSampleRate)
            assertTrue("Unexpected DSD PCM rate ${info.outputSampleRate}", info.outputSampleRate in listOf(44_100, 88_200, 176_400))
            assertTrue("DSD duration should be >= 1800ms, was $durationMs", durationMs >= 1800L)
            assertTrue("Playback position did not advance on device AudioTrack ($posBeforeSeek)", posBeforeSeek > 100L)
            assertTrue("Seek failed to move position past 850ms ($posAfterSeek)", posAfterSeek >= 850L)
        } finally {
            dsfFile.delete()
        }
    }

    @Test
    fun testHomeAndSettingsWave1Wave2UiFlow() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val grantPerm = if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.Manifest.permission.READ_MEDIA_AUDIO
        } else {
            android.Manifest.permission.READ_EXTERNAL_STORAGE
        }
        inst.uiAutomation.executeShellCommand("pm grant com.auralis.app $grantPerm").close()
        composeRule.activityRule.scenario.onActivity { it.recreate() }
        composeRule.waitForIdle()
        val ctx = composeRule.activity
        composeRule.waitForIdle()
        // Verify home header & Wave 1 action bar
        composeRule.onAllNodesWithText("AURALIS").onFirst().assertIsDisplayed()
        val playAllText = ctx.getString(R.string.action_play_all)
        val shuffleAllText = ctx.getString(R.string.action_shuffle_all)
        if (composeRule.onAllNodesWithText(playAllText).fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onAllNodesWithText(playAllText).onFirst().assertIsDisplayed()
            composeRule.onAllNodesWithText(shuffleAllText).onFirst().assertIsDisplayed()
        }

        // Probe device Offload support & AudioManager routing on physical device first
        val mp3Fmt = android.media.AudioFormat.Builder()
            .setEncoding(android.media.AudioFormat.ENCODING_MP3)
            .setSampleRate(44100)
            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val attr = android.media.AudioAttributes.Builder()
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .build()
        val directMp3 = if (android.os.Build.VERSION.SDK_INT >= 33) android.media.AudioManager.getDirectPlaybackSupport(mp3Fmt, attr) else -1
        val isOffloadMp3 = android.media.AudioManager.isOffloadedPlaybackSupported(mp3Fmt, attr)
        val diag = PlaybackService.instance?.inspectOutputDiagnostics()
        android.util.Log.i(
            "Auralis-Offload",
            "PROBE directMp3=$directMp3 isOffloadMp3=$isOffloadMp3 device=${diag?.outputDeviceName}(${diag?.outputDeviceTypeLabel}) offloadReq=${diag?.offloadRequested} hwActive=${diag?.offloadHardwareActive} codecOk=${diag?.offloadCodecSupported}"
        )

        // Navigate to Albums tab & test tab-adaptive Sort options
        val albumsTab = ctx.getString(R.string.tab_albums)
        if (composeRule.onAllNodesWithText(albumsTab).fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onAllNodesWithText(albumsTab).onFirst().performClick()
            composeRule.mainClock.advanceTimeBy(450)
            composeRule.waitForIdle()
            val sortDesc = ctx.getString(R.string.action_sort)
            if (composeRule.onAllNodesWithContentDescription(sortDesc).fetchSemanticsNodes().isNotEmpty()) {
                composeRule.onNodeWithContentDescription(sortDesc).performClick()
                composeRule.waitForIdle()
                val songCountSort = ctx.getString(R.string.sort_by_song_count)
                composeRule.waitUntil(3000) {
                    composeRule.onAllNodesWithText(songCountSort).fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onAllNodesWithText(songCountSort).onFirst().assertIsDisplayed()
                composeRule.onAllNodesWithText(ctx.getString(R.string.sort_by_album)).onFirst().performClick()
                composeRule.waitForIdle()
            }
        }

        // Navigate to History tab to verify upgraded HistoryScreen renders cleanly
        val historyTab = ctx.getString(R.string.tab_history)
        if (composeRule.onAllNodesWithText(historyTab).fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onAllNodesWithText(historyTab).onFirst().performClick()
            composeRule.waitForIdle()
        }

        // Navigate to Settings -> Audio -> Verify Wave 2 DSD & PCM options
        val settingsDesc = ctx.getString(R.string.action_settings)
        composeRule.onNodeWithContentDescription(settingsDesc).performClick()
        composeRule.waitForIdle()

        val audioHubTitle = ctx.getString(R.string.settings_section_audio_quality)
        composeRule.onAllNodesWithText(audioHubTitle).onFirst().performClick()
        composeRule.waitForIdle()

        val dsdTitle = ctx.getString(R.string.dsd_output_mode_title)
        val pcmTitle = ctx.getString(R.string.pcm_precision_title)
        composeRule.onAllNodesWithText(dsdTitle).onFirst().assertIsDisplayed()
        composeRule.onAllNodesWithText(pcmTitle).onFirst().assertIsDisplayed()
    }
}

private typealias ContextAlias = android.content.Context
