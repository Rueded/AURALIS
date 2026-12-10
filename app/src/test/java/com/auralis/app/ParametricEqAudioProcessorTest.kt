package com.auralis.app

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParametricEqAudioProcessorTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ParametricEqEngine.setReplayGainOffsetDb(context, 0f)
        ParametricEqEngine.setBypassed(false, context)
        ParametricEqEngine.saveSettings(
            context,
            enabled = false,
            gainsDb = List(ParametricEqEngine.BAND_FREQS_HZ.size) { 0f },
            preampDb = 0f
        )
    }

    private fun measureRmsFloat(buffer: ByteBuffer): Double {
        val dup = buffer.duplicate().order(ByteOrder.nativeOrder())
        var sumSq = 0.0
        var count = 0
        while (dup.remaining() >= 4) {
            val s = dup.float.toDouble()
            sumSq += s * s
            count++
        }
        return if (count > 0) sqrt(sumSq / count) else 0.0
    }

    private fun buildStereoSineFloat(freqHz: Double, sampleRate: Int, frames: Int, amplitude: Float): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val v = (amplitude * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat()
            buf.putFloat(v)
            buf.putFloat(v)
        }
        buf.flip()
        return buf
    }

    @Test
    fun biquadBoostAndCutShape1kSineAtHighSampleRate() {
        val flatGains = MutableList(ParametricEqEngine.BAND_FREQS_HZ.size) { 0f }
        // Index 5 = 1000 Hz
        flatGains[5] = 6f
        ParametricEqEngine.saveSettings(context, enabled = true, gainsDb = flatGains, preampDb = 0f)

        val processor = ParametricEqAudioProcessor()
        val fmt96k = AudioProcessor.AudioFormat(96000, 2, C.ENCODING_PCM_FLOAT)
        processor.configure(fmt96k)
        processor.flush()
        assertTrue(processor.isActive)

        val input = buildStereoSineFloat(freqHz = 1000.0, sampleRate = 96000, frames = 4800, amplitude = 0.25f)
        val inputRms = measureRmsFloat(input)
        processor.queueInput(input)
        val outBoost = processor.output
        val boostRms = measureRmsFloat(outBoost)
        // +6 dB should roughly double amplitude (~1.7x - 2.2x after settling)
        assertTrue("Expected boosted RMS ($boostRms) > 1.5x input RMS ($inputRms)", boostRms > inputRms * 1.5)

        // Now test -6 dB attenuation live without re-configure
        flatGains[5] = -6f
        ParametricEqEngine.applyLiveIfAttached(true, flatGains, preampDb = 0f)
        processor.flush()
        val input2 = buildStereoSineFloat(freqHz = 1000.0, sampleRate = 96000, frames = 4800, amplitude = 0.25f)
        processor.queueInput(input2)
        val cutRms = measureRmsFloat(processor.output)
        assertTrue("Expected cut RMS ($cutRms) < 0.7x input RMS ($inputRms)", cutRms < inputRms * 0.7)

        processor.reset()
        assertFalse(processor.isActive)
    }

    @Test
    fun softLimiterPreventsOverflowOnHeavyBassBoostPcm16() {
        val gains = MutableList(ParametricEqEngine.BAND_FREQS_HZ.size) { 0f }
        gains[0] = 15f // +15 dB at 31 Hz
        gains[1] = 12f // +12 dB at 62 Hz
        ParametricEqEngine.saveSettings(context, enabled = true, gainsDb = gains, preampDb = 0f)

        val processor = ParametricEqAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        val frames = 2400
        val buf = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val s = (28000.0 * sin(2.0 * PI * 45.0 * i / 48000.0)).toInt().toShort()
            buf.putShort(s)
            buf.putShort(s)
        }
        buf.flip()
        processor.queueInput(buf)
        val out = processor.output
        assertEquals(frames * 4, out.remaining())
        // Ensure sample amplitude stayed within valid 16-bit non-clipping envelope
        var peakAbs = 0
        while (out.remaining() >= 2) {
            val v = abs(out.short.toInt())
            if (v > peakAbs) peakAbs = v
        }
        assertTrue(peakAbs in 28000..32767)
        processor.reset()
    }

    @Test
    fun bypassedWhenDirectOrBitPerfectActive() {
        val gains = MutableList(ParametricEqEngine.BAND_FREQS_HZ.size) { 4f }
        ParametricEqEngine.saveSettings(context, enabled = true, gainsDb = gains, preampDb = 0f)
        ParametricEqEngine.setBypassed(true, context)

        val processor = ParametricEqAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(96000, 2, C.ENCODING_PCM_24BIT))
        processor.flush()
        assertFalse(processor.isActive)
        processor.reset()
    }

    @Test
    fun processesBigEndianDirectByteBufferFromMediaCodecWithoutNoise() {
        val gains = MutableList(ParametricEqEngine.BAND_FREQS_HZ.size) { 0f }
        gains[5] = 3f
        ParametricEqEngine.saveSettings(context, enabled = true, gainsDb = gains, preampDb = 0f)

        val processor = ParametricEqAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        assertTrue(processor.isActive)

        // Simulate MediaCodec output buffer: LITTLE_ENDIAN PCM payload inside a BIG_ENDIAN ByteBuffer wrapper
        val frames = 1024
        val rawBytes = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val s = (12000.0 * sin(2.0 * PI * 1000.0 * i / 48000.0)).toInt().toShort()
            rawBytes.putShort(s)
            rawBytes.putShort(s)
        }
        rawBytes.flip()
        val bigEndianView = rawBytes.duplicate().order(ByteOrder.BIG_ENDIAN)

        processor.queueInput(bigEndianView)
        val out = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        var maxDelta = 0
        var prev = 0
        while (out.remaining() >= 4) {
            val sample = out.short.toInt()
            out.short // R
            val delta = abs(sample - prev)
            if (delta > maxDelta) maxDelta = delta
            prev = sample
        }
        // Smooth 1kHz sine @ 48kHz has small inter-sample step (~2500 max), whereas byte-swapped noise jumps >25000
        assertTrue("Expected smooth waveform, got max sample jump=$maxDelta", maxDelta < 6000)
        processor.reset()
    }

    @Test
    fun passthroughToggleWithoutReconfigureAppliesEqLiveZeroPause() {
        ParametricEqEngine.saveSettings(
            context,
            enabled = false,
            gainsDb = List(ParametricEqEngine.BAND_FREQS_HZ.size) { 0f },
            preampDb = 0f
        )
        val processor = ParametricEqAudioProcessor()
        val fmt = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)
        val outFmt = processor.configure(fmt)
        processor.flush()
        assertEquals(48000, outFmt.sampleRate)
        assertTrue(processor.isActive)

        // Disabled -> bit-exact passthrough
        val raw = ByteBuffer.allocateDirect(400).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 100) {
            val s = (10000.0 * sin(2.0 * PI * 1000.0 * i / 48000.0)).toInt().toShort()
            raw.putShort(s)
            raw.putShort(s)
        }
        raw.flip()
        processor.queueInput(raw.duplicate().order(ByteOrder.LITTLE_ENDIAN))
        val passOut = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(raw.getShort(20), passOut.getShort(20))

        // Turning EQ ON live updates output immediately with zero re-configure needed
        val boosted = MutableList(ParametricEqEngine.BAND_FREQS_HZ.size) { 0f }
        boosted[5] = 6f
        ParametricEqEngine.applyLiveIfAttached(true, boosted, preampDb = 0f)
        processor.queueInput(raw.duplicate().order(ByteOrder.LITTLE_ENDIAN))
        val eqOut = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertTrue(abs(eqOut.getShort(40).toInt()) != abs(raw.getShort(40).toInt()))
        processor.reset()
    }

    @Test
    fun crossfadeSlotsIsolateReplayGain() {
        val procOut = ParametricEqAudioProcessor(playerSlot = 0)
        val procIn = ParametricEqAudioProcessor(playerSlot = 1)
        val fmt = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT)
        procOut.configure(fmt); procOut.flush()
        procIn.configure(fmt); procIn.flush()

        ParametricEqEngine.setReplayGainOffsetDb(context, 0f, playerSlot = 0)
        ParametricEqEngine.setReplayGainOffsetDb(context, -8f, playerSlot = 1)

        val inputOut = buildStereoSineFloat(freqHz = 1000.0, sampleRate = 48000, frames = 4800, amplitude = 0.5f)
        val inputIn = buildStereoSineFloat(freqHz = 1000.0, sampleRate = 48000, frames = 4800, amplitude = 0.5f)
        val baselineRms = measureRmsFloat(inputOut)

        procOut.queueInput(inputOut)
        val outRms = measureRmsFloat(procOut.output)
        procIn.queueInput(inputIn)
        val inRms = measureRmsFloat(procIn.output)

        // Slot 0 (fading out track) must stay unaffected near 0 dB while Slot 1 gets attenuated by -8 dB
        assertTrue("Expected outgoing slot0 RMS ($outRms) ~= input ($baselineRms)", outRms > baselineRms * 0.92)
        assertTrue("Expected incoming slot1 RMS ($inRms) attenuated below half of baseline ($baselineRms)", inRms < baselineRms * 0.55)
        procOut.reset()
        procIn.reset()
    }
}
