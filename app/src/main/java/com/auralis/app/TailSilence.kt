package com.auralis.app

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * 一首歌的后台分析结果（一次分析，三个用途）：
 *  - [firstAudibleMs]：第一个"有声音"的位置，用来跳过开头静音（< 0 = 未知 / 不适用）；
 *  - [lastAudibleMs]：最后一个"有声音"的位置，用来在结尾静音处切歌（< 0 = 未知 / 不适用）；
 *  - [rmsDb]：开头 / 中段 / 结尾三个窗口里"有声音部分"的均方根电平（dBFS，NaN = 未知），
 *    给没有 ReplayGain 标签的歌估算音量均衡。
 */
data class AudioAnalysis(val firstAudibleMs: Long, val lastAudibleMs: Long, val rmsDb: Float)

/**
 * 后台音频分析：只解码三个小窗口（开头 12 秒、中段 20 秒、结尾 30 秒），不是整首。
 * 结果按 "路径|文件大小|修改时间|阈值" 缓存，每首歌只分析一次；分析在单线程低优先级线程里排队进行。
 *
 * 从后往前找结尾的好处：静音后面如果又冒出隐藏曲目，最后一个有声音的位置就在文件末尾，
 * 尾部静音长度≈0，不会被误切。
 */
object TailSilence {

    private const val TAG = "AudioAnalysis"
    private const val HEAD_WINDOW_US = 12_000_000L
    private const val MID_WINDOW_US = 20_000_000L
    private const val TAIL_WINDOW_US = 30_000_000L
    private const val CHUNK_MS = 20
    private const val PREFS = "audio_analysis_cache_v2"

    /** 目标响度：有声部分 RMS = -16 dBFS（只做衰减，不放大，避免削波）。 */
    private const val TARGET_RMS_DB = -16f

    const val UNKNOWN = -1L

