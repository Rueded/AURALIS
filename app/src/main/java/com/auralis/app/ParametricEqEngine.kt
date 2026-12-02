package com.auralis.app

import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 10-band Parametric / Graphic Equalizer backed by a double-precision RBJ Biquad DSP
 * AudioProcessor inside ExoPlayer's DefaultAudioSink (zero HAL AudioEffect buffer underruns
 * on high-rate USB DACs, sample-accurate Shelf/Peaking filter matching UI curve, and bit-transparent bypass).
 */
object ParametricEqEngine {
    private const val TAG = "ParametricEq"
    private const val PREFS = "MusicSyncPrefs"
    const val KEY_PEQ_BANDS = "peq_bands_10"
    const val KEY_PEQ_PREAMP = "peq_preamp_db"
    const val KEY_EQ_ENABLED = "eq_enabled"
    const val KEY_SHELF_ENDS = "peq_shelf_ends"

    val BAND_FREQS_HZ = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val BAND_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    data class AutoEqPreset(
        val name: String,
        val bandGainsDb: List<Float>,
        val preampDb: Float
    )

    internal data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    private var attachedSessionId: Int = 0
    @Volatile var enabledState: Boolean = false
        private set
    @Volatile var preampDbState: Float = 0f
        private set
    @Volatile var bandGainsState: FloatArray = FloatArray(BAND_FREQS_HZ.size)
        private set
    @Volatile var shelfEndsState: Boolean = true
        private set
    @Volatile var replayGainOffsetDb: Float = 0f
        private set
    @Volatile var bypassedForDirect: Boolean = false
        private set
    @Volatile var version: Int = 0
        private set
    @Volatile internal var sinkPipelineActiveCount: Int = 0

    var onPipelineActivationChanged: (() -> Unit)? = null

    fun isDspProcessingActive(): Boolean =
        !bypassedForDirect && (enabledState || abs(replayGainOffsetDb) > 0.05f)

    fun loadFromPrefs(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabledState = prefs.getBoolean(KEY_EQ_ENABLED, false)
        preampDbState = prefs.getFloat(KEY_PEQ_PREAMP, 0f).coerceIn(-12f, 6f)
        shelfEndsState = prefs.getBoolean(KEY_SHELF_ENDS, true)
        bandGainsState = readBandGains(context).toFloatArray()
        version++
    }

