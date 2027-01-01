package com.auralis.app

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

// ─────────────────────────────────────────────────────────────────────────────
// 音频分析数据与频谱可视化拦截 AudioSink
// ─────────────────────────────────────────────────────────────────────────────

object VisualizerData {
    @Volatile var amplitude: Float = 0f
    @Volatile var isPlaying: Boolean = false
    @Volatile var lastFrameElapsedMs: Long = 0L
    @Volatile var lastPostEqFrameElapsedMs: Long = 0L
    @Volatile var postEqRtaEnabled: Boolean = false
    @Volatile var activePlayerSlot: Int = 0
    private val activeSinkCount = java.util.concurrent.atomic.AtomicInteger(0)
    val fftBands = FloatArray(128)
    /** 0..1，已做 dB 映射 + 高频倾斜补偿，专门给律动条 / 极细 EQ 用（高频也能明显跳动）。 */
    val fftBandsDb = FloatArray(128)
    /** 严格锁定 20Hz..20kHz 对数坐标（与 ProEqAnalyzerCanvas 1:1 对齐，兼容 44.1k~384kHz 采样率）的 Pre-EQ 64 段实时频谱。 */
    val eqPreRta64 = FloatArray(64)
    /** 经 ParametricEqAudioProcessor（Preamp + Biquads + 软限幅）处理后的真实 Post-EQ 64 段实时频谱。 */
    val eqPostRta64 = FloatArray(64)

