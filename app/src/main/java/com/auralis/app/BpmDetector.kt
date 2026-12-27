package com.auralis.app

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Lightweight DSP tempo (BPM) estimator designed to piggyback on Spek PCM decoding with
 * negligible overhead. Combines 2-band (sub-bass + percussive) log-energy onset flux with
 * normalized autocorrelation, harmonic comb reinforcement, and perceptual octave weighting.
 */
object BpmDetector {

    private const val MIN_BPM = 60.0
    private const val MAX_BPM = 200.0
    private const val TARGET_FRAME_RATE = 43.0 // ~23ms hop (textbook onset resolution)

    /** Parse embedded BPM tags such as "128", "128.4", or "128 BPM". Returns 0 if invalid. */
    fun parseTagBpm(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val num = Regex("""(\d+(?:\.\d+)?)""").find(raw)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
            ?: return 0
        val rounded = num.roundToInt()
        return if (rounded in 30..300) rounded else 0
    }

    /** Convenience one-shot estimator for a decoded mono PCM buffer (e.g. Quick 20s Spek). */
    fun estimateFromPcm(samples: FloatArray, length: Int, sampleRate: Int): Int {
        val n = minOf(length, samples.size)
        if (sampleRate < 8000 || n < sampleRate * 4) return 0
        val acc = OnsetAccumulator(sampleRate = sampleRate, maxSeconds = 60, skipStartSec = 0f)
        for (i in 0 until n) {
            acc.push(samples[i])
        }
        return acc.estimateBpm()
    }