    fun setShelfEndsEnabled(context: Context, enabled: Boolean) {
        shelfEndsState = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SHELF_ENDS, enabled)
            .apply()
        version++
    }

    fun setReplayGainOffsetDb(context: Context, gainDb: Float) {
        val clamped = gainDb.coerceIn(-15f, 6f)
        if (abs(clamped - replayGainOffsetDb) < 0.001f) return
        replayGainOffsetDb = clamped
        version++
        maybeNotifyPipelineChange()
    }

    fun isAttached(): Boolean = attachedSessionId > 0 && !bypassedForDirect

    fun readBandGains(context: Context): MutableList<Float> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_PEQ_BANDS, null)
        if (!raw.isNullOrBlank()) {
            val parsed = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
            if (parsed.size == BAND_FREQS_HZ.size) {
                return parsed.map { it.coerceIn(-15f, 15f) }.toMutableList()
            }
        }
        return MutableList(BAND_FREQS_HZ.size) { 0f }
    }

    fun readPreampDb(context: Context): Float {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getFloat(KEY_PEQ_PREAMP, 0f)
            .coerceIn(-12f, 6f)
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_EQ_ENABLED, false)

    fun saveSettings(context: Context, enabled: Boolean, gainsDb: List<Float>, preampDb: Float) {
        val normalized = BAND_FREQS_HZ.indices.map { i -> (gainsDb.getOrNull(i) ?: 0f).coerceIn(-15f, 15f) }
        val clampedPreamp = preampDb.coerceIn(-12f, 6f)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_EQ_ENABLED, enabled)
            .putString(KEY_PEQ_BANDS, normalized.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) })
            .putFloat(KEY_PEQ_PREAMP, clampedPreamp)
            .apply()
        applyLiveIfAttached(enabled, normalized, clampedPreamp)
    }

    fun attach(context: Context, sessionId: Int, bypassForDspDirect: Boolean): Boolean {
        bypassedForDirect = bypassForDspDirect
        if (bypassForDspDirect || sessionId <= 0) {
            attachedSessionId = 0
            version++
            return false
        }
        attachedSessionId = sessionId
        loadFromPrefs(context)
        maybeNotifyPipelineChange()
        return true
    }

    fun applyFromPrefs(context: Context) {
        loadFromPrefs(context)
        maybeNotifyPipelineChange()
    }

    fun applyLiveIfAttached(enabled: Boolean, gainsDb: List<Float>, preampDb: Float) {
        enabledState = enabled
        preampDbState = preampDb.coerceIn(-12f, 6f)
        val arr = FloatArray(BAND_FREQS_HZ.size) { i -> (gainsDb.getOrNull(i) ?: 0f).coerceIn(-15f, 15f) }
        bandGainsState = arr
        version++
        maybeNotifyPipelineChange()
    }

    fun setBypassed(bypassed: Boolean, context: Context? = null) {
        bypassedForDirect = bypassed
        if (!bypassed && context != null) {
            loadFromPrefs(context)
        } else {
            version++
        }
        maybeNotifyPipelineChange()
    }

    fun release() {
        attachedSessionId = 0
        version++
    }

    private fun maybeNotifyPipelineChange() {
        val wantActive = isDspProcessingActive()
        val configuredActive = sinkPipelineActiveCount > 0
        if (wantActive != configuredActive) {
            try {
                onPipelineActivationChanged?.invoke()
            } catch (e: Throwable) {
                Log.w(TAG, "Pipeline reconfigure callback skipped: ${e.message}")
            }
        }
    }

    /**
     * Parses both AutoEQ GraphicEQ ("GraphicEQ: 25 -1.2; 40 0.5; ...")
     * and AutoEQ ParametricEQ ("Preamp: -4.1 dB\nFilter 1: ON PK Fc 105 Hz Gain -3.2 dB Q 0.71").
     */
    fun parseAutoEqText(rawText: String, fallbackName: String = "AutoEQ"): AutoEqPreset? {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        // 1. Check GraphicEQ format
        val graphicLine = lines.firstOrNull { it.startsWith("GraphicEQ:", ignoreCase = true) }
        if (graphicLine != null) {
            val pairs = graphicLine.substringAfter(":").split(";")
                .mapNotNull { entry ->
                    val parts = entry.trim().split(Regex("\\s+"))
                    if (parts.size >= 2) {
                        val f = parts[0].toFloatOrNull()
                        val g = parts[1].toFloatOrNull()
                        if (f != null && g != null && f > 0f) f to g else null
                    } else null
                }
                .sortedBy { it.first }
            if (pairs.isNotEmpty()) {
                val mapped = BAND_FREQS_HZ.map { targetFreq ->
                    interpolateLogFreq(pairs, targetFreq).coerceIn(-15f, 15f)
                }
                val maxBoost = mapped.maxOrNull()?.coerceAtLeast(0f) ?: 0f
                val preamp = (-maxBoost).coerceIn(-12f, 0f)
                return AutoEqPreset(fallbackName, mapped, preamp)
            }
        }

        // 2. Check ParametricEQ format
        var preampDb: Float? = null
        data class PeqFilter(val type: String, val fc: Float, val gain: Float, val q: Float)
        val filters = mutableListOf<PeqFilter>()
        val preampRe = Regex("""Preamp:\s*([+-]?\d+(?:\.\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
        val filterRe = Regex(
            """Filter\s+\d+:\s*ON\s+(PK|LSC|HSC|LS|HS)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:\.\d+)?)\s*dB(?:\s+Q\s+(\d+(?:\.\d+)?))?""",
            RegexOption.IGNORE_CASE
        )
        for (line in lines) {
            preampRe.find(line)?.let {
                preampDb = it.groupValues[1].toFloatOrNull()
            }
            filterRe.find(line)?.let { m ->
                val type = m.groupValues[1].uppercase()
                val fc = m.groupValues[2].toFloatOrNull() ?: return@let
                val gain = m.groupValues[3].toFloatOrNull() ?: return@let
                val q = m.groupValues[4].toFloatOrNull() ?: 0.707f
                if (fc > 0f && q > 0f) filters.add(PeqFilter(type, fc, gain, q))
            }
        }
        if (filters.isNotEmpty()) {
            val mapped = BAND_FREQS_HZ.map { freq ->
                var totalDb = 0.0
                for (f in filters) {
                    totalDb += biquadMagnitudeDb(f.type, f.fc.toDouble(), f.gain.toDouble(), f.q.toDouble(), freq.toDouble())
                }
                totalDb.toFloat().coerceIn(-15f, 15f)
            }
            val computedPreamp = (preampDb ?: -(mapped.maxOrNull()?.coerceAtLeast(0f) ?: 0f)).coerceIn(-12f, 6f)
            return AutoEqPreset(fallbackName, mapped, computedPreamp)
        }

        return null
    }

    private fun interpolateLogFreq(points: List<Pair<Float, Float>>, targetFreq: Float): Float {
        if (targetFreq <= points.first().first) return points.first().second
        if (targetFreq >= points.last().first) return points.last().second
        val targetLog = ln(targetFreq.toDouble())
        for (i in 0 until points.lastIndex) {
            val (f0, g0) = points[i]
            val (f1, g1) = points[i + 1]
            if (targetFreq in f0..f1) {
                val l0 = ln(f0.toDouble())
                val l1 = ln(f1.toDouble())
                val t = if (abs(l1 - l0) < 1e-9) 0.0 else (targetLog - l0) / (l1 - l0)
                return (g0 + (g1 - g0) * t).toFloat()
            }
        }
        return 0f
    }

    /** Computes standard RBJ Audio EQ Cookbook magnitude response (dB) at [evalFreq] for fs=48000 Hz. */
    private fun biquadMagnitudeDb(type: String, fc: Double, gainDb: Double, q: Double, evalFreq: Double): Double {
        if (abs(gainDb) < 0.001) return 0.0
        val fs = 48000.0
        val w0 = 2.0 * PI * (fc.coerceIn(10.0, fs * 0.48) / fs)
        val a = 10.0.pow(gainDb / 40.0)
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q.coerceAtLeast(0.05))
        val sqrtA2Alpha = 2.0 * sqrt(a) * alpha

        val b0: Double; val b1: Double; val b2: Double
        val a0: Double; val a1: Double; val a2: Double
        when (type) {
            "LSC", "LS" -> {
                b0 = a * ((a + 1) - (a - 1) * cosW0 + sqrtA2Alpha)
                b1 = 2 * a * ((a - 1) - (a + 1) * cosW0)
                b2 = a * ((a + 1) - (a - 1) * cosW0 - sqrtA2Alpha)
                a0 = (a + 1) + (a - 1) * cosW0 + sqrtA2Alpha
                a1 = -2 * ((a - 1) + (a + 1) * cosW0)
                a2 = (a + 1) + (a - 1) * cosW0 - sqrtA2Alpha
            }
            "HSC", "HS" -> {
                b0 = a * ((a + 1) + (a - 1) * cosW0 + sqrtA2Alpha)
                b1 = -2 * a * ((a - 1) + (a + 1) * cosW0)
                b2 = a * ((a + 1) + (a - 1) * cosW0 - sqrtA2Alpha)
                a0 = (a + 1) - (a - 1) * cosW0 + sqrtA2Alpha
                a1 = 2 * ((a - 1) - (a + 1) * cosW0)
                a2 = (a + 1) - (a - 1) * cosW0 - sqrtA2Alpha
            }
            else -> { // PK peaking EQ
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / a
            }
        }
        val w = 2.0 * PI * (evalFreq.coerceIn(10.0, fs * 0.49) / fs)
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -b1 * sinW - b2 * sin2W
        val denRe = a0 + a1 * cosW + a2 * cos2W
        val denIm = -a1 * sinW - a2 * sin2W
        val magSq = (numRe * numRe + numIm * numIm) / (denRe * denRe + denIm * denIm).coerceAtLeast(1e-18)
        return 10.0 * log10(magSq.coerceAtLeast(1e-18))
    }

    /**
     * Evaluates the summed biquad response of the 10 PEQ bands at [evalFreqHz].
     * When [shelfEnds] is true, bands 0 (31 Hz) and 9 (16 kHz) act as Low/High Shelf filters.
     */
    fun evaluateCombinedResponseDb(
        gainsDb: List<Float>,
        evalFreqHz: Float,
        shelfEnds: Boolean = true
    ): Float {
        var total = 0.0
        for (i in BAND_FREQS_HZ.indices) {
            val g = gainsDb.getOrElse(i) { 0f }.toDouble()
            if (abs(g) < 0.01) continue
            val type = when {
                shelfEnds && i == 0 -> "LS"
                shelfEnds && i == BAND_FREQS_HZ.lastIndex -> "HS"
                else -> "PK"
            }
            val q = if (type == "PK") 1.41 else 0.707
            total += biquadMagnitudeDb(type, BAND_FREQS_HZ[i].toDouble(), g, q, evalFreqHz.toDouble())
        }
        return total.toFloat().coerceIn(-18f, 18f)
    }
}