    private const val POST_FFT_STD = 4096
    private const val POST_FFT_HIRES = 8192
    private val postAccum = FloatArray(POST_FFT_HIRES)
    private var postAccumPos = 0
    private var postAccumTarget = POST_FFT_STD
    private val postFftExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Auralis-PostEq-FFT").also { it.isDaemon = true }
    }

    fun onSinkPlay(slot: Int = 0) {
        activePlayerSlot = slot
        activeSinkCount.incrementAndGet()
        isPlaying = true
    }

    fun onSinkStopOrPause() {
        val remaining = activeSinkCount.updateAndGet { cur -> if (cur > 0) cur - 1 else 0 }
        if (remaining == 0) {
            isPlaying = false
            clear()
        }
    }

    fun setPostEqRtaRequested(enabled: Boolean) {
        postEqRtaEnabled = enabled
        if (!enabled) {
            postAccumPos = 0
            eqPostRta64.fill(0f)
            lastPostEqFrameElapsedMs = 0L
        }
    }

    /** 由 ParametricEqAudioProcessor 在完成 Preamp + Biquad + 软限幅后实时喂入单声道采样（仅在 EQ 面板打开且播放时调用）。 */
    fun pushPostEqSample(mono: Float, sampleRate: Int) {
        if (!postEqRtaEnabled || !isPlaying) return
        val desiredSize = if (sampleRate > 48_000) POST_FFT_HIRES else POST_FFT_STD
        if (postAccumTarget != desiredSize) {
            postAccumTarget = desiredSize
            postAccumPos = 0
        }
        postAccum[postAccumPos++] = mono
        if (postAccumPos >= postAccumTarget) {
            val n = postAccumTarget
            postAccumPos = 0
            val snapshot = postAccum.copyOf(n)
            val sr = sampleRate.coerceAtLeast(8_000)
            lastPostEqFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
            postFftExecutor.submit {
                try {
                    if (!postEqRtaEnabled || !isPlaying) return@submit
                    val spectrum = computeFftMagnitude(snapshot)
                    if (!postEqRtaEnabled || !isPlaying) return@submit
                    projectLogSpectrumDb(
                        spectrum = spectrum,
                        sampleRate = sr,
                        minFreq = 20.0,
                        maxFreq = 20_000.0,
                        outDb = eqPostRta64,
                        outLinear = null,
                        dbFloor = EQ_RTA_DB_FLOOR,
                        dbCeil = EQ_RTA_DB_CEIL
                    )
                    lastPostEqFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
                } catch (_: Exception) {}
            }
        }
    }

    fun clearPostEq() {
        postAccumPos = 0
        eqPostRta64.fill(0f)
        lastPostEqFrameElapsedMs = 0L
    }

    fun clear() {
        amplitude = 0f
        fftBands.fill(0f)
        fftBandsDb.fill(0f)
        eqPreRta64.fill(0f)
        clearPostEq()
    }

    private const val DB_FLOOR = -85f
    private const val DB_CEIL = -14f
    // Studio EQ RTA 留出额外 10 dB 顶部余量（-84..-4 dB = 80 dB 动态范围），大幅拉高 EQ 频段时频谱不会提前顶到天花板削平
    internal const val EQ_RTA_DB_FLOOR = -84f
    internal const val EQ_RTA_DB_CEIL = -4f

    /** Cooley-Tukey Radix-2 Hann 加窗幅值谱（长度须为 2 的幂）。 */
    internal fun computeFftMagnitude(pcm: FloatArray): FloatArray {
        val n = pcm.size
        val re = FloatArray(n) { i ->
            pcm[i] * (0.5f - 0.5f * kotlin.math.cos(2.0 * Math.PI * i / (n - 1)).toFloat())
        }
        val im = FloatArray(n)
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= n) {
            val hl = len / 2
            val ang = -2.0 * Math.PI / len
            val wRe = kotlin.math.cos(ang).toFloat()
            val wIm = kotlin.math.sin(ang).toFloat()
            var k = 0
            while (k < n) {
                var cRe = 1f
                var cIm = 0f
                for (l in 0 until hl) {
                    val uRe = re[k + l]
                    val uIm = im[k + l]
                    val vRe = re[k + l + hl] * cRe - im[k + l + hl] * cIm
                    val vIm = re[k + l + hl] * cIm + im[k + l + hl] * cRe
                    re[k + l] = uRe + vRe
                    im[k + l] = uIm + vIm
                    re[k + l + hl] = uRe - vRe
                    im[k + l + hl] = uIm - vIm
                    val nCRe = cRe * wRe - cIm * wIm
                    cIm = cRe * wIm + cIm * wRe
                    cRe = nCRe
                }
                k += len
            }
            len *= 2
        }
        val scale = 1f / (n / 2)
        return FloatArray(n / 2) { i ->
            kotlin.math.sqrt((re[i] * re[i] + im[i] * im[i]).toDouble()).toFloat() * scale
        }
    }

    /**
     * 将线性 FFT 幅值谱投影到对数频带（支持任意采样率 44.1k~384kHz 精准对齐 20Hz..20kHz），
     * 低频子 bin 使用线性插值保证 20–100Hz 曲线顺滑，高频施加 +3 dB/oct 粉噪视觉倾斜补偿。
     */
    internal fun projectLogSpectrumDb(
        spectrum: FloatArray,
        sampleRate: Int,
        minFreq: Double,
        maxFreq: Double,
        outDb: FloatArray,
        outLinear: FloatArray? = null,
        smoothing: Boolean = true,
        dbFloor: Float = DB_FLOOR,
        dbCeil: Float = DB_CEIL
    ) {
        val maxBin = spectrum.size
        if (maxBin <= 1) return
        val nyquist = (sampleRate / 2.0).coerceAtLeast(100.0)
        val bandCount = outDb.size
        val ratio = maxFreq / minFreq
        for (band in 0 until bandCount) {
            val fLow = minFreq * Math.pow(ratio, band.toDouble() / bandCount)
            val fHigh = minFreq * Math.pow(ratio, (band + 1.0) / bandCount)
            val fCenter = kotlin.math.sqrt(fLow * fHigh)

            val peak: Float
            val avg: Float
            if (fLow >= nyquist) {
                peak = 0f
                avg = 0f
            } else {
                val exactLow = (fLow / nyquist) * maxBin
                val exactHigh = (fHigh.coerceAtMost(nyquist) / nyquist) * maxBin
                val bLow = exactLow.toInt().coerceIn(0, maxBin - 1)
                val bHigh = exactHigh.toInt().coerceIn(bLow, maxBin - 1)
                if (bHigh <= bLow) {
                    val exactCenter = ((fCenter.coerceAtMost(nyquist) / nyquist) * maxBin).coerceIn(0.0, (maxBin - 1).toDouble())
                    val i0 = exactCenter.toInt().coerceIn(0, maxBin - 1)
                    val i1 = (i0 + 1).coerceAtMost(maxBin - 1)
                    val frac = (exactCenter - i0).toFloat()
                    val interp = spectrum[i0] * (1f - frac) + spectrum[i1] * frac
                    peak = interp
                    avg = interp
                } else {
                    var sum = 0f
                    var p = 0f
                    var cnt = 0
                    for (b in bLow..bHigh) {
                        val v = spectrum[b]
                        sum += v
                        if (v > p) p = v
                        cnt++
                    }
                    peak = p
                    avg = if (cnt > 0) sum / cnt else 0f
                }
            }

            if (outLinear != null && band < outLinear.size) {
                outLinear[band] = if (smoothing) outLinear[band] * 0.6f + avg * 0.4f else avg
            }
            val db = 20f * kotlin.math.log10(peak + 1e-9f)
            val tiltDb = if (fCenter > 100.0) 3f * (kotlin.math.ln(fCenter / 100.0) / kotlin.math.ln(2.0)).toFloat() else 0f
            val norm = ((db + tiltDb - dbFloor) / (dbCeil - dbFloor)).coerceIn(0f, 1f)
            if (smoothing) {
                val prev = outDb[band]
                outDb[band] = if (norm > prev) prev * 0.3f + norm * 0.7f else prev * 0.6f + norm * 0.4f
            } else {
                outDb[band] = norm
            }
        }
    }
}

