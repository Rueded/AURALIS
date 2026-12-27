package com.auralis.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.tan

/**
 * On-device EBU R128 / ITU-R BS.1770 K-weighted ReplayGain scanner.
 * Analyzes local tracks without a PC and writes `-18.0 LUFS`-referenced track gain (dB) to Room.
 */
object LocalReplayGainScanner {

    private const val TAG = "LocalReplayGain"
    private const val REFERENCE_LUFS = -18.0
    private const val MIN_GAIN_DB = -18.0f
    private const val MAX_GAIN_DB = 12.0f

    data class ScanProgress(
        val processed: Int,
        val total: Int,
        val updated: Int,
        val currentTitle: String = ""
    )

    suspend fun scanMissingLibraryGain(
        context: Context,
        dao: SongDao,
        forceRescanAll: Boolean = false,
        onProgress: (ScanProgress) -> Unit
    ): ScanProgress = withContext(Dispatchers.IO) {
        val allSongs = dao.getAllSongs().first()
        val candidates = allSongs.filter { s ->
            val src = CueSheetParser.sourcePath(s.data)
            !s.data.startsWith("content://") &&
                !DsdParser.isDsdPath(src) &&
                File(src).isFile &&
                (forceRescanAll || kotlin.math.abs(s.replayGain) < 0.01f)
        }
        val byPhysicalPath = candidates.groupBy { CueSheetParser.sourcePath(it.data) }
        val totalFiles = byPhysicalPath.size
        var processed = 0
        var updated = 0

        if (totalFiles == 0) {
            val done = ScanProgress(0, 0, 0)
            withContext(Dispatchers.Main) { onProgress(done) }
            return@withContext done
        }

        for ((physicalPath, songsForFile) in byPhysicalPath) {
            currentCoroutineContext().ensureActive()
            processed++
            val label = songsForFile.firstOrNull()?.title.orEmpty()
            withContext(Dispatchers.Main) {
                onProgress(ScanProgress(processed - 1, totalFiles, updated, label))
            }

            val gainDb = computeTrackGainDb(physicalPath)
            if (gainDb != null) {
                songsForFile.forEach { song ->
                    dao.updateReplayGain(song.data, gainDb)
                }
                updated += songsForFile.size
            }
        }

        val finalProgress = ScanProgress(totalFiles, totalFiles, updated)
        withContext(Dispatchers.Main) { onProgress(finalProgress) }
        finalProgress
    }

