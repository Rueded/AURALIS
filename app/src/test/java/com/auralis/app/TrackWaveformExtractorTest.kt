package com.auralis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class TrackWaveformExtractorTest {

    @Test
    fun downsampleProducesNormalizedBucketsOfRequestedSize() {
        val samples = ShortArray(4000) { i ->
            // Quiet first half, loud second half
            val amp = if (i < 2000) 4000.0 else 28000.0
            (amp * sin(2.0 * PI * i / 40.0)).toInt().toShort()
        }
        val peaks = TrackWaveformExtractor.downsamplePcmPeaks(samples, bucketCount = 100)
        assertEquals(100, peaks.size)
        assertEquals("Second half should be louder than first half", true, peaks[75] > peaks[25])
        assertTrue("Quiet verse should stay low while loud chorus hits high contrast", peaks[75] - peaks[25] >= 0.70f)
        assertTrue("Loudest peak should normalize to 1.0", peaks.maxOrNull()!! >= 0.99f)
        assertTrue("All bars should stay above floor", peaks.all { it in 0.08f..1.0f })
    }

    @Test
    fun normalizeLoudnessEnvelopeExpandsCompressedMasterContrast() {
        // Simulated loud master where verse hovers ~0.68 and chorus hits ~0.92
        val raw = FloatArray(100) { i ->
            when {
                i < 10 -> 0.55f
                i in 10..45 -> 0.68f
                i in 50..85 -> 0.92f
                else -> 0.62f
            }
        }
        val shaped = TrackWaveformExtractor.normalizeLoudnessEnvelope(raw)
        assertEquals(100, shaped.size)
        val verseBar = shaped[25]
        val chorusBar = shaped[68]
        assertTrue("Expected clear visual separation between verse ($verseBar) and chorus ($chorusBar)", chorusBar - verseBar >= 0.55f)
    }

    @Test
    fun emptyAndSilentBuffersReturnMinimumFloor() {
        val empty = TrackWaveformExtractor.downsamplePcmPeaks(ShortArray(0), bucketCount = 64)
        assertEquals(64, empty.size)
        assertTrue(empty.all { it == 0.08f })

        val silent = TrackWaveformExtractor.downsamplePcmPeaks(ShortArray(1024), bucketCount = 32)
        assertEquals(32, silent.size)
        assertTrue(silent.all { it == 0.08f })
    }

    @Test
    fun encodeAndDecodeRoundTripPreservesShape() {
        val original = FloatArray(128) { i -> (0.08f + 0.92f * (i / 127f)) }
        val encoded = TrackWaveformExtractor.encodeWaveformBytes(original)
        assertEquals(128, encoded.size)
        val decoded = TrackWaveformExtractor.decodeWaveformBytes(encoded)
        assertEquals(128, decoded.size)
        for (i in original.indices) {
            assertEquals(original[i], decoded[i], 0.01f)
        }
    }
}
