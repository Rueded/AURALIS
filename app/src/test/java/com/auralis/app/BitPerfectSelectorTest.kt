package com.auralis.app

import android.media.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class BitPerfectSelectorTest {

    @Test
    fun exactSampleRateAndBitDepthMatchWins() {
        val candidates = listOf(
            BitPerfectSelector.MixerCandidate(48_000, 24),
            BitPerfectSelector.MixerCandidate(96_000, 24),
            BitPerfectSelector.MixerCandidate(192_000, 32)
        )
        val idx = BitPerfectSelector.pickBestMixerIndex(candidates, requestedSampleRate = 96_000, requestedBitDepth = 24)
        assertEquals(1, idx)
    }

    @Test
    fun stereoCandidatePreferredOverSurroundForMusic() {
        val candidates = listOf(
            BitPerfectSelector.MixerCandidate(96_000, 24, isStereoOrAny = false),
            BitPerfectSelector.MixerCandidate(96_000, 24, isStereoOrAny = true)
        )
        val idx = BitPerfectSelector.pickBestMixerIndex(candidates, requestedSampleRate = 96_000, requestedBitDepth = 24)
        assertEquals(1, idx)
    }

    @Test
    fun integerFamilyUpsamplingPreferredFor44_1k() {
        val dacRates = intArrayOf(48_000, 96_000, 176_400, 192_000)
        // Should pick 176.4k (4x44.1k) over 48k/96k non-integer multiples
        assertEquals(176_400, BitPerfectSelector.resolveBestSampleRate(dacRates, requested = 44_100))
    }

    @Test
    fun unknownBitDepthPrefersHighestSupportedPcm() {
        val dacEncodings = intArrayOf(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_24BIT_PACKED)
        assertEquals(
            AudioFormat.ENCODING_PCM_24BIT_PACKED,
            BitPerfectSelector.resolveBestEncoding(dacEncodings, requestedBitDepth = 0)
        )
    }

    @Test
    fun encoding24BitPrefersPacked24Before32BitFallback() {
        val dacEncodings = intArrayOf(
            AudioFormat.ENCODING_PCM_16BIT,
            AudioFormat.ENCODING_PCM_24BIT_PACKED,
            AudioFormat.ENCODING_PCM_32BIT
        )
        assertEquals(
            AudioFormat.ENCODING_PCM_24BIT_PACKED,
            BitPerfectSelector.resolveBestEncoding(dacEncodings, requestedBitDepth = 24)
        )
    }

    @Test
    fun emptyCapabilitiesFallbackSafely() {
        assertEquals(-1, BitPerfectSelector.pickBestMixerIndex(emptyList(), 96_000, 24))
        assertEquals(44_100, BitPerfectSelector.resolveBestSampleRate(intArrayOf(), 44_100))
        assertEquals(48_000, BitPerfectSelector.resolveBestSampleRate(intArrayOf(), 0))
    }
}
