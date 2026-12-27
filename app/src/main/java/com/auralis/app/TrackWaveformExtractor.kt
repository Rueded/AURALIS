package com.auralis.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Extracts and disk-caches compact 128-bar full-track amplitude waveforms.
 * Pure PCM math helpers are isolated from Android MediaCodec for fast JVM unit testing.
 */
object TrackWaveformExtractor {
    private const val CACHE_DIR_NAME = "waveforms"
    private const val DEFAULT_BAR_COUNT = 128
    private const val MIN_BAR_HEIGHT = 0.08f

    /**
     * Downsamples raw 16-bit PCM amplitudes into [bucketCount] normalized RMS loudness bars in [0.08f, 1.0f]
     * with percentile dynamic range expansion so verse vs chorus contrasts stand out clearly.
     */
    fun downsamplePcmPeaks(samples: ShortArray, bucketCount: Int = DEFAULT_BAR_COUNT): FloatArray {
        val safeBuckets = bucketCount.coerceAtLeast(1)
        if (samples.isEmpty()) return FloatArray(safeBuckets) { MIN_BAR_HEIGHT }

        val rawRms = FloatArray(safeBuckets)
        val n = samples.size
        for (b in 0 until safeBuckets) {
            val start = ((b.toLong() * n) / safeBuckets).toInt().coerceIn(0, n - 1)
            val end = (((b + 1).toLong() * n) / safeBuckets).toInt().coerceIn(start + 1, n)
            var sumSq = 0.0
            var count = 0
            for (i in start until end) {
                val s = samples[i].toDouble() / 32768.0
                sumSq += s * s
                count++
            }
            rawRms[b] = if (count > 0) sqrt(sumSq / count).toFloat().coerceIn(0f, 1f) else 0f
        }
        return normalizeLoudnessEnvelope(rawRms)
    }

    /**
     * Expands dynamic contrast between quiet verses (P10) and loud choruses (P95) using x^1.55 shaping
     * and gentle 3-tap smoothing so modern loud masters still read with clear musical energy arcs.
     */
    internal fun normalizeLoudnessEnvelope(raw: FloatArray): FloatArray {
        val n = raw.size
        if (n == 0) return FloatArray(0)
        var maxVal = 0f
        for (v in raw) if (v > maxVal) maxVal = v
        if (maxVal < 1e-4f) return FloatArray(n) { MIN_BAR_HEIGHT }

        val sorted = raw.copyOf().also { it.sort() }
        val p10 = sorted[(n * 0.10f).toInt().coerceIn(0, n - 1)]
        val p95 = sorted[(n * 0.95f).toInt().coerceIn(0, n - 1)]
        val usePercentile = (p95 - p10) > 0.02f

        val contrasted = FloatArray(n) { i ->
            val norm = if (usePercentile) {
                ((raw[i] - p10) / (p95 - p10)).coerceIn(0f, 1f)
            } else {
                (raw[i] / maxVal).coerceIn(0f, 1f)
            }
            norm.pow(1.55f)
        }

        // Gentle 3-tap smoothing [0.2, 0.6, 0.2] for organic energy contours
        return FloatArray(n) { i ->
            val l = contrasted[(i - 1).coerceAtLeast(0)]
            val r = contrasted[(i + 1).coerceAtMost(n - 1)]
            val smoothed = (0.2f * l + 0.6f * contrasted[i] + 0.2f * r).coerceIn(0f, 1f)
            (MIN_BAR_HEIGHT + smoothed * (1f - MIN_BAR_HEIGHT)).coerceIn(MIN_BAR_HEIGHT, 1f)
        }
    }

    /** Encodes normalized [0f..1f] bars into compact 1-byte-per-bar binary cache. */
    fun encodeWaveformBytes(peaks: FloatArray): ByteArray =
        ByteArray(peaks.size) { i ->
            (peaks[i].coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255).toByte()
        }

    /** Decodes compact 1-byte-per-bar binary cache back to [0.08f..1.0f] floats. */
    fun decodeWaveformBytes(bytes: ByteArray): FloatArray =
        FloatArray(bytes.size) { i ->
            val v = (bytes[i].toInt() and 0xFF) / 255f
            v.coerceIn(MIN_BAR_HEIGHT, 1f)
        }

