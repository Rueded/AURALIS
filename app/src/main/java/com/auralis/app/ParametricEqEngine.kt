package com.auralis.app

import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.util.Log
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 10-band Parametric / Graphic Equalizer backed by Android's DynamicsProcessing (API 29+),
 * supporting Preamp headroom, live per-band gain updates, and AutoEQ preset import.
 */
object ParametricEqEngine {
    private const val TAG = "ParametricEq"
    private const val PREFS = "MusicSyncPrefs"
    const val KEY_PEQ_BANDS = "peq_bands_10"
    const val KEY_PEQ_PREAMP = "peq_preamp_db"
    const val KEY_EQ_ENABLED = "eq_enabled"

    val BAND_FREQS_HZ = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val BAND_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    private val BAND_CUTOFFS_HZ = floatArrayOf(44f, 88f, 177f, 355f, 707f, 1414f, 2828f, 5657f, 11314f, 22050f)

    data class AutoEqPreset(
        val name: String,
        val bandGainsDb: List<Float>,
        val preampDb: Float
    )

    private var dp: DynamicsProcessing? = null
    private var attachedSessionId: Int = 0
    @Volatile var replayGainOffsetDb: Float = 0f
        private set

    fun setReplayGainOffsetDb(context: Context, gainDb: Float) {
        replayGainOffsetDb = gainDb.coerceIn(-15f, 6f)
        applyFromPrefs(context)
    }

    fun isAttached(): Boolean = dp != null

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
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_EQ_ENABLED, enabled)
            .putString(KEY_PEQ_BANDS, normalized.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) })
            .putFloat(KEY_PEQ_PREAMP, preampDb.coerceIn(-12f, 6f))
            .apply()
        applyLiveIfAttached(enabled, normalized, preampDb)
    }

    fun attach(context: Context, sessionId: Int, bypassForDspDirect: Boolean): Boolean {
        if (bypassForDspDirect || sessionId <= 0) {
            release()
            return false
        }
        return try {
            release()
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true,
                BAND_FREQS_HZ.size,
                false,
                0,
                false,
                0,
                false
            ).build()
            val instance = DynamicsProcessing(0, sessionId, config)
            dp = instance
            attachedSessionId = sessionId
            applyFromPrefs(context)
            true
        } catch (e: Throwable) {
            Log.w(TAG, "DynamicsProcessing attach unavailable, falling back: ${e.message}")
            release()
            false
        }
    }

    fun applyFromPrefs(context: Context) {
        val enabled = isEnabled(context)
        val gains = readBandGains(context)
        val preamp = readPreampDb(context)
        applyLiveIfAttached(enabled, gains, preamp)
    }

    fun applyLiveIfAttached(enabled: Boolean, gainsDb: List<Float>, preampDb: Float) {
        val instance = dp ?: return
        try {
            val needActive = enabled || kotlin.math.abs(replayGainOffsetDb) > 0.05f
            instance.enabled = needActive
            if (!needActive) return
            val totalGainDb = (preampDb + replayGainOffsetDb).coerceIn(-15f, 6f)
            instance.setInputGainAllChannelsTo(totalGainDb)
            val eq = DynamicsProcessing.Eq(enabled, enabled, BAND_FREQS_HZ.size)
            for (i in BAND_FREQS_HZ.indices) {
                val gain = if (enabled) (gainsDb.getOrNull(i) ?: 0f).coerceIn(-15f, 15f) else 0f
                val band = DynamicsProcessing.EqBand(enabled, BAND_CUTOFFS_HZ[i], gain)
                eq.setBand(i, band)
            }
            instance.setPreEqAllChannelsTo(eq)
        } catch (e: Throwable) {
            Log.w(TAG, "applyLiveIfAttached failed: ${e.message}")
        }
    }

    fun setBypassed(bypassed: Boolean, context: Context? = null) {
        val instance = dp ?: return
        try {
            if (bypassed) {
                instance.enabled = false
            } else if (context != null) {
                applyFromPrefs(context)
            }
        } catch (_: Throwable) {}
    }

    fun release() {
        try { dp?.release() } catch (_: Throwable) {}
        dp = null
        attachedSessionId = 0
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
}