@UnstableApi
class VisualizerInterceptingAudioSink(
    private val delegate: AudioSink,
    private val context: Context,
    private val playerSlot: Int = 0,
    private val onFormatConfigured: ((sampleRate: Int, pcmEncoding: Int) -> Unit)? = null
) : AudioSink by delegate {

    private var currentEncoding = C.ENCODING_INVALID
    private var currentChannels = 2
    private var currentSampleRate = 44100
    @Volatile private var isRawPcm = true
    @Volatile private var sinkPlaying = false

    private var filterStateL = 0f
    private var filterStateR = 0f
    private val alphaLpf = 0.15f

    private val FFT_STD = 4096
    private val FFT_HIRES = 8192
    private val fftAccum = FloatArray(FFT_HIRES)
    private var fftAccumPos = 0
    private var fftTargetSize = FFT_STD

    private val fftExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Auralis-FFT").also { it.isDaemon = true }
    }

    override fun play() {
        if (!sinkPlaying) {
            sinkPlaying = true
            VisualizerData.onSinkPlay(playerSlot)
        }
        delegate.play()
    }

    override fun pause() {
        if (sinkPlaying) {
            sinkPlaying = false
            VisualizerData.onSinkStopOrPause()
        }
        fftAccumPos = 0
        delegate.pause()
    }

    override fun flush() {
        fftAccumPos = 0
        if (!VisualizerData.isPlaying) VisualizerData.clear()
        delegate.flush()
    }

    override fun reset() {
        if (sinkPlaying) {
            sinkPlaying = false
            VisualizerData.onSinkStopOrPause()
        }
        fftAccumPos = 0
        delegate.reset()
    }

    override fun configure(
        inputFormat: Format,
        specifiedBufferSize: Int,
        outputChannels: IntArray?
    ) {
        val mime = inputFormat.sampleMimeType
        isRawPcm = mime == null || mime == MimeTypes.AUDIO_RAW
        currentEncoding = if (isRawPcm) inputFormat.pcmEncoding else C.ENCODING_INVALID
        currentChannels = inputFormat.channelCount
        currentSampleRate = if (inputFormat.sampleRate > 0) inputFormat.sampleRate else 44100
        if (!isRawPcm) {
            VisualizerData.clear()
        }
        onFormatConfigured?.invoke(currentSampleRate, currentEncoding)
        delegate.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        if (PlaybackService.dsdRenderInfo.value.isDop) {
            VisualizerData.clear()
            return delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        val startPos = buffer.position()
        val snapshotSlice = if (sinkPlaying && isRawPcm && buffer.remaining() > 0 && currentChannels > 0) {
            buffer.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
        } else null

        val handled = delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val consumedBytes = (buffer.position() - startPos).coerceAtLeast(0)

        // 只分析 delegate 实际消耗掉的 PCM 字节且处于播放态；暂停/缓冲满被拒绝的重复 buffer 绝不送入 FFT！
        if (sinkPlaying && snapshotSlice != null && consumedBytes > 0) {
            VisualizerData.activePlayerSlot = playerSlot
            VisualizerData.lastFrameElapsedMs = android.os.SystemClock.elapsedRealtime()
            val readBuffer = snapshotSlice
            readBuffer.limit((startPos + consumedBytes).coerceAtMost(readBuffer.capacity()))
            var sumSq = 0f
            var count = 0
            try {
                when (currentEncoding) {
                    C.ENCODING_PCM_FLOAT -> {
                        val fb = readBuffer.asFloatBuffer()
                        val frames = fb.remaining() / currentChannels
                        for (i in 0 until frames) {
                            var l = fb.get()
                            var r = if (currentChannels > 1) fb.get() else l
                            if (currentChannels > 2) fb.position(fb.position() + currentChannels - 2)
                            if (l.isNaN() || l.isInfinite()) l = 0f
                            if (r.isNaN() || r.isInfinite()) r = 0f
                            filterStateL += alphaLpf * (l - filterStateL)
                            filterStateR += alphaLpf * (r - filterStateR)
                            val mono = (filterStateL + filterStateR) * 0.5f
                            sumSq += mono * mono
                            count++
                            accumulateMono((l + r) * 0.5f)
                        }
                    }
                    C.ENCODING_PCM_16BIT -> {
                        val sb = readBuffer.asShortBuffer()
                        val frames = sb.remaining() / currentChannels
                        for (i in 0 until frames) {
                            val l = sb.get() / 32768f
                            val r = if (currentChannels > 1) sb.get() / 32768f else l
                            if (currentChannels > 2) sb.position(sb.position() + currentChannels - 2)
                            filterStateL += alphaLpf * (l - filterStateL)
                            filterStateR += alphaLpf * (r - filterStateR)
                            val mono = (filterStateL + filterStateR) * 0.5f
                            sumSq += mono * mono
                            count++
                            accumulateMono((l + r) * 0.5f)
                        }
                    }
                    C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT -> {
                        val is24 = currentEncoding == C.ENCODING_PCM_24BIT
                        val bps = if (is24) 3 else 4
                        val maxVal = if (is24) 8388608f else 2147483648f
                        val frames = readBuffer.remaining() / (bps * currentChannels)
                        for (i in 0 until frames) {
                            val intL: Int
                            val intR: Int
                            if (is24) {
                                val b1 = readBuffer.get().toInt() and 0xFF
                                val b2 = readBuffer.get().toInt() and 0xFF
                                val b3 = readBuffer.get().toInt()
                                intL = b1 or (b2 shl 8) or (b3 shl 16)
                                if (currentChannels > 1) {
                                    val b1R = readBuffer.get().toInt() and 0xFF
                                    val b2R = readBuffer.get().toInt() and 0xFF
                                    val b3R = readBuffer.get().toInt()
                                    intR = b1R or (b2R shl 8) or (b3R shl 16)
                                } else intR = intL
                            } else {
                                intL = readBuffer.getInt()
                                intR = if (currentChannels > 1) readBuffer.getInt() else intL
                            }
                            if (currentChannels > 2) {
                                readBuffer.position(readBuffer.position() + (currentChannels - 2) * bps)
                            }
                            val sL = intL / maxVal
                            val sR = intR / maxVal
                            filterStateL += alphaLpf * (sL - filterStateL)
                            filterStateR += alphaLpf * (sR - filterStateR)
                            val mono = (filterStateL + filterStateR) * 0.5f
                            sumSq += mono * mono
                            count++
                            accumulateMono((sL + sR) * 0.5f)
                        }
                    }
                }
                if (count > 0 && sinkPlaying) {
                    val rms = kotlin.math.sqrt(sumSq / count)
                    if (!rms.isNaN() && !rms.isInfinite()) VisualizerData.amplitude = rms
                }
            } catch (_: Exception) {}
        }
        return handled
    }

    private fun accumulateMono(sample: Float) {
        val desired = if (currentSampleRate > 48_000) FFT_HIRES else FFT_STD
        if (fftTargetSize != desired) {
            fftTargetSize = desired
            fftAccumPos = 0
        }
        fftAccum[fftAccumPos++] = sample
        if (fftAccumPos >= fftTargetSize) {
            val n = fftTargetSize
            fftAccumPos = 0
            val snapshot = fftAccum.copyOf(n)
            val sr = currentSampleRate
            fftExecutor.submit {
                try {
                    if (!sinkPlaying) return@submit
                    val spectrum = VisualizerData.computeFftMagnitude(snapshot)
                    if (!sinkPlaying) return@submit
                    VisualizerData.projectLogSpectrumDb(
                        spectrum = spectrum,
                        sampleRate = sr,
                        minFreq = 20.0,
                        maxFreq = (sr / 2.0).coerceAtLeast(200.0),
                        outDb = VisualizerData.fftBandsDb,
                        outLinear = VisualizerData.fftBands
                    )
                    if (VisualizerData.postEqRtaEnabled) {
                        VisualizerData.projectLogSpectrumDb(
                            spectrum = spectrum,
                            sampleRate = sr,
                            minFreq = 20.0,
                            maxFreq = 20_000.0,
                            outDb = VisualizerData.eqPreRta64,
                            outLinear = null,
                            dbFloor = VisualizerData.EQ_RTA_DB_FLOOR,
                            dbCeil = VisualizerData.EQ_RTA_DB_CEIL
                        )
                    }
                } catch (_: Exception) {}
            }
        }
    }
}
