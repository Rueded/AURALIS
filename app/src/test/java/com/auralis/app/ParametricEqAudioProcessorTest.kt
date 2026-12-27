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

    private fun drainAll(processor: AudioProcessor, input: ByteBuffer): ByteBuffer {
        val total = ByteBuffer.allocateDirect(input.remaining()).order(ByteOrder.LITTLE_ENDIAN)
        while (input.hasRemaining()) {
            val before = input.remaining()
            processor.queueInput(input)
            val chunk = processor.output.order(ByteOrder.LITTLE_ENDIAN)
            if (chunk.hasRemaining()) total.put(chunk)
            if (input.remaining() == before) break
        }
        total.flip()
        return total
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
        val outBoost = drainAll(processor, input)
        val boostRms = measureRmsFloat(outBoost)
        // +6 dB should roughly double amplitude (~1.7x - 2.2x after settling)
        assertTrue("Expected boosted RMS ($boostRms) > 1.5x input RMS ($inputRms)", boostRms > inputRms * 1.5)

        // Now test -6 dB attenuation live without re-configure
        flatGains[5] = -6f
        ParametricEqEngine.applyLiveIfAttached(true, flatGains, preampDb = 0f)
        processor.flush()
        val input2 = buildStereoSineFloat(freqHz = 1000.0, sampleRate = 96000, frames = 4800, amplitude = 0.25f)
        val cutRms = measureRmsFloat(drainAll(processor, input2))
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
        val out = drainAll(processor, buf)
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

        val out = drainAll(processor, bigEndianView).order(ByteOrder.LITTLE_ENDIAN)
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

        val outRms = measureRmsFloat(drainAll(procOut, inputOut))
        val inRms = measureRmsFloat(drainAll(procIn, inputIn))

        // Slot 0 (fading out track) must stay unaffected near 0 dB while Slot 1 gets attenuated by -8 dB
        assertTrue("Expected outgoing slot0 RMS ($outRms) ~= input ($baselineRms)", outRms > baselineRms * 0.92)
        assertTrue("Expected incoming slot1 RMS ($inRms) attenuated below half of baseline ($baselineRms)", inRms < baselineRms * 0.55)
        procOut.reset()
        procIn.reset()
    }

    @Test
    fun microChunkingAppliesLiveEqChangeMidFlacBlock() {
        val flatGains = MutableList(ParametricEqEngine.BAND_FREQS_HZ.size) { 0f }
        ParametricEqEngine.saveSettings(context, enabled = true, gainsDb = flatGains, preampDb = 0f)

        val processor = ParametricEqAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
        processor.flush()

        // Simulate a large 8192-frame (~170ms) lossless FLAC block arriving in one ByteBuffer
        val block = buildStereoSineFloat(freqHz = 1000.0, sampleRate = 48000, frames = 8192, amplitude = 0.25f)
        processor.queueInput(block)
        val firstChunk = processor.output
        val firstRms = measureRmsFloat(firstChunk)
        // Must consume only a ~10ms micro-chunk (500 frames @ 48kHz), leaving the rest untouched for live EQ updates
        assertEquals(500 * 8, firstChunk.remaining())
        assertTrue("Remaining frames must stay unprocessed in inputBuffer", block.remaining() > 7000 * 8)

        // User drags 1kHz slider +9 dB mid-block — next micro-chunk must immediately pick up the boost
        flatGains[5] = 9f
        ParametricEqEngine.applyLiveIfAttached(true, flatGains, preampDb = 0f)
        processor.queueInput(block)
        val secondChunk = processor.output
        val secondRms = measureRmsFloat(secondChunk)
        assertTrue("Expected immediate boost on next 10ms slice: first=$firstRms second=$secondRms", secondRms > firstRms * 1.8)
        processor.reset()
    }

    @Test
    fun parseAutoEqPreservesExactArbitraryFiltersAndExecutesHighQNotch() {
        val raw = """
            Preamp: -2.0 dB
            Filter 1: ON PK Fc 3700 Hz Gain -10.0 dB Q 6.00
            Filter 2: ON LS Fc 105 Hz Gain 3.0 dB Q 0.71
        """.trimIndent()
        val parsed = ParametricEqEngine.parseAutoEqText(raw, "ExactTest")
        assertTrue(parsed != null)
        assertEquals(2, parsed!!.exactFilters.size)
        assertEquals(3700f, parsed.exactFilters[0].freqHz, 0.1f)
        assertEquals(6.0f, parsed.exactFilters[0].q, 0.01f)
        assertEquals("LS", parsed.exactFilters[1].type)

        ParametricEqEngine.saveSettings(context, enabled = true, gainsDb = List(10) { 0f }, preampDb = 0f)
        ParametricEqEngine.saveExactFilters(context, listOf(parsed.exactFilters[0]))

        val procNotch = ParametricEqAudioProcessor()
        procNotch.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
        procNotch.flush()

        val in3700 = buildStereoSineFloat(3700.0, 48000, 4800, 0.3f)
        val rmsIn3700 = measureRmsFloat(in3700)
        val rmsOut3700 = measureRmsFloat(drainAll(procNotch, in3700))

        procNotch.flush()
        val in1000 = buildStereoSineFloat(1000.0, 48000, 4800, 0.3f)
        val rmsIn1000 = measureRmsFloat(in1000)
        val rmsOut1000 = measureRmsFloat(drainAll(procNotch, in1000))

        assertTrue("Expected 3700Hz notch attenuation: in=$rmsIn3700 out=$rmsOut3700", rmsOut3700 < rmsIn3700 * 0.50)
        assertTrue("Expected 1000Hz untouched: in=$rmsIn1000 out=$rmsOut1000", rmsOut1000 > rmsIn1000 * 0.90)

        ParametricEqEngine.clearExactFilters(context)
        procNotch.reset()
    }

    @Test
    fun channelBalanceAndMonoMixWorkWithoutClipping() {
        ParametricEqEngine.saveSettings(context, enabled = false, gainsDb = List(10) { 0f }, preampDb = 0f)
        ParametricEqEngine.clearExactFilters(context)
        ParametricEqEngine.setChannelBalanceDb(context, 6f) // attenuate Left ~6dB
        ParametricEqEngine.setMonoMix(context, false)

        val proc = ParametricEqAudioProcessor()
        proc.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT))
        proc.flush()

        val frames = 2400
        val buf = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) {
            buf.putFloat(0.5f) // L
            buf.putFloat(0.5f) // R
        }
        buf.flip()
        val out = drainAll(proc, buf).order(ByteOrder.LITTLE_ENDIAN)
        val lastL = out.getFloat((frames - 1) * 8)
        val lastR = out.getFloat((frames - 1) * 8 + 4)
        assertEquals(0.5f, lastR, 0.02f)
        assertTrue("Expected Left attenuated ~6dB: L=$lastL", lastL in 0.20f..0.32f)

        // Now test Mono mix (L=1.0, R=0.0 -> L=0.5, R=0.5)
        ParametricEqEngine.setChannelBalanceDb(context, 0f)
        ParametricEqEngine.setMonoMix(context, true)
        proc.flush()
        val monoIn = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames) {
            monoIn.putFloat(1.0f)
            monoIn.putFloat(0.0f)
        }
        monoIn.flip()
        val monoOut = drainAll(proc, monoIn).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0.5f, monoOut.getFloat((frames - 1) * 8), 0.02f)
        assertEquals(0.5f, monoOut.getFloat((frames - 1) * 8 + 4), 0.02f)

        ParametricEqEngine.setMonoMix(context, false)
        proc.reset()
    }

    @Test
    fun allTenBandsBoostHasNoHighFrequencyDipBetween8kAnd16k() {
        val allBoost = List(10) { 15f }
        // Shelf Ends ON: verify 10k-16k stays high and smooth with ZERO 11-14kHz notch
        val resp8k = ParametricEqEngine.evaluateCombinedResponseDb(allBoost, 8000f, shelfEnds = true, fs = 48000.0)
        val resp11k = ParametricEqEngine.evaluateCombinedResponseDb(allBoost, 11000f, shelfEnds = true, fs = 48000.0)
        val resp12k5 = ParametricEqEngine.evaluateCombinedResponseDb(allBoost, 12500f, shelfEnds = true, fs = 48000.0)
        val resp14k = ParametricEqEngine.evaluateCombinedResponseDb(allBoost, 14000f, shelfEnds = true, fs = 48000.0)
        val resp16k = ParametricEqEngine.evaluateCombinedResponseDb(allBoost, 16000f, shelfEnds = true, fs = 48000.0)
        val minMidHigh = minOf(resp11k, resp12k5, resp14k)
        assertTrue(
            "Expected NO 11-14kHz dip when all bands boosted (8k=$resp8k, 11k=$resp11k, 12.5k=$resp12k5, 14k=$resp14k, 16k=$resp16k)",
            minMidHigh >= 15.0f && abs(resp12k5 - resp16k) < 5.0f
        )

        // Shelf Ends OFF (pure Vicanek matched peaking bands): verify 12.5k stays high too
        val pk12k5 = ParametricEqEngine.evaluateCombinedResponseDb(allBoost, 12500f, shelfEnds = false, fs = 48000.0)
        val pk16k = ParametricEqEngine.evaluateCombinedResponseDb(allBoost, 16000f, shelfEnds = false, fs = 48000.0)
        assertTrue(
            "Expected smooth Vicanek peaking summing at 12.5k=$pk12k5 and 16k=$pk16k",
            pk12k5 >= 14.5f && pk16k >= 14.5f
        )
    }

    @Test
    fun vicanekMatchedPeakingExactReciprocityAndHeadroomCalculation() {
        val boost = ParametricEqEngine.ParametricFilterBand("PK", 12000f, 6f, 1.41f)
        val cut = ParametricEqEngine.ParametricFilterBand("PK", 12000f, -6f, 1.41f)
        val boostCurve = ParametricEqEngine.evaluateSingleFilterCurve(boost, sampleCount = 64, fs = 48000.0)
        val cutCurve = ParametricEqEngine.evaluateSingleFilterCurve(cut, sampleCount = 64, fs = 48000.0)
        // Exact boost/cut reciprocity across every frequency bin
        for (i in boostCurve.indices) {
            assertEquals("Reciprocity mismatch at bin $i", 0f, boostCurve[i] + cutCurve[i], 0.02f)
        }
        // Peak boost at 12kHz must reach ~+6.0 dB
        assertTrue("Expected ~+6dB peak, got ${boostCurve.max()}", boostCurve.max() in 5.8f..6.15f)

        // Headroom & Auto-Gain check
        val flatPeak = ParametricEqEngine.computePeakBoostDb(List(10) { 0f })
        assertEquals(0f, flatPeak, 0.01f)
        assertEquals(0f, ParametricEqEngine.recommendedAutoPreampDb(List(10) { 0f }), 0.01f)

        val bassBoost = listOf(6f, 5f, 2f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        val autoPreamp = ParametricEqEngine.recommendedAutoPreampDb(bassBoost, shelfEnds = true)
        assertTrue("Expected negative auto-preamp <= -6dB, got $autoPreamp", autoPreamp <= -6f && autoPreamp >= -12f)
    }
}