    /**
     * Fast bounded local DSP BPM fallback: decodes ~20 seconds from the main groove (25% offset
     * for tracks > 45s) using MediaExtractor + MediaCodec in ~150-250ms on IO threads.
     * Returns 0 if unsupported (DSD/remote/corrupted) or tempo confidence is too low.
     */
    fun estimateFromFile(filePath: String): Int {
        if (filePath.isBlank() || filePath.startsWith("http", true) || filePath.startsWith("content://", true)) return 0
        val cleanPath = CueSheetParser.sourcePath(filePath)
        if (DsdParser.isDsdPath(cleanPath)) return 0
        val file = File(cleanPath)
        if (!file.exists() || !file.canRead() || file.length() < 4096L) return 0

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(cleanPath)
            var audioTrack = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrack = i
                    format = f
                    break
                }
            }
            if (audioTrack < 0 || format == null) return 0
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return 0
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1) else 2
            var pcmEnc = AudioFormat.ENCODING_PCM_16BIT
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L

            extractor.selectTrack(audioTrack)
            if (durationUs > 45_000_000L) {
                extractor.seekTo(durationUs / 4L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val maxSeconds = 20
            val targetSamples = sampleRate.toLong() * maxSeconds
            val acc = OnsetAccumulator(sampleRate = sampleRate, maxSeconds = maxSeconds, skipStartSec = 0f)
            val info = MediaCodec.BufferInfo()
            var decodedSamples = 0L
            var inputDone = false
            var loops = 0
            while (decodedSamples < targetSamples && loops < 1400) {
                loops++
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx) ?: break
                        val size = extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = codec.outputFormat
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    }
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcmEnc = of.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    }
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        val limit = (info.offset + info.size).coerceAtMost(outBuf.capacity())
                        if (pcmEnc == AudioFormat.ENCODING_PCM_FLOAT) {
                            val frameBytes = channels * 4
                            var pos = info.offset
                            while (pos + frameBytes <= limit && decodedSamples < targetSamples) {
                                var mono = 0f
                                for (c in 0 until channels) {
                                    mono += outBuf.getFloat(pos + c * 4)
                                }
                                acc.push((mono / channels).coerceIn(-1f, 1f))
                                decodedSamples++
                                pos += frameBytes
                            }
                        } else {
                            val frameBytes = channels * 2
                            var pos = info.offset
                            while (pos + frameBytes <= limit && decodedSamples < targetSamples) {
                                var mono = 0f
                                for (c in 0 until channels) {
                                    mono += outBuf.getShort(pos + c * 2) / 32768f
                                }
                                acc.push((mono / channels).coerceIn(-1f, 1f))
                                decodedSamples++
                                pos += frameBytes
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
            acc.estimateBpm()
        } catch (_: Throwable) {
            0
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Streaming onset energy collector: feed mono samples in [-1, 1] sequentially during decode.
     * Uses two 1-pole filters (low-pass <= 180 Hz for kick/bass, high-pass residual for snare/hi-hat)
     * so full-track decoding needs zero extra FFTs and tiny memory (< 40 KB for 60 seconds).
     */
    class OnsetAccumulator(
        private val sampleRate: Int,
        maxSeconds: Int = 60,
        skipStartSec: Float = 0f
    ) {
        private val hopSamples = (sampleRate / TARGET_FRAME_RATE).roundToInt().coerceAtLeast(128)
        private val frameRate = sampleRate.toDouble() / hopSamples.toDouble()
        private val skipSamples = (skipStartSec * sampleRate).toLong().coerceAtLeast(0L)
        private val maxFrames = (maxSeconds * frameRate).roundToInt().coerceIn(200, 4096)

        // 1-pole low-pass cutoff at ~180 Hz to separate kick drum fundamental from mid/high transients
        private val lpAlpha = (1.0 - exp(-2.0 * PI * 180.0 / sampleRate.coerceAtLeast(8000))).toFloat()
        private var lpState = 0f

        private var seenSamples = 0L
        private var frameCount = 0
        private var sampleInFrame = 0
        private var lowSqSum = 0.0
        private var highSqSum = 0.0

        private val lowRms = FloatArray(maxFrames)
        private val highRms = FloatArray(maxFrames)

        fun push(mono: Float) {
            seenSamples++
            if (seenSamples <= skipSamples || frameCount >= maxFrames) return

            lpState += lpAlpha * (mono - lpState)
            val low = lpState
            val high = mono - lpState
            lowSqSum += (low * low).toDouble()
            highSqSum += (high * high).toDouble()
            sampleInFrame++

            if (sampleInFrame >= hopSamples) {
                val inv = 1.0 / sampleInFrame
                lowRms[frameCount] = sqrt(lowSqSum * inv).toFloat()
                highRms[frameCount] = sqrt(highSqSum * inv).toFloat()
                frameCount++
                sampleInFrame = 0
                lowSqSum = 0.0
                highSqSum = 0.0
            }
        }

        fun estimateBpm(): Int {
            val n = frameCount
            // Need at least ~4 seconds of audio to estimate a reliable beat period
            if (n < (frameRate * 4.0).toInt()) return 0

            // 1. Half-wave rectified compressed-log onset strength envelope
            val onset = DoubleArray(n)
            var totalOnset = 0.0
            for (i in 1 until n) {
                val dLow = ln(1.0 + 25.0 * lowRms[i]) - ln(1.0 + 25.0 * lowRms[i - 1])
                val dHigh = ln(1.0 + 25.0 * highRms[i]) - ln(1.0 + 25.0 * highRms[i - 1])
                val o = (if (dLow > 0.0) dLow * 0.65 else 0.0) + (if (dHigh > 0.0) dHigh * 0.35 else 0.0)
                onset[i] = o
                totalOnset += o
            }
            if (totalOnset < 1e-3) return 0

            // 2. Adaptive local-mean subtraction (removes steady sustain / DC bias)
            val halfWin = (frameRate * 0.35).roundToInt().coerceAtLeast(3)
            val prefix = DoubleArray(n + 1)
            for (i in 0 until n) prefix[i + 1] = prefix[i] + onset[i]

            val flux = DoubleArray(n)
            var energy = 0.0
            for (i in 0 until n) {
                val lo = (i - halfWin).coerceAtLeast(0)
                val hi = (i + halfWin + 1).coerceAtMost(n)
                val localMean = (prefix[hi] - prefix[lo]) / (hi - lo)
                val v = (onset[i] - localMean * 1.05).coerceAtLeast(0.0)
                flux[i] = v
                energy += v * v
            }
            if (energy < 1e-6) return 0

            // 3. Normalized autocorrelation across lag range covering 50..220 BPM (and harmonics)
            val minLag = (frameRate * 60.0 / MAX_BPM).toInt().coerceAtLeast(6)
            val maxLag = (frameRate * 60.0 / MIN_BPM).roundToInt().coerceAtMost(n / 2)
            if (maxLag <= minLag + 2) return 0

            val maxCorrLag = (maxLag * 3).coerceAtMost(n - 1)
            val corr = DoubleArray(maxCorrLag + 1)
            for (lag in (minLag / 2).coerceAtLeast(4)..maxCorrLag) {
                var sum = 0.0
                val limit = n - lag
                for (i in 0 until limit) {
                    sum += flux[i] * flux[i + lag]
                }
                corr[lag] = sum / limit.toDouble()
            }

            // 4. Forward-harmonic comb scoring + perceptual log-Gaussian tempo prior centered at 120 BPM.
            // Never reward half-lag (which inflates 0.5x subharmonics); instead penalize subharmonics
            // whose half-lag already exhibits strong beat correlation.
            var bestLag = -1
            var bestScore = -1.0
            for (lag in minLag..maxLag) {
                val bpm = frameRate * 60.0 / lag
                var comb = corr[lag]
                val lag2 = lag * 2
                if (lag2 <= maxCorrLag) comb += 0.45 * corr[lag2]
                val lag3 = lag * 3
                if (lag3 <= maxCorrLag) comb += 0.20 * corr[lag3]

                // Log-Gaussian perceptual prior centered at 120 BPM (prefers 85..175 BPM over 0.5x/2x octaves)
                val octDist = ln(bpm / 120.0) / ln(2.0)
                val prior = exp(-0.5 * (octDist / 0.55) * (octDist / 0.55))
                val score = comb * prior
                if (score > bestScore) {
                    bestScore = score
                    bestLag = lag
                }
            }

            if (bestLag < minLag || bestScore <= 0.0) return 0

            // Subharmonic guard: if half the period already matches >= 72% of the peak correlation,
            // bestLag locked onto every second beat (0.5x tempo) — promote to the true beat period.
            val halfCandidate = (bestLag / 2.0).roundToInt()
            if (halfCandidate >= minLag && corr[halfCandidate] >= corr[bestLag] * 0.72) {
                val doubledBpm = frameRate * 60.0 / halfCandidate
                if (doubledBpm <= 195.0) {
                    bestLag = halfCandidate
                }
            }

            // Confidence check: ensure best periodicity stands out above flat noise
            val meanCorr = (minLag..maxLag).sumOf { corr[it] } / (maxLag - minLag + 1).toDouble()
            if (corr[bestLag] < meanCorr * 1.15) return 0

            // 5. Parabolic interpolation on raw autocorrelation around bestLag for sub-frame precision
            var refinedLag = bestLag.toDouble()
            if (bestLag in (minLag + 1) until maxLag) {
                val y0 = corr[bestLag - 1]
                val y1 = corr[bestLag]
                val y2 = corr[bestLag + 1]
                val denom = (y0 - 2.0 * y1 + y2)
                if (denom < -1e-12) {
                    val delta = (0.5 * (y0 - y2) / denom).coerceIn(-0.5, 0.5)
                    refinedLag += delta
                }
            }

            val bpm = (frameRate * 60.0 / refinedLag).roundToInt()
            return if (bpm in MIN_BPM.toInt()..MAX_BPM.toInt()) bpm else 0
        }
    }
}
