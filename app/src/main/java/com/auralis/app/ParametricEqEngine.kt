package com.auralis.app

import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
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
    const val KEY_CUSTOM_PEQ_FILTERS = "peq_exact_filters_json"
    const val KEY_CHANNEL_BALANCE_DB = "peq_balance_db"
    const val KEY_MONO_MIX = "peq_mono_mix"

    val BAND_FREQS_HZ = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val BAND_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

    data class ParametricFilterBand(
        val type: String, // "PK", "LS", "HS"
        val freqHz: Float,
        val gainDb: Float,
        val q: Float
    )

    data class AutoEqPreset(
        val name: String,
        val bandGainsDb: List<Float>,
        val preampDb: Float,
        val exactFilters: List<ParametricFilterBand> = emptyList()
    )

    internal data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    private var attachedSessionId: Int = 0
    @Volatile private var hasLoadedInitialPrefs: Boolean = false
    @Volatile var enabledState: Boolean = false
        private set
    @Volatile var preampDbState: Float = 0f
        private set
    @Volatile var bandGainsState: FloatArray = FloatArray(BAND_FREQS_HZ.size)
        private set
    @Volatile var shelfEndsState: Boolean = true
        private set
    @Volatile var exactFiltersState: List<ParametricFilterBand> = emptyList()
        private set
    @Volatile var balanceDbState: Float = 0f
        private set
    @Volatile var monoMixState: Boolean = false
        private set
    private val replayGainBySlot = FloatArray(2) { 0f }
    @Volatile var replayGainOffsetDb: Float = 0f
        private set
    @Volatile var bypassedForDirect: Boolean = false
        private set
    @Volatile var version: Int = 0
        private set

    fun getReplayGainOffsetDb(playerSlot: Int): Float =
        if (playerSlot in replayGainBySlot.indices) replayGainBySlot[playerSlot] else replayGainOffsetDb

    fun isDspProcessingActive(playerSlot: Int = 0): Boolean =
        !bypassedForDirect && (
            enabledState ||
                abs(getReplayGainOffsetDb(playerSlot)) > 0.05f ||
                abs(balanceDbState) > 0.05f ||
                monoMixState
            )

    fun loadFromPrefs(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabledState = prefs.getBoolean(KEY_EQ_ENABLED, false)
        preampDbState = prefs.getFloat(KEY_PEQ_PREAMP, 0f).coerceIn(-20f, 6f)
        shelfEndsState = prefs.getBoolean(KEY_SHELF_ENDS, true)
        bandGainsState = readBandGains(context).toFloatArray()
        exactFiltersState = readExactFilters(context)
        balanceDbState = prefs.getFloat(KEY_CHANNEL_BALANCE_DB, 0f).coerceIn(-12f, 12f)
        monoMixState = prefs.getBoolean(KEY_MONO_MIX, false)
        hasLoadedInitialPrefs = true
        version++
    }

    fun readExactFilters(context: Context): List<ParametricFilterBand> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_PEQ_FILTERS, null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            val list = ArrayList<ParametricFilterBand>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val type = obj.optString("type", "PK").uppercase()
                val freq = obj.optDouble("fc", 1000.0).toFloat()
                val gain = obj.optDouble("gain", 0.0).toFloat()
                val q = obj.optDouble("q", 0.707).toFloat()
                if (freq > 10f && q > 0.05f) {
                    list.add(ParametricFilterBand(type, freq, gain.coerceIn(-24f, 24f), q.coerceIn(0.05f, 20f)))
                }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveExactFilters(context: Context, filters: List<ParametricFilterBand>) {
        val normalized = filters.filter { it.freqHz > 10f && it.q > 0.05f }
            .map { it.copy(type = when (it.type.uppercase()) { "LSC", "LS" -> "LS"; "HSC", "HS" -> "HS"; else -> "PK" }, gainDb = it.gainDb.coerceIn(-24f, 24f), q = it.q.coerceIn(0.05f, 20f)) }
        val arr = org.json.JSONArray()
        normalized.forEach { f ->
            arr.put(org.json.JSONObject().apply {
                put("type", f.type)
                put("fc", f.freqHz.toDouble())
                put("gain", f.gainDb.toDouble())
                put("q", f.q.toDouble())
            })
        }
        exactFiltersState = normalized
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CUSTOM_PEQ_FILTERS, if (normalized.isEmpty()) "" else arr.toString())
            .apply()
        version++
    }

    fun clearExactFilters(context: Context) {
        if (exactFiltersState.isEmpty() &&
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CUSTOM_PEQ_FILTERS, "").isNullOrEmpty()
        ) return
        saveExactFilters(context, emptyList())
    }

    fun setChannelBalanceDb(context: Context, balanceDb: Float) {
        val clamped = balanceDb.coerceIn(-12f, 12f)
        balanceDbState = clamped
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_CHANNEL_BALANCE_DB, clamped)
            .apply()
        version++
    }

    fun setMonoMix(context: Context, enabled: Boolean) {
        monoMixState = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_MONO_MIX, enabled)
            .apply()
        version++
    }

    fun setShelfEndsEnabled(context: Context, enabled: Boolean) {
        shelfEndsState = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_SHELF_ENDS, enabled)
            .apply()
        version++
    }

    fun setReplayGainOffsetDb(context: Context, gainDb: Float, playerSlot: Int? = null) {
        val clamped = gainDb.coerceIn(-15f, 6f)
        if (playerSlot != null && playerSlot in replayGainBySlot.indices) {
            if (abs(clamped - replayGainBySlot[playerSlot]) < 0.001f && abs(clamped - replayGainOffsetDb) < 0.001f) return
            replayGainBySlot[playerSlot] = clamped
            replayGainOffsetDb = clamped
            version++
            return
        }
        if (abs(clamped - replayGainOffsetDb) < 0.001f &&
            replayGainBySlot.all { abs(clamped - it) < 0.001f }
        ) return
        replayGainBySlot[0] = clamped
        replayGainBySlot[1] = clamped
        replayGainOffsetDb = clamped
        version++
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
            .coerceIn(-20f, 6f)
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_EQ_ENABLED, false)

    fun saveSettings(context: Context, enabled: Boolean, gainsDb: List<Float>, preampDb: Float) {
        val normalized = BAND_FREQS_HZ.indices.map { i -> (gainsDb.getOrNull(i) ?: 0f).coerceIn(-15f, 15f) }
        val clampedPreamp = preampDb.coerceIn(-20f, 6f)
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
        if (!hasLoadedInitialPrefs) {
            loadFromPrefs(context)
        } else {
            version++
        }
        return true
    }

    fun applyFromPrefs(context: Context) {
        loadFromPrefs(context)
    }

    fun applyLiveIfAttached(enabled: Boolean, gainsDb: List<Float>, preampDb: Float) {
        enabledState = enabled
        preampDbState = preampDb.coerceIn(-20f, 6f)
        val arr = FloatArray(BAND_FREQS_HZ.size) { i -> (gainsDb.getOrNull(i) ?: 0f).coerceIn(-15f, 15f) }
        bandGainsState = arr
        version++
    }

    /** Zero-disk-I/O live update for dragging N-band Parametric filters smoothly at 60-120fps. */
    fun applyLiveExactFilters(enabled: Boolean, filters: List<ParametricFilterBand>, preampDb: Float) {
        enabledState = enabled
        preampDbState = preampDb.coerceIn(-20f, 6f)
        exactFiltersState = filters.map {
            it.copy(
                freqHz = it.freqHz.coerceIn(20f, 20000f),
                gainDb = it.gainDb.coerceIn(-15f, 15f),
                q = it.q.coerceIn(0.2f, 12f)
            )
        }
        version++
    }

    /** Encodes a True N-Band Parametric preset into a compact portable string for EqPreset storage. */
    fun encodeExactPreset(preampDb: Float, filters: List<ParametricFilterBand>): String {
        val header = String.format(java.util.Locale.US, "PEQEX:%.2f|", preampDb.coerceIn(-20f, 6f))
        val body = filters.joinToString(";") { f ->
            String.format(
                java.util.Locale.US,
                "%s,%.1f,%.2f,%.2f",
                f.type.uppercase(),
                f.freqHz.coerceIn(20f, 20000f),
                f.gainDb.coerceIn(-15f, 15f),
                f.q.coerceIn(0.2f, 12f)
            )
        }
        return header + body
    }

    /** Decodes a `PEQEX:` custom preset string into `(preampDb, filters)`, or null if not `PEQEX:`. */
    fun decodeExactPreset(raw: String): Pair<Float, List<ParametricFilterBand>>? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("PEQEX:")) return null
        val payload = trimmed.removePrefix("PEQEX:")
        val preamp = payload.substringBefore("|", "0").toFloatOrNull()?.coerceIn(-20f, 6f) ?: 0f
        val body = payload.substringAfter("|", "")
        val filters = body.split(";").mapNotNull { entry ->
            val p = entry.split(",")
            if (p.size < 4) return@mapNotNull null
            val type = when (p[0].trim().uppercase()) {
                "LS", "LSC" -> "LS"
                "HS", "HSC" -> "HS"
                else -> "PK"
            }
            val fc = p[1].trim().toFloatOrNull()?.coerceIn(20f, 20000f) ?: return@mapNotNull null
            val gain = p[2].trim().toFloatOrNull()?.coerceIn(-15f, 15f) ?: return@mapNotNull null
            val q = p[3].trim().toFloatOrNull()?.coerceIn(0.2f, 12f) ?: return@mapNotNull null
            ParametricFilterBand(type, fc, gain, q)
        }
        return preamp to filters
    }

    fun setBypassed(bypassed: Boolean, context: Context? = null) {
        bypassedForDirect = bypassed
        if (!bypassed && context != null) {
            loadFromPrefs(context)
        } else {
            version++
        }
    }

    fun release() {
        attachedSessionId = 0
        version++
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
            val exactBands = filters.map { f ->
                val normType = when (f.type) {
                    "LSC", "LS" -> "LS"
                    "HSC", "HS" -> "HS"
                    else -> "PK"
                }
                ParametricFilterBand(normType, f.fc, f.gain.coerceIn(-24f, 24f), f.q.coerceIn(0.05f, 20f))
            }
            return AutoEqPreset(fallbackName, mapped, computedPreamp, exactBands)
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

    /**
     * Canonical filter specification for a 10-band Graphic EQ band.
     * Uses octave-matched Q=1.05 for peaking bands so adjacent bands blend smoothly without 4 dB
     * inter-octave scallops, and geometric midpoint shelf crossovers (44 Hz / 11.3 kHz) when [shelfEnds] is on.
     */
    internal fun graphicBandFilterSpec(
        bandIndex: Int,
        gainDb: Float,
        shelfEnds: Boolean
    ): ParametricFilterBand {
        val lastIdx = BAND_FREQS_HZ.lastIndex
        return when {
            shelfEnds && bandIndex == 0 -> ParametricFilterBand(
                type = "LS",
                freqHz = 44f,
                gainDb = gainDb,
                q = 0.707f
            )
            shelfEnds && bandIndex == lastIdx -> ParametricFilterBand(
                type = "HS",
                freqHz = 11314f,
                gainDb = gainDb,
                q = 0.707f
            )
            else -> ParametricFilterBand(
                type = "PK",
                freqHz = BAND_FREQS_HZ[bandIndex],
                gainDb = gainDb,
                q = 1.05f
            )
        }
    }

    /**
     * Välimäki–Liski-style iterative cascade decoupling for the 10-band Graphic EQ:
     * Compensates adjacent-band skirt overlap across active bands so pushing all 10 faders to +15 dB
     * produces a true flat +15 dB plateau (< ±1.2 dB ripple, zero +24 dB runaway bulge, zero end drop)
     * while single-band adjustments stay 100% pure with zero counter-dip ringing on untouched bands.
     */
    internal fun solveDecoupledGraphicSpecs(
        gainsDb: List<Float>,
        shelfEnds: Boolean,
        fs: Double = 48000.0
    ): List<ParametricFilterBand> {
        val n = BAND_FREQS_HZ.size
        val targets = DoubleArray(n) { i -> gainsDb.getOrElse(i) { 0f }.toDouble().coerceIn(-15.0, 15.0) }
        val activeIdx = ArrayList<Int>(n)
        for (i in 0 until n) {
            if (abs(targets[i]) >= 0.05) activeIdx.add(i)
        }
        if (activeIdx.isEmpty()) return emptyList()
        if (activeIdx.size == 1) {
            val i = activeIdx[0]
            return listOf(graphicBandFilterSpec(i, targets[i].toFloat(), shelfEnds))
        }

        // Precompute trig values at the 10 band center frequencies
        val cosW = DoubleArray(n)
        val sinW = DoubleArray(n)
        val cos2W = DoubleArray(n)
        val sin2W = DoubleArray(n)
        for (i in 0 until n) {
            val f = BAND_FREQS_HZ[i].toDouble().coerceIn(10.0, fs * 0.48)
            val w = 2.0 * PI * (f / fs)
            cosW[i] = cos(w)
            sinW[i] = sin(w)
            cos2W[i] = cos(2.0 * w)
            sin2W[i] = sin(2.0 * w)
        }

        val internalGains = DoubleArray(n) { i -> targets[i] }
        val coeffs = arrayOfNulls<BiquadCoeffs>(n)

        // 6 damped residual iterations converge to < 0.15 dB error at every active band center
        repeat(6) {
            for (j in activeIdx) {
                val spec = graphicBandFilterSpec(j, internalGains[j].toFloat(), shelfEnds)
                coeffs[j] = computeBiquadCoeffs(spec.type, spec.freqHz.toDouble(), internalGains[j], spec.q.toDouble(), fs)
            }
            val errs = DoubleArray(n)
            for (i in activeIdx) {
                var actual = 0.0
                for (j in activeIdx) {
                    val c = coeffs[j] ?: continue
                    actual += coeffsMagnitudeDb(c, cosW[i], sinW[i], cos2W[i], sin2W[i])
                }
                errs[i] = targets[i] - actual
            }
            for (i in activeIdx) {
                internalGains[i] = (internalGains[i] + 0.52 * errs[i]).coerceIn(-18.0, 18.0)
            }
        }

        return activeIdx.mapNotNull { i ->
            val g = internalGains[i].toFloat()
            if (abs(g) < 0.01f) null else graphicBandFilterSpec(i, g, shelfEnds)
        }
    }

    /**
     * Computes second-order digital biquad coefficients.
     * - Peaking ("PK") uses Martin Vicanek's Nyquist-matched biquad formulation (2016) with
     *   exact boost/cut reciprocity, eliminating 44.1/48 kHz high-frequency Nyquist cramping.
     * - Low-Shelf ("LS"/"LSC") and High-Shelf ("HS"/"HSC") use standard RBJ Audio EQ Cookbook
     *   bilinear shelving filters (exact full gain at DC / Nyquist).
     */
    internal fun computeBiquadCoeffs(
        type: String,
        fc: Double,
        gainDb: Double,
        q: Double,
        fs: Double
    ): BiquadCoeffs {
        if (abs(gainDb) < 1e-4) {
            return BiquadCoeffs(b0 = 1.0, b1 = 0.0, b2 = 0.0, a1 = 0.0, a2 = 0.0)
        }
        val safeFc = fc.coerceIn(10.0, fs * 0.48)
        val safeQ = q.coerceIn(0.05, 20.0)
        val w0 = 2.0 * PI * (safeFc / fs)

        when (type) {
            "LSC", "LS", "HSC", "HS" -> {
                val a = 10.0.pow(gainDb / 40.0)
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val alpha = sinW0 / (2.0 * safeQ)
                val sqrtA2Alpha = 2.0 * sqrt(a) * alpha
                val b0: Double; val b1: Double; val b2: Double
                val a0: Double; val a1: Double; val a2: Double
                if (type == "LSC" || type == "LS") {
                    b0 = a * ((a + 1) - (a - 1) * cosW0 + sqrtA2Alpha)
                    b1 = 2 * a * ((a - 1) - (a + 1) * cosW0)
                    b2 = a * ((a + 1) - (a - 1) * cosW0 - sqrtA2Alpha)
                    a0 = (a + 1) + (a - 1) * cosW0 + sqrtA2Alpha
                    a1 = -2 * ((a - 1) + (a + 1) * cosW0)
                    a2 = (a + 1) + (a - 1) * cosW0 - sqrtA2Alpha
                } else {
                    b0 = a * ((a + 1) + (a - 1) * cosW0 + sqrtA2Alpha)
                    b1 = -2 * a * ((a - 1) + (a + 1) * cosW0)
                    b2 = a * ((a + 1) + (a - 1) * cosW0 - sqrtA2Alpha)
                    a0 = (a + 1) - (a - 1) * cosW0 + sqrtA2Alpha
                    a1 = 2 * ((a - 1) - (a + 1) * cosW0)
                    a2 = (a + 1) - (a - 1) * cosW0 - sqrtA2Alpha
                }
                val invA0 = 1.0 / a0.coerceAtLeast(1e-12)
                return BiquadCoeffs(
                    b0 = b0 * invA0,
                    b1 = b1 * invA0,
                    b2 = b2 * invA0,
                    a1 = a1 * invA0,
                    a2 = a2 * invA0
                )
            }
            else -> {
                // Vicanek Matched Peaking Filter: compute boost form for |gainDb|, invert for cuts
                // so boost(+g) + cut(-g) == 0.000 dB everywhere with zero Nyquist cramping.
                val isCut = gainDb < 0.0
                val absGainDb = abs(gainDb)
                val gLin = 10.0.pow(absGainDb / 20.0) // > 1.0
                val sqrtG = sqrt(gLin)

                // Pole placement via impulse-invariance matching analog damping d = 1 / (2 * Q * sqrt(G))
                val d = 1.0 / (2.0 * safeQ * sqrtG)
                val expNeg = exp(-d * w0)
                val a1Boost = if (d <= 1.0) {
                    -2.0 * expNeg * cos(sqrt(1.0 - d * d) * w0)
                } else {
                    -2.0 * expNeg * cosh(sqrt(d * d - 1.0) * w0)
                }
                val a2Boost = exp(-2.0 * d * w0)

                val sinHalf = sin(w0 * 0.5)
                val phi1 = (sinHalf * sinHalf).coerceIn(1e-9, 1.0 - 1e-9)
                val phi0 = 1.0 - phi1
                val phi2 = 4.0 * phi0 * phi1

                val a0Poly = (1.0 + a1Boost + a2Boost).let { it * it }
                val a1Poly = (1.0 - a1Boost + a2Boost).let { it * it }
                val a2Poly = -4.0 * a2Boost

                // Analog prototype magnitude squared at Nyquist (r = pi / w0)
                val r = PI / w0
                val oneMinusR2 = 1.0 - r * r
                val rOverQ = r / safeQ
                val nyqNum = oneMinusR2 * oneMinusR2 + (rOverQ * sqrtG).let { it * it }
                val nyqDen = oneMinusR2 * oneMinusR2 + (rOverQ / sqrtG).let { it * it }
                val nyqMagSq = (nyqNum / nyqDen.coerceAtLeast(1e-18)).coerceAtLeast(1.0)

                val b0Poly = a0Poly // exact 0 dB at DC
                val b1Poly = a1Poly * nyqMagSq // exact analog magnitude at Nyquist
                val targetCenter = gLin * gLin * (a0Poly * phi0 + a1Poly * phi1 + a2Poly * phi2)
                val b2Poly = (targetCenter - b0Poly * phi0 - b1Poly * phi1) / phi2.coerceAtLeast(1e-12)

                val sqrtB0 = sqrt(b0Poly.coerceAtLeast(0.0))
                val sqrtB1 = sqrt(b1Poly.coerceAtLeast(0.0))
                val wSum = 0.5 * (sqrtB0 + sqrtB1)
                val disc = wSum * wSum + b2Poly

                if (!disc.isFinite() || disc < 0.0 || wSum <= 1e-12) {
                    // Ultra-rare numerical edge fallback to standard RBJ peaking
                    val a = 10.0.pow(gainDb / 40.0)
                    val cosW0 = cos(w0)
                    val alpha = sin(w0) / (2.0 * safeQ)
                    val b0 = 1.0 + alpha * a
                    val b1 = -2.0 * cosW0
                    val b2 = 1.0 - alpha * a
                    val a0 = 1.0 + alpha / a
                    val a1 = -2.0 * cosW0
                    val a2 = 1.0 - alpha / a
                    val invA0 = 1.0 / a0.coerceAtLeast(1e-12)
                    return BiquadCoeffs(b0 * invA0, b1 * invA0, b2 * invA0, a1 * invA0, a2 * invA0)
                }

                val b0Boost = 0.5 * (wSum + sqrt(disc))
                val b1Boost = 0.5 * (sqrtB0 - sqrtB1)
                val b2Boost = wSum - b0Boost

                return if (!isCut) {
                    BiquadCoeffs(
                        b0 = b0Boost,
                        b1 = b1Boost,
                        b2 = b2Boost,
                        a1 = a1Boost,
                        a2 = a2Boost
                    )
                } else {
                    val invB0 = 1.0 / b0Boost.coerceAtLeast(1e-12)
                    BiquadCoeffs(
                        b0 = invB0,
                        b1 = a1Boost * invB0,
                        b2 = a2Boost * invB0,
                        a1 = b1Boost * invB0,
                        a2 = b2Boost * invB0
                    )
                }
            }
        }
    }

    /** Evaluates magnitude response (dB) of precomputed [c] at angular frequency [cosW]/[sinW]. */
    private fun coeffsMagnitudeDb(c: BiquadCoeffs, cosW: Double, sinW: Double, cos2W: Double, sin2W: Double): Double {
        val numRe = c.b0 + c.b1 * cosW + c.b2 * cos2W
        val numIm = -c.b1 * sinW - c.b2 * sin2W
        val denRe = 1.0 + c.a1 * cosW + c.a2 * cos2W
        val denIm = -c.a1 * sinW - c.a2 * sin2W
        val magSq = (numRe * numRe + numIm * numIm) / (denRe * denRe + denIm * denIm).coerceAtLeast(1e-18)
        return 10.0 * log10(magSq.coerceAtLeast(1e-18))
    }

    /** Computes magnitude response (dB) of a single filter at [evalFreq] for fs=48000 Hz. */
    private fun biquadMagnitudeDb(type: String, fc: Double, gainDb: Double, q: Double, evalFreq: Double, fs: Double = 48000.0): Double {
        if (abs(gainDb) < 0.001) return 0.0
        val c = computeBiquadCoeffs(type, fc, gainDb, q, fs)
        val w = 2.0 * PI * (evalFreq.coerceIn(10.0, fs * 0.49) / fs)
        return coeffsMagnitudeDb(c, cos(w), sin(w), cos(2.0 * w), sin(2.0 * w))
    }

    /**
     * Precomputes active biquad coefficients once and samples the combined frequency response across
     * [[minFreqHz], [maxFreqHz]] logarithmically (zero drag jank, 100% matching audio processor DSP).
     */
    fun evaluateCombinedResponseCurve(
        gainsDb: List<Float>,
        sampleCount: Int = 128,
        shelfEnds: Boolean = true,
        fs: Double = 48000.0,
        exactFilters: List<ParametricFilterBand> = emptyList(),
        minFreqHz: Double = 20.0,
        maxFreqHz: Double = 20000.0
    ): FloatArray {
        val activeCoeffs = ArrayList<BiquadCoeffs>(maxOf(BAND_FREQS_HZ.size, exactFilters.size))
        if (exactFilters.isNotEmpty()) {
            for (f in exactFilters) {
                if (abs(f.gainDb) < 0.01f) continue
                activeCoeffs.add(computeBiquadCoeffs(f.type, f.freqHz.toDouble(), f.gainDb.toDouble(), f.q.toDouble(), fs))
            }
        } else {
            val decoupled = solveDecoupledGraphicSpecs(gainsDb, shelfEnds, fs)
            for (spec in decoupled) {
                activeCoeffs.add(computeBiquadCoeffs(spec.type, spec.freqHz.toDouble(), spec.gainDb.toDouble(), spec.q.toDouble(), fs))
            }
        }
        val out = FloatArray(sampleCount + 1)
        if (activeCoeffs.isEmpty()) return out
        val ratio = maxFreqHz / minFreqHz
        for (s in 0..sampleCount) {
            val t = s.toDouble() / sampleCount
            val freqHz = (minFreqHz * ratio.pow(t)).coerceIn(10.0, fs * 0.49)
            val w = 2.0 * PI * (freqHz / fs)
            val cosW = cos(w)
            val sinW = sin(w)
            val cos2W = cos(2.0 * w)
            val sin2W = sin(2.0 * w)
            var total = 0.0
            for (c in activeCoeffs) {
                total += coeffsMagnitudeDb(c, cosW, sinW, cos2W, sin2W)
            }
            out[s] = total.toFloat().coerceIn(-30f, 30f)
        }
        return out
    }

    /** Evaluates a single filter's frequency response curve for shaded band-envelope rendering. */
    fun evaluateSingleFilterCurve(
        filter: ParametricFilterBand,
        sampleCount: Int = 128,
        fs: Double = 48000.0,
        minFreqHz: Double = 20.0,
        maxFreqHz: Double = 20000.0
    ): FloatArray {
        val out = FloatArray(sampleCount + 1)
        if (abs(filter.gainDb) < 0.01f) return out
        val c = computeBiquadCoeffs(filter.type, filter.freqHz.toDouble(), filter.gainDb.toDouble(), filter.q.toDouble(), fs)
        val ratio = maxFreqHz / minFreqHz
        for (s in 0..sampleCount) {
            val t = s.toDouble() / sampleCount
            val freqHz = (minFreqHz * ratio.pow(t)).coerceIn(10.0, fs * 0.49)
            val w = 2.0 * PI * (freqHz / fs)
            out[s] = coeffsMagnitudeDb(c, cos(w), sin(w), cos(2.0 * w), sin(2.0 * w)).toFloat().coerceIn(-30f, 30f)
        }
        return out
    }

    /** Computes the maximum positive boost (dB) across the full 20 Hz – 20 kHz audible spectrum. */
    fun computePeakBoostDb(
        gainsDb: List<Float>,
        shelfEnds: Boolean = true,
        exactFilters: List<ParametricFilterBand> = emptyList()
    ): Float {
        val curve = evaluateCombinedResponseCurve(
            gainsDb = gainsDb,
            sampleCount = 96,
            shelfEnds = shelfEnds,
            exactFilters = exactFilters
        )
        var peak = 0f
        for (v in curve) {
            if (v > peak) peak = v
        }
        return peak
    }

    /** Returns recommended negative preamp (dB, clamped to -20..0 dB) to prevent digital clipping. */
    fun recommendedAutoPreampDb(
        gainsDb: List<Float>,
        shelfEnds: Boolean = true,
        exactFilters: List<ParametricFilterBand> = emptyList()
    ): Float {
        val peak = computePeakBoostDb(gainsDb, shelfEnds, exactFilters)
        if (peak <= 0.1f) return 0f
        return (-kotlin.math.ceil(peak * 2f) / 2f).coerceIn(-20f, 0f)
    }

    /**
     * Evaluates the summed biquad response of the decoupled 10-band Graphic EQ at [evalFreqHz].
     */
    fun evaluateCombinedResponseDb(
        gainsDb: List<Float>,
        evalFreqHz: Float,
        shelfEnds: Boolean = true,
        fs: Double = 48000.0
    ): Float {
        var total = 0.0
        val decoupled = solveDecoupledGraphicSpecs(gainsDb, shelfEnds, fs)
        for (spec in decoupled) {
            total += biquadMagnitudeDb(spec.type, spec.freqHz.toDouble(), spec.gainDb.toDouble(), spec.q.toDouble(), evalFreqHz.toDouble(), fs)
        }
        return total.toFloat().coerceIn(-30f, 30f)
    }
}

