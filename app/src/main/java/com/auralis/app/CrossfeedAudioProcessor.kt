package com.auralis.app

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

enum class CrossfeedPreset(
    val key: String,
    val labelRes: Int,
    val cutoffHz: Double,
    val feedDb: Float,
    val delayUs: Double
) {
    SPEAKER("speaker", R.string.crossfeed_preset_speaker, 700.0, 0f, 0.0),
    BS2B("bs2b", R.string.crossfeed_preset_bs2b, 700.0, -4.5f, 260.0),
    CHU_MOY("cmoy", R.string.crossfeed_preset_cmoy, 700.0, -6.0f, 260.0),
    JAN_MEIER("jmeier", R.string.crossfeed_preset_jmeier, 650.0, -9.5f, 280.0);

    companion object {
        fun fromKey(key: String?): CrossfeedPreset =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: BS2B
    }
}

/**
 * Shared runtime state & SharedPreferences persistence for the headphone Crossfeed DSP stage.
 */
object CrossfeedEngine {
    private const val PREFS = "MusicSyncPrefs"
    const val KEY_ENABLED = "crossfeed_enabled"
    const val KEY_PRESET = "crossfeed_preset"
    const val KEY_ANGLE_DEG = "crossfeed_speaker_angle"

    @Volatile var enabled: Boolean = false
        private set
    @Volatile var bypassedForDirect: Boolean = false
        private set
    @Volatile var preset: CrossfeedPreset = CrossfeedPreset.BS2B
        private set
    @Volatile var speakerAngleDeg: Float = 60f
        private set

    @Volatile var version: Int = 0
        private set

    fun loadFromPrefs(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabled = prefs.getBoolean(KEY_ENABLED, false)
        preset = CrossfeedPreset.fromKey(prefs.getString(KEY_PRESET, CrossfeedPreset.BS2B.key))
        speakerAngleDeg = prefs.getFloat(KEY_ANGLE_DEG, 60f).coerceIn(30f, 180f)
        version++
    }

    fun saveSettings(context: Context, enabled: Boolean, preset: CrossfeedPreset, angleDeg: Float) {
        val clamped = angleDeg.coerceIn(30f, 180f)
        this.enabled = enabled
        this.preset = preset
        this.speakerAngleDeg = clamped
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_PRESET, preset.key)
            .putFloat(KEY_ANGLE_DEG, clamped)
            .apply()
        version++
    }

    fun setDirectBypass(bypass: Boolean) {
        if (bypassedForDirect != bypass) {
            bypassedForDirect = bypass
            version++
        }
    }

    fun updateRuntime(enabled: Boolean, preset: CrossfeedPreset, angleDeg: Float, bypassed: Boolean = false) {
        this.enabled = enabled
        this.preset = preset
        this.speakerAngleDeg = angleDeg.coerceIn(30f, 180f)
        this.bypassedForDirect = bypassed
        this.version++
    }
}

/**
 * Headphone stereo Crossfeed AudioProcessor: simulates front-facing stereo speakers
 * by feeding an attenuated, head-shadow low-pass filtered, ITD-delayed signal into
 * the contralateral ear. Automatically bit-transparent when disabled or bypassed for Bit-Perfect/DoP.
 */
@UnstableApi
class CrossfeedAudioProcessor : BaseAudioProcessor() {

    private var lastVersion = -1
    private var sampleRate = 48000
    private var crossGainTarget = 0f
    private var directGainTarget = 1f
    private var crossGainCur = 0f
    private var directGainCur = 1f
    private var delaySamplesTarget = 0f
    private var lpfCoeff = 0f
    private var smoothCoeff = 0.002f