    /** Measures K-weighted integrated loudness across 3 representative windows (fast & battery-safe). */
    fun computeTrackGainDb(path: String): Float? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIdx = i
                    format = f
                    break
                }
            }
            if (trackIdx < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            extractor.selectTrack(trackIdx)

            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var encoding = AudioFormat.ENCODING_PCM_16BIT

            // Analyze whole short files (< 60s), or three 15s windows across longer tracks
            val windows: List<Pair<Long, Long>> = if (durationUs <= 60_000_000L || durationUs <= 0L) {
                listOf(0L to Long.MAX_VALUE)
            } else {
                listOf(
                    (durationUs * 0.15).toLong() to (durationUs * 0.15).toLong() + 15_000_000L,
                    (durationUs * 0.48).toLong() to (durationUs * 0.48).toLong() + 15_000_000L,
                    (durationUs * 0.78).toLong() to (durationUs * 0.78).toLong() + 15_000_000L
                )
            }

            var totalWeightedSq = 0.0
            var totalFrames = 0L

            for ((startUs, endUs) in windows) {
                if (startUs > 0L) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val c = MediaCodec.createDecoderByType(mime)
                codec = c
                c.configure(format, null, null, 0)
                c.start()

                var filters = createKWeightingFilters(sampleRate, channels)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                val deadline = SystemClock.elapsedRealtime() + 12_000L

                while (!outputDone) {
                    if (SystemClock.elapsedRealtime() > deadline) break
                    if (!inputDone) {
                        val inIdx = c.dequeueInputBuffer(8_000)
                        if (inIdx >= 0) {
                            val buf = c.getInputBuffer(inIdx) ?: break
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0 || extractor.sampleTime >= endUs) {
                                c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                c.queueInputBuffer(inIdx, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = c.dequeueOutputBuffer(info, 8_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = c.outputFormat
                            val newSr = if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) of.getInteger(MediaFormat.KEY_SAMPLE_RATE) else sampleRate
                            val newCh = if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else channels
                            encoding = if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) of.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            if (newSr != sampleRate || newCh != channels) {
                                sampleRate = newSr
                                channels = newCh
                                filters = createKWeightingFilters(sampleRate, channels)
                            }
                        }
                        outIdx >= 0 -> {
                            if (info.size > 0) {
                                val out = c.getOutputBuffer(outIdx)
                                if (out != null) {
                                    out.position(info.offset)
                                    out.limit(info.offset + info.size)
                                    val stats = accumulateKWeighted(out, channels, encoding, filters)
                                    totalWeightedSq += stats.first
                                    totalFrames += stats.second
                                }
                            }
                            c.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                try { c.stop() } catch (_: Throwable) {}
                try { c.release() } catch (_: Throwable) {}
                codec = null
            }

            if (totalFrames <= sampleRate / 2 || totalWeightedSq <= 0.0) return null
            val meanPower = (totalWeightedSq / totalFrames).coerceAtLeast(1e-12)
            val lufs = -0.691 + 10.0 * log10(meanPower)
            val gain = (REFERENCE_LUFS - lufs).toFloat().coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            return kotlin.math.round(gain * 100f) / 100f
        } catch (t: Throwable) {
            Log.w(TAG, "Scan failed for $path: ${t.message}")
            return null
        } finally {
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    private fun createKWeightingFilters(sampleRate: Int, channels: Int): Pair<Array<Biquad>, Array<Biquad>> {
        val fs = sampleRate.coerceIn(8000, 384000).toDouble()
        // Stage 1: ITU-R BS.1770 pre-filter (+4 dB high-shelf at ~1681.97 Hz)
        val f0 = 1681.974450955533
        val g = 3.999843853973347
        val q = 0.7071752369554196
        val k1 = tan(PI * f0 / fs)
        val vh = Math.pow(10.0, g / 20.0)
        val vb = Math.pow(vh, 0.4996667741545416)
        val a0_1 = 1.0 + k1 / q + k1 * k1
        val b0_1 = (vh + vb * k1 / q + k1 * k1) / a0_1
        val b1_1 = 2.0 * (k1 * k1 - vh) / a0_1
        val b2_1 = (vh - vb * k1 / q + k1 * k1) / a0_1
        val a1_1 = 2.0 * (k1 * k1 - 1.0) / a0_1
        val a2_1 = (1.0 - k1 / q + k1 * k1) / a0_1

        // Stage 2: RLB 2nd-order high-pass at ~38.135 Hz
        val f0_2 = 38.13547087602444
        val q2 = 0.5003270373238773
        val k2 = tan(PI * f0_2 / fs)
        val a0_2 = 1.0 + k2 / q2 + k2 * k2
        val b0_2 = 1.0 / a0_2
        val b1_2 = -2.0 / a0_2
        val b2_2 = 1.0 / a0_2
        val a1_2 = 2.0 * (k2 * k2 - 1.0) / a0_2
        val a2_2 = (1.0 - k2 / q2 + k2 * k2) / a0_2

        val chCount = channels.coerceIn(1, 8)
        val stage1 = Array(chCount) { Biquad(b0_1, b1_1, b2_1, a1_1, a2_1) }
        val stage2 = Array(chCount) { Biquad(b0_2, b1_2, b2_2, a1_2, a2_2) }
        return stage1 to stage2
    }

    private fun accumulateKWeighted(
        buf: ByteBuffer,
        channels: Int,
        encoding: Int,
        filters: Pair<Array<Biquad>, Array<Biquad>>
    ): Pair<Double, Long> {
        if (channels <= 0) return 0.0 to 0L
        buf.order(ByteOrder.LITTLE_ENDIAN)
        val (s1, s2) = filters
        val activeCh = minOf(channels, s1.size)
        var sumSq = 0.0
        var frameCount = 0L

        when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> {
                val sb = buf.asShortBuffer()
                val frames = sb.remaining() / channels
                for (f in 0 until frames) {
                    var frameEnergy = 0.0
                    for (ch in 0 until activeCh) {
                        val x = sb.get(f * channels + ch) / 32768.0
                        val y = s2[ch].process(s1[ch].process(x))
                        frameEnergy += y * y
                    }
                    sumSq += frameEnergy
                }
                frameCount = frames.toLong()
            }
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val fb = buf.asFloatBuffer()
                val frames = fb.remaining() / channels
                for (f in 0 until frames) {
                    var frameEnergy = 0.0
                    for (ch in 0 until activeCh) {
                        val v = fb.get(f * channels + ch).toDouble()
                        if (v.isNaN()) continue
                        val y = s2[ch].process(s1[ch].process(v))
                        frameEnergy += y * y
                    }
                    sumSq += frameEnergy
                }
                frameCount = frames.toLong()
            }
        }
        return sumSq to frameCount
    }
}