/**
 * Pure 64-bit floating-point RBJ Biquad 10-band Parametric Equalizer & ReplayGain AudioProcessor.
 * Runs cleanly inside ExoPlayer's DefaultAudioSink on the software decode thread so high-rate USB DACs
 * never suffer HAL AudioEffect (DynamicsProcessing) buffer underruns or clipping.
 */
@UnstableApi
class ParametricEqAudioProcessor(private val playerSlot: Int = 0) : BaseAudioProcessor() {

    private var bandCount = ParametricEqEngine.BAND_FREQS_HZ.size
    private var lastVersion = -1
    private var sampleRate = 48000
    private var channels = 2

    private var curLinearGain = 1.0
    private var targetLinearGain = 1.0
    private var curLeftGain = 1.0
    private var targetLeftGain = 1.0
    private var curRightGain = 1.0
    private var targetRightGain = 1.0
    private var monoMixActive = false
    private var smoothCoeff = 0.004

    private var b0 = DoubleArray(bandCount)
    private var b1 = DoubleArray(bandCount)
    private var b2 = DoubleArray(bandCount)
    private var a1 = DoubleArray(bandCount)
    private var a2 = DoubleArray(bandCount)
    private var bandActive = BooleanArray(bandCount)
    private var anyBandActive = false

    // Direct Form II Transposed delay state per channel & band: index = ch * bandCount + b
    private var z1 = DoubleArray(2 * bandCount)
    private var z2 = DoubleArray(2 * bandCount)
    private var frameScratch = DoubleArray(2)
    private var limiterGain = 1.0
    private var limiterReleaseCoeff = 0.0002