    private val mem = ConcurrentHashMap<String, AudioAnalysis>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Auralis-AudioAnalysis").also { it.isDaemon = true; it.priority = Thread.MIN_PRIORITY }
    }

    private fun cacheKey(path: String, thresholdDb: Float): String? {
        val f = File(path)
        if (!f.isFile) return null
        return "$path|${f.length()}|${f.lastModified()}|${thresholdDb.toInt()}"
    }

    private val NOT_APPLICABLE = AudioAnalysis(UNKNOWN, UNKNOWN, Float.NaN)

    /** 查询分析结果。null = 还没分析过（已在后台排队，下次再问）。 */
    fun lookupAnalysis(context: Context, path: String, thresholdDb: Float): AudioAnalysis? {
        val key = cacheKey(path, thresholdDb) ?: return NOT_APPLICABLE
        mem[key]?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(key, null)?.let { raw ->
            val parts = raw.split("|")
            if (parts.size == 3) {
                val a = AudioAnalysis(parts[0].toLongOrNull() ?: UNKNOWN, parts[1].toLongOrNull() ?: UNKNOWN, parts[2].toFloatOrNull() ?: Float.NaN)
                mem[key] = a
                return a
            }
        }
        if (inFlight.add(key)) {
            executor.execute {
                try {
                    val a = analyze(path, thresholdDb) ?: NOT_APPLICABLE
                    mem[key] = a
                    prefs.edit().putString(key, "${a.firstAudibleMs}|${a.lastAudibleMs}|${a.rmsDb}").apply()
                    Log.d(TAG, "分析完成 $path → first=${a.firstAudibleMs}ms last=${a.lastAudibleMs}ms rms=${a.rmsDb}dB")
                } catch (e: Throwable) {
                    mem[key] = NOT_APPLICABLE
                    Log.w(TAG, "分析失败 $path：${e.message}")
                } finally {
                    inFlight.remove(key)
                }
            }
        }
        return null
    }

    /** 兼容旧调用：只要"最后一个有声音的位置"。null = 还没分析；[UNKNOWN] = 不适用。 */
    fun lookup(context: Context, path: String, thresholdDb: Float): Long? =
        lookupAnalysis(context, path, thresholdDb)?.lastAudibleMs

    /**
     * 估算音量均衡增益（dB，≤ 0）。没有分析结果 / 无法估算时返回 null，调用方保持原音量。
     * 注意是"粗略估算"：只看三个窗口，没有 K 加权，目的是把明显过响的歌压下来，而不是做精确的 LUFS 对齐。
     */
    fun estimatedGainDb(context: Context, path: String): Float? {
        val thr = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE).getFloat("smart_cut_threshold_db", -60f)
        val a = lookupAnalysis(context, path, thr) ?: return null
        if (a.rmsDb.isNaN()) return null
        return (TARGET_RMS_DB - a.rmsDb).coerceIn(-12f, 0f)
    }

    fun clear(context: Context) {
        mem.clear()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    // ───────────────────────── 解码分析 ─────────────────────────

    private class Acc {
        var first = -1L          // 第一个有声音的块的起点（µs）
        var last = -1L           // 最后一个有声音的块的终点（µs）
        var sumSq = 0.0
        var n = 0L
        var unsupported = false
    }

    private fun analyze(path: String, thresholdDb: Float): AudioAnalysis? {
        val durationUs = readDurationUs(path) ?: return null
        val threshold = 10.0.pow(thresholdDb / 20.0).toFloat()

        val head = Acc(); val mid = Acc(); val tail = Acc()
        decodeWindow(path, threshold, 0L, minOf(HEAD_WINDOW_US, durationUs), head)
        if (durationUs > 90_000_000L) {
            val s = (durationUs * 0.4).toLong() - MID_WINDOW_US / 2
            decodeWindow(path, threshold, s, s + MID_WINDOW_US, mid)
        }
        decodeWindow(path, threshold, (durationUs - TAIL_WINDOW_US).coerceAtLeast(0L), Long.MAX_VALUE, tail)

        // 整个窗口都是静音 / 格式不支持：对应的值记为"未知"，调用方就什么都不做
        val first = if (head.unsupported || head.first < 0) UNKNOWN else head.first / 1000L
        val last = if (tail.unsupported || tail.last < 0) UNKNOWN else tail.last / 1000L
        var sumSq = 0.0; var n = 0L
        for (a in listOf(head, mid, tail)) if (!a.unsupported) { sumSq += a.sumSq; n += a.n }
        val rms = if (n > 0 && sumSq > 0) (10.0 * log10(sumSq / n)).toFloat() else Float.NaN
        return AudioAnalysis(first, last, rms)
    }

    private fun readDurationUs(path: String): Long? {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(path)
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true && f.containsKey(MediaFormat.KEY_DURATION)) {
                    return f.getLong(MediaFormat.KEY_DURATION)
                }
            }
            null
        } catch (e: Throwable) { null } finally { try { ex.release() } catch (_: Throwable) {} }
    }

    /** 解码 [startUs, endUs) 这一段，把每 20ms 一块的峰值 / 能量累计进 [acc]。 */
    private fun decodeWindow(path: String, threshold: Float, startUs: Long, endUs: Long, acc: Acc) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(path)
            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { trackIdx = i; format = f; break }
            }
            if (trackIdx < 0 || format == null) { acc.unsupported = true; return }
            extractor.selectTrack(trackIdx)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: run { acc.unsupported = true; return }
            if (startUs > 0L) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var encoding = AudioFormat.ENCODING_PCM_16BIT

            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val deadline = SystemClock.elapsedRealtime() + 15_000L

            while (!outputDone) {
                if (SystemClock.elapsedRealtime() > deadline) { acc.unsupported = true; return }
                if (!inputDone) {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = c.getInputBuffer(inIdx) ?: run { acc.unsupported = true; return }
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
                val outIdx = c.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = c.outputFormat
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        encoding = if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) of.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                   else AudioFormat.ENCODING_PCM_16BIT
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val out = c.getOutputBuffer(outIdx)
                            if (out != null) {
                                out.position(info.offset); out.limit(info.offset + info.size)
                                if (!scanBuffer(out, info.presentationTimeUs, sampleRate, channels, encoding, threshold, acc)) {
                                    acc.unsupported = true
                                    c.releaseOutputBuffer(outIdx, false)
                                    return
                                }
                            }
                        }
                        c.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "解码失败：${e.message}")
            acc.unsupported = true
        } finally {
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    /** 返回 false 表示不支持的 PCM 编码（调用方放弃这个窗口）。 */
    private fun scanBuffer(
        buf: ByteBuffer, startUs: Long, sampleRate: Int, channels: Int, encoding: Int, threshold: Float, acc: Acc
    ): Boolean {
        if (channels <= 0 || sampleRate <= 0) return true
        val chunkFrames = max(1, sampleRate * CHUNK_MS / 1000)
        buf.order(ByteOrder.LITTLE_ENDIAN)

        fun commit(chunkStartFrame: Int, chunkEndFrame: Int, peak: Float, sumSq: Double, samples: Int) {
            if (peak <= threshold) return
            val sUs = startUs + chunkStartFrame.toLong() * 1_000_000L / sampleRate
            val eUs = startUs + chunkEndFrame.toLong() * 1_000_000L / sampleRate
            if (acc.first < 0 || sUs < acc.first) acc.first = sUs
            if (eUs > acc.last) acc.last = eUs
            acc.sumSq += sumSq
            acc.n += samples
        }

        when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> {
                val sb = buf.asShortBuffer()
                val frames = sb.remaining() / channels
                var f = 0
                while (f < frames) {
                    val end = minOf(frames, f + chunkFrames)
                    var peak = 0f; var sumSq = 0.0
                    for (i in f until end) for (ch in 0 until channels) {
                        val v = sb.get(i * channels + ch) / 32768f
                        val av = abs(v)
                        if (av > peak) peak = av
                        sumSq += (v * v).toDouble()
                    }
                    commit(f, end, peak, sumSq, (end - f) * channels)
                    f = end
                }
            }
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val fb = buf.asFloatBuffer()
                val frames = fb.remaining() / channels
                var f = 0
                while (f < frames) {
                    val end = minOf(frames, f + chunkFrames)
                    var peak = 0f; var sumSq = 0.0
                    for (i in f until end) for (ch in 0 until channels) {
                        val v = fb.get(i * channels + ch)
                        if (v.isNaN()) continue
                        val av = abs(v)
                        if (av > peak) peak = av
                        sumSq += (v * v).toDouble()
                    }
                    commit(f, end, peak, sumSq, (end - f) * channels)
                    f = end
                }
            }
            else -> return false
        }
        return true
    }
}