    /** Deterministic smooth fallback envelope for unsupported codecs (DSD/APE/remote streams). */
    fun fallbackEnvelope(seed: String, barCount: Int = DEFAULT_BAR_COUNT): FloatArray {
        val h = seed.hashCode().toLong() and 0xFFFFFFFFL
        val phaseA = (h % 360L) * 0.01745f
        val phaseB = ((h / 7L) % 360L) * 0.01745f
        return FloatArray(barCount.coerceAtLeast(1)) { i ->
            val t = i.toFloat() / barCount.coerceAtLeast(1)
            val arch = sin(t * Math.PI).toFloat().coerceAtLeast(0.15f)
            val ripple = 0.62f + 0.24f * sin(t * 21f + phaseA) + 0.14f * sin(t * 47f + phaseB)
            (MIN_BAR_HEIGHT + (arch * ripple).coerceIn(0f, 1f) * (1f - MIN_BAR_HEIGHT)).coerceIn(MIN_BAR_HEIGHT, 1f)
        }
    }

    private fun cacheFile(context: Context, audioPath: String, file: File?, barCount: Int): File {
        val dir = File(context.cacheDir, CACHE_DIR_NAME).apply { if (!exists()) mkdirs() }
        val keySrc = "${audioPath}|${file?.length() ?: 0L}|${file?.lastModified() ?: 0L}|$barCount"
        val digest = MessageDigest.getInstance("SHA-1").digest(keySrc.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(24)
        return File(dir, "${hex}_v2.bin")
    }

    suspend fun extractOrLoad(
        context: Context,
        audioPath: String,
        durationMs: Long,
        barCount: Int = DEFAULT_BAR_COUNT
    ): FloatArray = withContext(Dispatchers.IO) {
        if (audioPath.isBlank()) return@withContext FloatArray(barCount) { MIN_BAR_HEIGHT }
        val physicalPath = CueSheetParser.sourcePath(audioPath)
        val isRemote = physicalPath.startsWith("http://", true) || physicalPath.startsWith("https://", true)
        val file = if (!isRemote) File(physicalPath) else null
        if (file != null && (!file.exists() || !file.canRead())) {
            return@withContext fallbackEnvelope(audioPath, barCount)
        }

        val cached = cacheFile(context, audioPath, file, barCount)
        if (cached.exists() && cached.length() == barCount.toLong()) {
            runCatching { decodeWaveformBytes(cached.readBytes()) }.getOrNull()?.let { return@withContext it }
        }

        val extracted = if (!isRemote && durationMs > 0L) {
            runCatching { decodeSparseWaveform(physicalPath, durationMs, barCount) }.getOrNull()
        } else null

        val result = extracted ?: fallbackEnvelope(audioPath, barCount)
        if (extracted != null) {
            runCatching { cached.writeBytes(encodeWaveformBytes(result)) }
        }
        result
    }

    private fun decodeSparseWaveform(path: String, durationMs: Long, barCount: Int): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(audioTrackIndex)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val windowCount = barCount.coerceIn(32, 160)
            val rmsValues = FloatArray(windowCount)
            var maxRms = 0f
            val info = MediaCodec.BufferInfo()
            val durationUs = durationMs * 1000L

            for (w in 0 until windowCount) {
                val targetUs = ((w.toLong() * durationUs) / windowCount).coerceIn(0L, (durationUs - 10_000L).coerceAtLeast(0L))
                extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                codec.flush()

                var sumSq = 0.0
                var sampleCount = 0
                var decodedFrames = 0
                var attempts = 0
                while (decodedFrames < 4 && attempts < 14) {
                    attempts++
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx) ?: break
                        val size = extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 8_000L)
                    if (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)
                            outBuf.position(info.offset)
                            val limit = (info.offset + info.size).coerceAtMost(outBuf.capacity())
                            val stepBytes = 4
                            var pos = info.offset
                            while (pos + 2 <= limit) {
                                val s = outBuf.getShort(pos).toDouble() / 32768.0
                                sumSq += s * s
                                sampleCount++
                                pos += stepBytes
                            }
                            decodedFrames++
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                    } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        continue
                    }
                }
                val windowRms = if (sampleCount > 0) sqrt(sumSq / sampleCount).toFloat().coerceIn(0f, 1f) else 0f
                rmsValues[w] = windowRms
                if (windowRms > maxRms) maxRms = windowRms
            }

            if (maxRms < 1e-4f) return null
            val resampled = if (windowCount == barCount) {
                rmsValues
            } else {
                FloatArray(barCount) { i ->
                    val idx = ((i.toFloat() / barCount) * windowCount).toInt().coerceIn(0, windowCount - 1)
                    rmsValues[idx]
                }
            }
            return normalizeLoudnessEnvelope(resampled)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