    private fun ensureBandCapacity(requiredBands: Int) {
        val needed = requiredBands.coerceAtLeast(ParametricEqEngine.BAND_FREQS_HZ.size)
        if (needed == bandCount && z1.size == channels * needed) return
        bandCount = needed
        b0 = DoubleArray(needed)
        b1 = DoubleArray(needed)
        b2 = DoubleArray(needed)
        a1 = DoubleArray(needed)
        a2 = DoubleArray(needed)
        bandActive = BooleanArray(needed)
        z1 = DoubleArray(channels * needed)
        z2 = DoubleArray(channels * needed)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supportedEnc = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (ParametricEqEngine.bypassedForDirect || !supportedEnc ||
            inputAudioFormat.channelCount < 1 || inputAudioFormat.sampleRate < 8000
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        val neededState = channels * bandCount
        if (z1.size != neededState) {
            z1 = DoubleArray(neededState)
            z2 = DoubleArray(neededState)
        } else {
            z1.fill(0.0)
            z2.fill(0.0)
        }
        if (frameScratch.size != channels) {
            frameScratch = DoubleArray(channels)
        }
        smoothCoeff = 1.0 - exp(-1.0 / (0.008 * sampleRate))
        limiterGain = 1.0
        limiterReleaseCoeff = 1.0 - exp(-1.0 / (0.120 * sampleRate))
        recomputeParams(snapGain = true)
        return inputAudioFormat
    }

    override fun isActive(): Boolean =
        super.isActive() && !ParametricEqEngine.bypassedForDirect

    private fun recomputeParams(snapGain: Boolean) {
        lastVersion = ParametricEqEngine.version
        val active = ParametricEqEngine.isDspProcessingActive(playerSlot)
        if (!active) {
            targetLinearGain = 1.0
            targetLeftGain = 1.0
            targetRightGain = 1.0
            monoMixActive = false
            if (snapGain) {
                curLinearGain = 1.0
                curLeftGain = 1.0
                curRightGain = 1.0
            }
            bandActive.fill(false)
            anyBandActive = false
            return
        }

        val balDb = ParametricEqEngine.balanceDbState.toDouble().coerceIn(-12.0, 12.0)
        // Negative balance attenuates Right; positive attenuates Left (zero boost -> zero clipping)
        targetLeftGain = if (balDb > 0.05) 10.0.pow(-balDb / 20.0) else 1.0
        targetRightGain = if (balDb < -0.05) 10.0.pow(balDb / 20.0) else 1.0
        monoMixActive = ParametricEqEngine.monoMixState
        if (snapGain) {
            curLeftGain = targetLeftGain
            curRightGain = targetRightGain
        }

        val eqOn = ParametricEqEngine.enabledState
        val shelfEnds = ParametricEqEngine.shelfEndsState
        val gains = ParametricEqEngine.bandGainsState
        val exactFilters = if (eqOn) ParametricEqEngine.exactFiltersState else emptyList()
        val preampDb = if (eqOn) ParametricEqEngine.preampDbState else 0f
        val rgDb = ParametricEqEngine.getReplayGainOffsetDb(playerSlot)
        val totalGainDb = (preampDb + rgDb).coerceIn(-24f, 6f)
        targetLinearGain = 10.0.pow(totalGainDb / 20.0)
        if (snapGain) curLinearGain = targetLinearGain

        if (exactFilters.isNotEmpty()) {
            ensureBandCapacity(exactFilters.size)
            bandActive.fill(false)
            var any = false
            for (b in exactFilters.indices) {
                val f = exactFilters[b]
                val g = f.gainDb.toDouble()
                val fc = f.freqHz.toDouble()
                if (abs(g) < 0.01 || fc >= sampleRate * 0.48) continue
                val c = ParametricEqEngine.computeBiquadCoeffs(f.type, fc, g, f.q.toDouble(), sampleRate.toDouble())
                b0[b] = c.b0
                b1[b] = c.b1
                b2[b] = c.b2
                a1[b] = c.a1
                a2[b] = c.a2
                bandActive[b] = true
                any = true
            }
            anyBandActive = any
            return
        }

        ensureBandCapacity(ParametricEqEngine.BAND_FREQS_HZ.size)
        val decoupled = if (eqOn) {
            ParametricEqEngine.solveDecoupledGraphicSpecs(gains.toList(), shelfEnds, sampleRate.toDouble())
        } else emptyList()
        var any = false
        for (b in 0 until ParametricEqEngine.BAND_FREQS_HZ.size) {
            val spec = decoupled.getOrNull(b)
            if (spec == null || abs(spec.gainDb) < 0.01f || spec.freqHz >= sampleRate * 0.48) {
                if (bandActive[b]) {
                    bandActive[b] = false
                    for (ch in 0 until channels) {
                        val idx = ch * bandCount + b
                        z1[idx] = 0.0
                        z2[idx] = 0.0
                    }
                }
                continue
            }
            val c = ParametricEqEngine.computeBiquadCoeffs(
                spec.type,
                spec.freqHz.toDouble(),
                spec.gainDb.toDouble(),
                spec.q.toDouble(),
                sampleRate.toDouble()
            )
            b0[b] = c.b0
            b1[b] = c.b1
            b2[b] = c.b2
            a1[b] = c.a1
            a2[b] = c.a2
            bandActive[b] = true
            any = true
        }
        anyBandActive = any
    }

    private fun processChannelFilter(ch: Int, rawSample: Double): Double {
        var x = rawSample * curLinearGain
        if (anyBandActive) {
            val base = ch * bandCount
            for (b in 0 until bandCount) {
                if (!bandActive[b]) continue
                val idx = base + b
                val y = b0[b] * x + z1[idx]
                z1[idx] = b1[b] * x - a1[b] * y + z2[idx]
                z2[idx] = b2[b] * x - a2[b] * y
                x = y
            }
        }
        return if (x.isFinite()) x else 0.0
    }

    /**
     * Stereo-linked instant-attack / smooth-120ms-release envelope peak limiter preventing DAC clipping
     * without introducing cycle-by-cycle static waveshaping distortion on clean audio.
     */
    private fun updateFrameLimiter(framePeak: Double) {
        if (framePeak > 0.985) {
            val needed = 0.985 / framePeak
            if (needed < limiterGain) limiterGain = needed
        } else if (limiterGain < 1.0) {
            limiterGain += (1.0 - limiterGain) * limiterReleaseCoeff
            if (limiterGain > 0.9999) limiterGain = 1.0
        }
    }

    private fun applyBalanceAndMono(chCount: Int): Double {
        curLeftGain += (targetLeftGain - curLeftGain) * smoothCoeff
        curRightGain += (targetRightGain - curRightGain) * smoothCoeff
        if (chCount == 2) {
            var l = frameScratch[0]
            var r = frameScratch[1]
            if (monoMixActive) {
                val m = 0.5 * (l + r)
                l = m
                r = m
            }
            l *= curLeftGain
            r *= curRightGain
            frameScratch[0] = l
            frameScratch[1] = r
            return maxOf(abs(l), abs(r))
        }
        var peak = 0.0
        for (ch in 0 until chCount) {
            val absS = abs(frameScratch[ch])
            if (absS > peak) peak = absS
        }
        return peak
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        if (ParametricEqEngine.version != lastVersion) {
            recomputeParams(snapGain = false)
        }

        // Android MediaCodec output buffers are DirectByteBuffers defaulting to BIG_ENDIAN while PCM bytes are LITTLE_ENDIAN.
        if (inputBuffer.order() != ByteOrder.LITTLE_ENDIAN) {
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        }
        val chCount = channels
        val bytesPerSample = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }
        val frameBytes = chCount * bytesPerSample
        if (frameBytes <= 0) {
            val outBuf = replaceOutputBuffer(remaining).apply {
                if (order() != ByteOrder.LITTLE_ENDIAN) order(ByteOrder.LITTLE_ENDIAN)
            }
            outBuf.put(inputBuffer)
            outBuf.flip()
            return
        }

        // ~10.4ms 微块按需消费（48kHz=500帧, 96kHz=1000帧, 192kHz=2000帧）：
        // 避免一次性把 FLAC/APE 解码器送来的 4096–8192 帧（105–185ms）大块按旧 EQ 系数预烘焙进输出缓冲，
        // 每次仅前进一个微块，剩余字节留待 AudioTrack 下一轮拉取时实时读取最新 EQ 增益。
        val availFrames = remaining / frameBytes
        if (availFrames <= 0) return
        val maxChunkFrames = (sampleRate / 96).coerceIn(256, 2048)
        val framesToProcess = minOf(availFrames, maxChunkFrames)
        val bytesToProcess = framesToProcess * frameBytes

        val outBuf = replaceOutputBuffer(bytesToProcess).apply {
            if (order() != ByteOrder.LITTLE_ENDIAN) order(ByteOrder.LITTLE_ENDIAN)
        }
        if (!ParametricEqEngine.isDspProcessingActive(playerSlot)) {
            val origLimit = inputBuffer.limit()
            inputBuffer.limit(inputBuffer.position() + bytesToProcess)
            outBuf.put(inputBuffer)
            inputBuffer.limit(origLimit)
            outBuf.flip()
            return
        }

        val tapPostEq = VisualizerData.postEqRtaEnabled &&
            VisualizerData.isPlaying &&
            playerSlot == VisualizerData.activePlayerSlot
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_FLOAT -> {
                repeat(framesToProcess) {
                    curLinearGain += (targetLinearGain - curLinearGain) * smoothCoeff
                    for (ch in 0 until chCount) {
                        frameScratch[ch] = processChannelFilter(ch, inputBuffer.float.toDouble())
                    }
                    updateFrameLimiter(applyBalanceAndMono(chCount))
                    if (tapPostEq) {
                        val mono = if (chCount > 1) ((frameScratch[0] + frameScratch[1]) * 0.5 * limiterGain).toFloat() else (frameScratch[0] * limiterGain).toFloat()
                        VisualizerData.pushPostEqSample(mono, sampleRate)
                    }
                    for (ch in 0 until chCount) {
                        outBuf.putFloat((frameScratch[ch] * limiterGain).toFloat())
                    }
                }
            }
            C.ENCODING_PCM_16BIT -> {
                repeat(framesToProcess) {
                    curLinearGain += (targetLinearGain - curLinearGain) * smoothCoeff
                    for (ch in 0 until chCount) {
                        val sample = inputBuffer.short.toDouble() / 32768.0
                        frameScratch[ch] = processChannelFilter(ch, sample)
                    }
                    updateFrameLimiter(applyBalanceAndMono(chCount))
                    if (tapPostEq) {
                        val mono = if (chCount > 1) ((frameScratch[0] + frameScratch[1]) * 0.5 * limiterGain).toFloat() else (frameScratch[0] * limiterGain).toFloat()
                        VisualizerData.pushPostEqSample(mono, sampleRate)
                    }
                    for (ch in 0 until chCount) {
                        val quantized = ((frameScratch[ch] * limiterGain) * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort()
                        outBuf.putShort(quantized)
                    }
                }
            }
            C.ENCODING_PCM_24BIT -> {
                repeat(framesToProcess) {
                    curLinearGain += (targetLinearGain - curLinearGain) * smoothCoeff
                    for (ch in 0 until chCount) {
                        val lo = inputBuffer.get().toInt() and 0xFF
                        val mid = inputBuffer.get().toInt() and 0xFF
                        val hi = inputBuffer.get().toInt() // signed byte preserves sign bit
                        val raw24 = lo or (mid shl 8) or (hi shl 16)
                        frameScratch[ch] = processChannelFilter(ch, raw24.toDouble() / 8388608.0)
                    }
                    updateFrameLimiter(applyBalanceAndMono(chCount))
                    if (tapPostEq) {
                        val mono = if (chCount > 1) ((frameScratch[0] + frameScratch[1]) * 0.5 * limiterGain).toFloat() else (frameScratch[0] * limiterGain).toFloat()
                        VisualizerData.pushPostEqSample(mono, sampleRate)
                    }
                    for (ch in 0 until chCount) {
                        val q24 = ((frameScratch[ch] * limiterGain) * 8388607.0).roundToInt().coerceIn(-8388608, 8388607)
                        outBuf.put((q24 and 0xFF).toByte())
                        outBuf.put(((q24 ushr 8) and 0xFF).toByte())
                        outBuf.put(((q24 ushr 16) and 0xFF).toByte())
                    }
                }
            }
            C.ENCODING_PCM_32BIT -> {
                repeat(framesToProcess) {
                    curLinearGain += (targetLinearGain - curLinearGain) * smoothCoeff
                    for (ch in 0 until chCount) {
                        val raw32 = inputBuffer.int
                        frameScratch[ch] = processChannelFilter(ch, raw32.toDouble() / 2147483648.0)
                    }
                    updateFrameLimiter(applyBalanceAndMono(chCount))
                    if (tapPostEq) {
                        val mono = if (chCount > 1) ((frameScratch[0] + frameScratch[1]) * 0.5 * limiterGain).toFloat() else (frameScratch[0] * limiterGain).toFloat()
                        VisualizerData.pushPostEqSample(mono, sampleRate)
                    }
                    for (ch in 0 until chCount) {
                        val q32 = ((frameScratch[ch] * limiterGain) * 2147483647.0).roundToLong().coerceIn(-2147483648L, 2147483647L).toInt()
                        outBuf.putInt(q32)
                    }
                }
            }
            else -> {
                val origLimit = inputBuffer.limit()
                inputBuffer.limit(inputBuffer.position() + bytesToProcess)
                outBuf.put(inputBuffer)
                inputBuffer.limit(origLimit)
            }
        }
        outBuf.flip()
    }

    override fun onFlush() {
        z1.fill(0.0)
        z2.fill(0.0)
        limiterGain = 1.0
        recomputeParams(snapGain = true)
    }

    override fun onReset() {
        z1.fill(0.0)
        z2.fill(0.0)
        limiterGain = 1.0
    }
}
