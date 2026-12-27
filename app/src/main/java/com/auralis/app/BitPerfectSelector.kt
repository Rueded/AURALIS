package com.auralis.app

import android.media.AudioFormat

/**
 * Pure selection logic for Android 14+ Bit-Perfect USB DAC mixer attributes,
 * sample rate negotiation, and PCM encoding matching.
 */
object BitPerfectSelector {

    data class MixerCandidate(
        val sampleRate: Int,
        val bitDepth: Int,
        val isStereoOrAny: Boolean = true
    )

    fun encodingToBitDepth(encoding: Int): Int = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> 16
        AudioFormat.ENCODING_PCM_24BIT_PACKED, 0x20000000 -> 24
        AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT, 0x30000000 -> 32
        else -> 0
    }

    fun pickBestMixerIndex(
        candidates: List<MixerCandidate>,
        requestedSampleRate: Int,
        requestedBitDepth: Int
    ): Int {
        if (candidates.isEmpty()) return -1
        val indexed = candidates.mapIndexed { idx, c -> idx to c }
        val preferredChannelPool = indexed.filter { it.second.isStereoOrAny }.ifEmpty { indexed }
        val targetBits = if (requestedBitDepth > 0) requestedBitDepth else 24

        fun score(c: MixerCandidate): Int {
            val sr = c.sampleRate
            val bd = c.bitDepth
            var s = 0
            if (requestedSampleRate > 0) {
                when {
                    sr == requestedSampleRate -> s += 10_000
                    sr > requestedSampleRate && sr % requestedSampleRate == 0 -> s += 6_000 - (sr / requestedSampleRate)
                    sr >= requestedSampleRate -> s += 3_000 - (sr - requestedSampleRate) / 1000
                    else -> s += sr / 1000
                }
            } else {
                s += sr / 100
            }
            s += when {
                bd == targetBits -> 500
                bd > targetBits -> 400 - (bd - targetBits)
                else -> bd * 10
            }
            return s
        }

        return preferredChannelPool.maxByOrNull { score(it.second) }?.first ?: -1
    }

    fun resolveBestSampleRate(availableRates: IntArray, requested: Int): Int {
        if (availableRates.isEmpty()) return if (requested > 0) requested else 48_000
        if (requested > 0) {
            if (availableRates.contains(requested)) return requested
            // Prefer exact integer family multiples (44.1k -> 88.2k -> 176.4k), else smallest >= requested
            availableRates.filter { it > requested && it % requested == 0 }.minOrNull()?.let { return it }
            availableRates.filter { it >= requested }.minOrNull()?.let { return it }
        }
        return availableRates.maxOrNull() ?: 48_000
    }

    fun resolveBestEncoding(availableEncodings: IntArray, requestedBitDepth: Int): Int {
        val candidates = when {
            requestedBitDepth <= 0 || requestedBitDepth >= 32 -> listOf(
                AudioFormat.ENCODING_PCM_32BIT,
                AudioFormat.ENCODING_PCM_24BIT_PACKED,
                AudioFormat.ENCODING_PCM_FLOAT,
                AudioFormat.ENCODING_PCM_16BIT
            )
            requestedBitDepth >= 24 -> listOf(
                AudioFormat.ENCODING_PCM_24BIT_PACKED,
                AudioFormat.ENCODING_PCM_32BIT,
                AudioFormat.ENCODING_PCM_FLOAT,
                AudioFormat.ENCODING_PCM_16BIT
            )
            else -> listOf(
                AudioFormat.ENCODING_PCM_16BIT,
                AudioFormat.ENCODING_PCM_24BIT_PACKED,
                AudioFormat.ENCODING_PCM_32BIT,
                AudioFormat.ENCODING_PCM_FLOAT
            )
        }
        if (availableEncodings.isEmpty()) return candidates.first()
        return candidates.firstOrNull { availableEncodings.contains(it) } ?: AudioFormat.ENCODING_PCM_16BIT
    }
}
