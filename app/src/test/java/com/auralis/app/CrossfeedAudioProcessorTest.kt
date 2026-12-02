package com.auralis.app

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CrossfeedAudioProcessorTest {

    @Test
    fun bs2bBleedsDelayedLeftImpulseIntoRightChannel() {
        CrossfeedEngine.updateRuntime(enabled = true, preset = CrossfeedPreset.BS2B, angleDeg = 60f, bypassed = false)
        val proc = CrossfeedAudioProcessor()
        proc.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
        proc.flush()
        assertTrue(proc.isActive())

        val frames = 64
        val inBuf = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            // Left channel impulse step, Right channel silent
            inBuf.putFloat(if (i < 16) 0.8f else 0f)
            inBuf.putFloat(0f)
        }
        inBuf.flip()
        proc.queueInput(inBuf)

        val outBuf = proc.output
        var maxRightBleed = 0f
        for (i in 0 until frames) {
            outBuf.float // L
            val r = outBuf.float // R
            if (r > maxRightBleed) maxRightBleed = r
        }
        assertTrue("Expected crossfeed bleed into right channel, got $maxRightBleed", maxRightBleed > 0.01f)
    }

    @Test
    fun directBypassAndDisabledDeactivateCrossfeedCleanly() {
        CrossfeedEngine.updateRuntime(enabled = false, preset = CrossfeedPreset.BS2B, angleDeg = 60f, bypassed = false)
        val proc = CrossfeedAudioProcessor()
        proc.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        assertFalse(proc.isActive())

        CrossfeedEngine.updateRuntime(enabled = true, preset = CrossfeedPreset.BS2B, angleDeg = 60f, bypassed = true)
        proc.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        assertFalse(proc.isActive())
    }

    @Test
    fun speaker180DegreesProducesZeroContralateralBleed() {
        CrossfeedEngine.updateRuntime(enabled = true, preset = CrossfeedPreset.SPEAKER, angleDeg = 180f, bypassed = false)
        val proc = CrossfeedAudioProcessor()
        proc.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
        proc.flush()

        val inBuf = ByteBuffer.allocateDirect(32 * 8).order(ByteOrder.nativeOrder())
        repeat(32) {
            inBuf.putFloat(0.6f)
            inBuf.putFloat(0f)
        }
        inBuf.flip()
        proc.queueInput(inBuf)
        val out = proc.output
        repeat(32) {
            out.float
            assertEquals(0f, out.float, 1e-6f)
        }
    }
}