    private var delayLen = 128
    private var delayBufL = FloatArray(delayLen)
    private var delayBufR = FloatArray(delayLen)
    private var writePos = 0
    private var lpfL = 0f
    private var lpfR = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val supportedEnc = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (CrossfeedEngine.bypassedForDirect || inputAudioFormat.channelCount != 2 || !supportedEnc) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        val neededDelayCap = ((sampleRate * 0.002).toInt() + 16).coerceAtLeast(64)
        if (neededDelayCap > delayLen) {
            delayLen = Integer.highestOneBit(neededDelayCap) shl 1
            delayBufL = FloatArray(delayLen)
            delayBufR = FloatArray(delayLen)
        }
        smoothCoeff = (1.0 - exp(-1.0 / (0.008 * sampleRate))).toFloat()
        recomputeParams(snap = true)
        return inputAudioFormat
    }

    override fun isActive(): Boolean {
        return super.isActive() && inputAudioFormat.channelCount == 2 && !CrossfeedEngine.bypassedForDirect
    }

    private fun recomputeParams(snap: Boolean) {
        lastVersion = CrossfeedEngine.version
        val active = CrossfeedEngine.enabled && !CrossfeedEngine.bypassedForDirect
        if (!active) {
            crossGainTarget = 0f
            directGainTarget = 1f
            delaySamplesTarget = 0f
            if (snap) {
                crossGainCur = 0f
                directGainCur = 1f
            }
            return
        }
        val preset = CrossfeedEngine.preset
        val (feedLinear, cutoff, delayUs) = if (preset == CrossfeedPreset.SPEAKER) {
            val angle = CrossfeedEngine.speakerAngleDeg.coerceIn(30f, 180f)
            // Physical approximation: 30° = tight front stage (-3 dB, ~290 us), 180° = pure headphones (0 bleed)
            val norm = ((180f - angle) / 150f).coerceIn(0f, 1f)
            val gain = if (angle >= 179f) 0f else (0.12f + 0.52f * norm)
            val delay = 290.0 * sin(((angle / 2f) * PI / 180.0)).coerceAtLeast(0.05)
            Triple(gain, 700.0, delay)
        } else {
            val g = 10.0.pow(preset.feedDb / 20.0).toFloat()
            Triple(g, preset.cutoffHz, preset.delayUs)
        }
        crossGainTarget = feedLinear
        directGainTarget = 1f / (1f + feedLinear * 0.65f)
        delaySamplesTarget = ((delayUs * 1e-6) * sampleRate).toFloat().coerceIn(0f, (delayLen - 4).toFloat())
        lpfCoeff = exp(-2.0 * PI * cutoff / sampleRate).toFloat().coerceIn(0f, 0.9995f)
        if (snap) {
            crossGainCur = crossGainTarget
            directGainCur = directGainTarget
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        if (CrossfeedEngine.version != lastVersion) {
            recomputeParams(snap = false)
        }

        if (inputBuffer.order() != ByteOrder.LITTLE_ENDIAN) {
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        }
        val frameBytes = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_FLOAT -> 8
            C.ENCODING_PCM_16BIT -> 4
            else -> 0
        }
        if (frameBytes <= 0) {
            val outBuf = replaceOutputBuffer(remaining).apply {
                if (order() != ByteOrder.LITTLE_ENDIAN) order(ByteOrder.LITTLE_ENDIAN)
            }
            outBuf.put(inputBuffer)
            outBuf.flip()
            return
        }
        // ~10.4ms 微块按需消费，拖动声场角度滑条近乎零延迟生效
        val availFrames = remaining / frameBytes
        if (availFrames <= 0) return
        val maxChunkFrames = (sampleRate / 96).coerceIn(256, 2048)
        val framesToProcess = minOf(availFrames, maxChunkFrames)
        val bytesToProcess = framesToProcess * frameBytes

        val outBuf = replaceOutputBuffer(bytesToProcess).apply {
            if (order() != ByteOrder.LITTLE_ENDIAN) order(ByteOrder.LITTLE_ENDIAN)
        }
        if (!CrossfeedEngine.enabled || CrossfeedEngine.bypassedForDirect) {
            val origLimit = inputBuffer.limit()
            inputBuffer.limit(inputBuffer.position() + bytesToProcess)
            outBuf.put(inputBuffer)
            inputBuffer.limit(origLimit)
            outBuf.flip()
            return
        }
        val mask = delayLen - 1
        val fracDelay = delaySamplesTarget
        val d0 = floor(fracDelay).toInt()
        val frac = fracDelay - d0
        val oneMinusLpf = 1f - lpfCoeff

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_FLOAT -> {
                repeat(framesToProcess) {
                    val inL = inputBuffer.float
                    val inR = inputBuffer.float

                    crossGainCur += (crossGainTarget - crossGainCur) * smoothCoeff
                    directGainCur += (directGainTarget - directGainCur) * smoothCoeff

                    lpfL = oneMinusLpf * inL + lpfCoeff * lpfL
                    lpfR = oneMinusLpf * inR + lpfCoeff * lpfR
                    delayBufL[writePos] = lpfL
                    delayBufR[writePos] = lpfR

                    val i0 = (writePos - d0) and mask
                    val i1 = (writePos - d0 - 1) and mask
                    val delL = delayBufL[i0] + (delayBufL[i1] - delayBufL[i0]) * frac
                    val delR = delayBufR[i0] + (delayBufR[i1] - delayBufR[i0]) * frac

                    val outL = (inL * directGainCur + delR * crossGainCur).coerceIn(-1f, 1f)
                    val outR = (inR * directGainCur + delL * crossGainCur).coerceIn(-1f, 1f)

                    outBuf.putFloat(outL)
                    outBuf.putFloat(outR)
                    writePos = (writePos + 1) and mask
                }
            }
            C.ENCODING_PCM_16BIT -> {
                repeat(framesToProcess) {
                    val inL = inputBuffer.short / 32768f
                    val inR = inputBuffer.short / 32768f

                    crossGainCur += (crossGainTarget - crossGainCur) * smoothCoeff
                    directGainCur += (directGainTarget - directGainCur) * smoothCoeff

                    lpfL = oneMinusLpf * inL + lpfCoeff * lpfL
                    lpfR = oneMinusLpf * inR + lpfCoeff * lpfR
                    delayBufL[writePos] = lpfL
                    delayBufR[writePos] = lpfR

                    val i0 = (writePos - d0) and mask
                    val i1 = (writePos - d0 - 1) and mask
                    val delL = delayBufL[i0] + (delayBufL[i1] - delayBufL[i0]) * frac
                    val delR = delayBufR[i0] + (delayBufR[i1] - delayBufR[i0]) * frac

                    val outL = ((inL * directGainCur + delR * crossGainCur) * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                    val outR = ((inR * directGainCur + delL * crossGainCur) * 32767f).toInt().coerceIn(-32768, 32767).toShort()

                    outBuf.putShort(outL)
                    outBuf.putShort(outR)
                    writePos = (writePos + 1) and mask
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
        delayBufL.fill(0f)
        delayBufR.fill(0f)
        writePos = 0
        lpfL = 0f
        lpfR = 0f
        recomputeParams(snap = true)
    }

    override fun onReset() {
        delayBufL.fill(0f)
        delayBufR.fill(0f)
        writePos = 0
        lpfL = 0f
        lpfR = 0f
    }
}
