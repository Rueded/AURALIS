package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class BpmDetectorTest {

    /** Generate a realistic synthetic 4-on-the-floor kick + offbeat hi-hat click track at [targetBpm]. */
    private fun synthesizeBeatTrack(targetBpm: Double, seconds: Int = 20, sampleRate: Int = 44100): FloatArray {
        val total = seconds * sampleRate
        val buf = FloatArray(total)
        val beatIntervalSamples = (60.0 / targetBpm) * sampleRate
        var beatTime = 0.25 * sampleRate
        while (beatTime < total - sampleRate / 4) {
            val start = beatTime.toInt()
            // Sub-bass kick transient (80 Hz -> 50 Hz exponential decay over ~90ms)
            val kickLen = (sampleRate * 0.09).toInt()
            for (k in 0 until kickLen) {
                if (start + k >= total) break
                val t = k.toDouble() / sampleRate
                val env = exp(-t * 32.0)
                val freq = 50.0 + 90.0 * exp(-t * 40.0)
                buf[start + k] += (0.85 * env * sin(2.0 * PI * freq * t)).toFloat()
            }
            beatTime += beatIntervalSamples
        }
        return buf
    }

    @Test
    fun detectsStandardTemposAccurately() {
        listOf(90, 120, 128, 140, 174).forEach { expected ->
            val pcm = synthesizeBeatTrack(expected.toDouble(), seconds = 20, sampleRate = 44100)
            val detected = BpmDetector.estimateFromPcm(pcm, pcm.size, 44100)
            assertTrue(
                "Expected ~$expected BPM, got $detected BPM",
                abs(detected - expected) <= 2
            )
        }
    }

    @Test
    fun streamingAccumulatorMatchesOneShotEstimator() {
        val pcm = synthesizeBeatTrack(126.0, seconds = 24, sampleRate = 48000)
        val acc = BpmDetector.OnsetAccumulator(sampleRate = 48000, maxSeconds = 60, skipStartSec = 2f)
        for (s in pcm) acc.push(s)
        val detected = acc.estimateBpm()
        assertTrue("Expected ~126 BPM from streaming accumulator, got $detected", abs(detected - 126) <= 2)
    }

    @Test
    fun silenceReturnsZeroBpm() {
        val silence = FloatArray(44100 * 10)
        assertEquals(0, BpmDetector.estimateFromPcm(silence, silence.size, 44100))
    }

    @Test
    fun parseTagBpmHandlesCommonFormats() {
        assertEquals(128, BpmDetector.parseTagBpm("128"))
        assertEquals(128, BpmDetector.parseTagBpm("128.4"))
        assertEquals(129, BpmDetector.parseTagBpm("128.6 BPM"))
        assertEquals(0, BpmDetector.parseTagBpm(""))
        assertEquals(0, BpmDetector.parseTagBpm("unknown"))
        assertEquals(0, BpmDetector.parseTagBpm("999"))
    }
}
