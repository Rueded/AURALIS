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

data class AudioQualityAnalysis(
    val detectedCutoffHz: Int,
    val estimatedSource: String,
    val highFreqEnergyRatio: Float,
    val isSuspect: Boolean
)

object VisualizerData {
    @Volatile var amplitude: Float = 0f
    val fftBands = FloatArray(128)
    /** 0..1，已做 dB 映射 + 高频倾斜补偿，专门给律动条 / 极细 EQ 用（高频也能明显跳动）。 */
    val fftBandsDb = FloatArray(128)
    @Volatile var qualityAnalysis: AudioQualityAnalysis? = null
}

@UnstableApi
class VisualizerInterceptingAudioSink(
    private val delegate: AudioSink,
    private val context: Context,
    private val onFormatConfigured: ((sampleRate: Int, pcmEncoding: Int) -> Unit)? = null
) : AudioSink by delegate {

    private var currentEncoding = C.ENCODING_INVALID
    private var currentChannels = 2
    private var currentSampleRate = 44100
    @Volatile private var isRawPcm = true

    private var filterStateL = 0f
    private var filterStateR = 0f
    private val alphaLpf = 0.15f

    private val FFT_SIZE = 4096
    private val fftAccum = FloatArray(FFT_SIZE)
    private var fftAccumPos = 0

    private val fftExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Auralis-FFT").also { it.isDaemon = true }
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
            VisualizerData.amplitude = 0f
            VisualizerData.fftBands.fill(0f)
            VisualizerData.fftBandsDb.fill(0f)
            VisualizerData.qualityAnalysis = null
        }
        onFormatConfigured?.invoke(currentSampleRate, currentEncoding)
        delegate.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        val remaining = buffer.remaining()
        if (PlaybackService.dsdRenderInfo.value.isDop) {
            VisualizerData.amplitude = 0f
            VisualizerData.fftBandsDb.fill(0f)
            return delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        if (isRawPcm && remaining > 0 && currentChannels > 0) {
            val readBuffer = buffer.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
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
                if (count > 0) {
                    val rms = kotlin.math.sqrt(sumSq / count)
                    if (!rms.isNaN() && !rms.isInfinite()) VisualizerData.amplitude = rms
                }
            } catch (_: Exception) {}
        }
        return delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    private fun accumulateMono(sample: Float) {
        fftAccum[fftAccumPos++] = sample
        if (fftAccumPos >= FFT_SIZE) {
            fftAccumPos = 0
            val snapshot = fftAccum.copyOf()
            val sr = currentSampleRate
            fftExecutor.submit {
                try {
                    val spectrum = computeFFT(snapshot)
                    updateFftBands(spectrum, sr)
                    if (shouldRunQualityAnalysis()) VisualizerData.qualityAnalysis = analyzeQuality(spectrum, sr)
                } catch (_: Exception) {}
            }
        }
    }

    private var qualityAnalysisCounter = 0
    private fun shouldRunQualityAnalysis() = (++qualityAnalysisCounter % 20 == 0)

    private fun computeFFT(pcm: FloatArray): FloatArray {
        val n = pcm.size
        val re = FloatArray(n) { i -> pcm[i] * (0.5f - 0.5f * kotlin.math.cos(2.0 * Math.PI * i / (n - 1)).toFloat()) }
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
        return FloatArray(n / 2) { i -> kotlin.math.sqrt((re[i] * re[i] + im[i] * im[i]).toDouble()).toFloat() / (n / 2) }
    }

    private fun updateFftBands(spectrum: FloatArray, sampleRate: Int) {
        val maxBin = spectrum.size
        val nyquist = sampleRate / 2.0
        val minFreq = 20.0
        val maxFreq = nyquist
        for (band in 0 until 128) {
            val fLow = minFreq * (maxFreq / minFreq).pow(band.toDouble() / 128)
            val fHigh = minFreq * (maxFreq / minFreq).pow((band + 1.0) / 128)
            val bLow = ((fLow / nyquist) * maxBin).toInt().coerceIn(0, maxBin - 1)
            val bHigh = ((fHigh / nyquist) * maxBin).toInt().coerceIn(bLow + 1, maxBin)
            val avg = spectrum.slice(bLow until bHigh).average().toFloat()
            VisualizerData.fftBands[band] = VisualizerData.fftBands[band] * 0.6f + avg * 0.4f

            var peak = 0f
            for (b in bLow until bHigh) if (spectrum[b] > peak) peak = spectrum[b]
            val db = 20f * kotlin.math.log10(peak + 1e-9f)
            val fCenter = kotlin.math.sqrt(fLow * fHigh)
            val tiltDb = if (fCenter > 100.0) 3f * (kotlin.math.ln(fCenter / 100.0) / kotlin.math.ln(2.0)).toFloat() else 0f
            val norm = ((db + tiltDb - DB_FLOOR) / (DB_CEIL - DB_FLOOR)).coerceIn(0f, 1f)
            val prev = VisualizerData.fftBandsDb[band]
            VisualizerData.fftBandsDb[band] = if (norm > prev) prev * 0.3f + norm * 0.7f else prev * 0.6f + norm * 0.4f
        }
    }

    private val DB_FLOOR = -85f
    private val DB_CEIL = -14f

    private fun Double.pow(exp: Double) = Math.pow(this, exp)

    private fun analyzeQuality(spectrum: FloatArray, sampleRate: Int): AudioQualityAnalysis {
        val nyquist = sampleRate / 2
        val binHz = nyquist.toFloat() / spectrum.size
        val totalEnergy = spectrum.sumOf { (it * it).toDouble() }.toFloat().coerceAtLeast(1e-10f)
        val bin16k = (16000 / binHz).toInt().coerceIn(0, spectrum.size - 1)
        val bin20k = (20000 / binHz).toInt().coerceIn(0, spectrum.size - 1)
        val highFreqEnergy = spectrum.slice(bin16k..bin20k).sumOf { (it * it).toDouble() }.toFloat()
        val ratio = highFreqEnergy / totalEnergy
        var cutoffHz = nyquist
        val noiseFloor = totalEnergy * 0.00001f
        for (i in bin20k downTo 0) {
            if (spectrum[i] * spectrum[i] > noiseFloor) { cutoffHz = (i * binHz).toInt(); break }
        }
        val isSuspect = cutoffHz < 19000 && ratio < 0.0005f
        val estimatedSource = when {
            cutoffHz >= 20000 -> context.getString(R.string.audio_quality_hires_verified)
            cutoffHz >= 19500 -> context.getString(R.string.audio_quality_maybe_mp3_320)
            cutoffHz >= 18000 -> context.getString(R.string.audio_quality_suspect_mp3_256)
            cutoffHz >= 16000 -> context.getString(R.string.audio_quality_suspect_mp3_128_192)
            cutoffHz >= 14000 -> context.getString(R.string.audio_quality_suspect_aac_low_bitrate)
            else -> context.getString(R.string.audio_quality_suspect_very_low_bitrate)
        }
        return AudioQualityAnalysis(cutoffHz, estimatedSource, ratio, isSuspect)
    }
}
