package com.auralis.app

import android.content.Context
import android.content.pm.ActivityInfo
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.StayCurrentPortrait
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private const val EQ_MIN_FREQ = 20.0
private const val EQ_MAX_FREQ = 20000.0
private val EQ_LOG_RATIO = ln(EQ_MAX_FREQ / EQ_MIN_FREQ)

private fun freqToNormX(freqHz: Double): Float {
    val clamped = freqHz.coerceIn(EQ_MIN_FREQ, EQ_MAX_FREQ)
    return (ln(clamped / EQ_MIN_FREQ) / EQ_LOG_RATIO).toFloat().coerceIn(0f, 1f)
}

private fun normXToFreq(normX: Float): Float {
    val t = normX.coerceIn(0f, 1f).toDouble()
    return (EQ_MIN_FREQ * (EQ_MAX_FREQ / EQ_MIN_FREQ).pow(t)).toFloat().coerceIn(20f, 20000f)
}

private fun qToNorm(q: Float): Float {
    val clamped = q.coerceIn(0.2f, 12f).toDouble()
    return (ln(clamped / 0.2) / ln(12.0 / 0.2)).toFloat().coerceIn(0f, 1f)
}

private fun normToQ(t: Float): Float {
    val v = 0.2 * (12.0 / 0.2).pow(t.coerceIn(0f, 1f).toDouble())
    return (v * 100.0).roundToInt() / 100f
}

private fun formatFreqLabel(freqHz: Float): String = when {
    freqHz >= 10000f -> String.format(Locale.US, "%.1f kHz", freqHz / 1000f)
    freqHz >= 1000f -> String.format(Locale.US, "%.2f kHz", freqHz / 1000f)
    else -> String.format(Locale.US, "%.0f Hz", freqHz)
}

private fun formatFreqShort(freqHz: Float): String = when {
    freqHz >= 1000f -> {
        val k = freqHz / 1000f
        if (abs(k - k.roundToInt()) < 0.05f) "${k.roundToInt()}k" else String.format(Locale.US, "%.1fk", k)
    }
    else -> "${freqHz.roundToInt()}"
}

private data class EqSlotSnapshot(
    val bandLevels: List<Float>,
    val exactFilters: List<ParametricEqEngine.ParametricFilterBand>,
    val preampDb: Float,
    val shelfEnds: Boolean,
    val isParametricMode: Boolean
)

/**
 * Flagship Studio Audio DSP Console:
 * - Compact Liquid Glass modal AND dedicated Full-Screen Landscape Studio Desk (distinct Phone vs Tablet layouts)
 * - Portrait rotate prompt with auto-detect + 1-tap Force Landscape entry (auto-restored on exit)
 * - Live FFT RTA backdrop + 128-point Vicanek matched Biquad curve + decoupled 10-band flat summing
 * - Pixel-aligned dB ticks, auto-dodging HUD, A/B compare + A→B copy, -20..+6 dB Preamp + Clip Fix
 * - Full N-Band Parametric editing (double-tap canvas to add node), PEQEX preset save & device binding
 */
@androidx.media3.common.util.UnstableApi
@Composable
fun ProEqConsoleDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val db = remember { AppDatabase.getDatabase(context) }
    val customPresets by db.eqPresetDao().getAllPresets().collectAsState(initial = emptyList())

    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }
    val isBitPerfect = prefs.getBoolean("enable_bit_perfect", false)
    val isOffload = prefs.getBoolean("enable_offload", false)
    val glass = rememberGlassSurfaceStyle(strong = true)

    if (isBitPerfect || isOffload) {
        AlertDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = glass.fill,
            tonalElevation = 0.dp,
            title = {
                Text(
                    stringResource(
                        if (isBitPerfect) R.string.equalizer_bypassed_title
                        else R.string.equalizer_offload_bypassed_title
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (isBitPerfect) R.string.equalizer_bypassed_body
                        else R.string.equalizer_offload_bypassed_body
                    )
                )
            },
            confirmButton = {
                ApplyDialogBlur()
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_understood), maxLines = 1, softWrap = false)
                }
            }
        )
        return
    }

    val audioSessionId = PlaybackService.audioSessionId
    if (audioSessionId == 0) {
        AlertDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = glass.fill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.equalizer_unavailable_title)) },
            text = { Text(stringResource(R.string.audio_session_not_ready)) },
            confirmButton = {
                ApplyDialogBlur()
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close), maxLines = 1, softWrap = false) }
            }
        )
        return
    }

    val bandLabels = ParametricEqEngine.BAND_LABELS
    val bandCount = ParametricEqEngine.BAND_FREQS_HZ.size
    val minDb = -15f
    val maxDb = 15f
    val minPreampDb = -20f
    val maxPreampDb = 6f

    val bandLevels = remember { mutableStateListOf<Float>().apply { addAll(ParametricEqEngine.readBandGains(context)) } }
    var preampDb by remember { mutableFloatStateOf(ParametricEqEngine.readPreampDb(context)) }
    var eqEnabled by remember { mutableStateOf(ParametricEqEngine.isEnabled(context)) }
    var shelfEndsEnabled by remember { mutableStateOf(prefs.getBoolean(ParametricEqEngine.KEY_SHELF_ENDS, true)) }
    var exactFilters by remember { mutableStateOf(ParametricEqEngine.readExactFilters(context)) }
    var isParametricMode by remember { mutableStateOf(exactFilters.isNotEmpty()) }
    var selectedGraphicBand by remember { mutableIntStateOf(5) } // 1 kHz
    var selectedParamBand by remember { mutableIntStateOf(0) }

    var balanceDb by remember {
        mutableFloatStateOf(prefs.getFloat(ParametricEqEngine.KEY_CHANNEL_BALANCE_DB, 0f).coerceIn(-12f, 12f))
    }
    var monoMix by remember { mutableStateOf(prefs.getBoolean(ParametricEqEngine.KEY_MONO_MIX, false)) }
    var crossfeedEnabled by remember { mutableStateOf(CrossfeedEngine.enabled) }
    var crossfeedPreset by remember { mutableStateOf(CrossfeedEngine.preset) }
    var crossfeedAngleDeg by remember { mutableFloatStateOf(CrossfeedEngine.speakerAngleDeg) }

    // Studio Fullscreen state + orientation lock restoration guarantee
    var wantStudioFullscreen by remember { mutableStateOf(false) }
    var forcedLandscapeByEq by remember { mutableStateOf(false) }
    fun exitStudioFullscreen() {
        wantStudioFullscreen = false
        if (forcedLandscapeByEq) {
            forcedLandscapeByEq = false
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (forcedLandscapeByEq) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // A / B instant blind comparison slots
    var activeCompareSlot by remember { mutableIntStateOf(0) } // 0 = A, 1 = B
    var hasShownAbHint by remember { mutableStateOf(false) }
    var slotASnapshot by remember {
        mutableStateOf(
            EqSlotSnapshot(bandLevels.toList(), exactFilters, preampDb, shelfEndsEnabled, exactFilters.isNotEmpty())
        )
    }
    var slotBSnapshot by remember {
        mutableStateOf(
            EqSlotSnapshot(List(bandCount) { 0f }, emptyList(), 0f, true, false)
        )
    }

    val curatedPresets = remember {
        listOf(
            "Flat" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            "Harman" to listOf(3.8f, 3.2f, 1.5f, -0.5f, -0.8f, 0.2f, 1.6f, 3.0f, 2.5f, 1.2f),
            "Bass +" to listOf(5.5f, 4.8f, 3.2f, 1.4f, 0f, 0f, 0.5f, 0.8f, 0.5f, 0f),
            "Vocal" to listOf(-2.0f, -1.5f, -0.5f, 1.2f, 2.8f, 3.5f, 3.2f, 2.0f, 0.8f, 0f),
            "Bright" to listOf(0f, 0f, 0f, 0.2f, 0.8f, 1.5f, 2.8f, 4.2f, 5.0f, 4.5f),
            "Warm" to listOf(2.5f, 2.2f, 1.8f, 1.0f, 0.5f, -0.4f, -1.0f, -1.6f, -2.0f, -2.2f),
            "Club" to listOf(4.2f, 3.6f, 2.0f, 0f, 0.8f, 1.8f, 2.4f, 2.0f, 2.6f, 3.0f)
        )
    }

    val audioRoute by PlaybackService.audioRouteState.collectAsState()
    val serviceIsPlaying by PlaybackService.isPlayingState.collectAsState()
    val isCurrentlyPlaying = serviceIsPlaying || VisualizerData.isPlaying
    val togglePlayback: () -> Unit = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        PlaybackService.instance?.togglePlayPauseFromUi()
    }
    var deviceBoundProfile by remember(audioRoute.deviceKey) {
        mutableStateOf(DeviceEqProfileStore.getProfile(context, audioRoute.deviceKey))
    }

    fun persistGraphic(enabled: Boolean = eqEnabled) {
        eqEnabled = enabled
        if (exactFilters.isNotEmpty()) {
            exactFilters = emptyList()
            ParametricEqEngine.clearExactFilters(context)
        }
        ParametricEqEngine.saveSettings(context, enabled, bandLevels.toList(), preampDb)
        if (deviceBoundProfile != null) {
            DeviceEqProfileStore.bindCurrentProfile(context, audioRoute, enabled, preampDb, bandLevels.toList(), emptyList())
            deviceBoundProfile = DeviceEqProfileStore.getProfile(context, audioRoute.deviceKey)
        }
    }

    fun persistParametric(filters: List<ParametricEqEngine.ParametricFilterBand>, enabled: Boolean = eqEnabled) {
        eqEnabled = enabled
        exactFilters = filters
        ParametricEqEngine.saveExactFilters(context, filters)
        ParametricEqEngine.saveSettings(context, enabled, bandLevels.toList(), preampDb)
        if (deviceBoundProfile != null) {
            DeviceEqProfileStore.bindCurrentProfile(context, audioRoute, enabled, preampDb, bandLevels.toList(), filters)
            deviceBoundProfile = DeviceEqProfileStore.getProfile(context, audioRoute.deviceKey)
        }
    }

    fun toggleDeviceBinding() {
        if (deviceBoundProfile == null) {
            DeviceEqProfileStore.bindCurrentProfile(
                context,
                audioRoute,
                eqEnabled,
                preampDb,
                bandLevels.toList(),
                if (isParametricMode) exactFilters else emptyList()
            )
            deviceBoundProfile = DeviceEqProfileStore.getProfile(context, audioRoute.deviceKey)
            Toast.makeText(context, context.getString(R.string.device_eq_bound_toast, audioRoute.displayName), Toast.LENGTH_SHORT).show()
        } else {
            DeviceEqProfileStore.unbindProfile(context, audioRoute.deviceKey)
            deviceBoundProfile = null
            Toast.makeText(context, context.getString(R.string.device_eq_unbound_toast, audioRoute.displayName), Toast.LENGTH_SHORT).show()
        }
    }

    fun switchToCompareSlot(targetSlot: Int) {
        if (targetSlot == activeCompareSlot) return
        val currentSnap = EqSlotSnapshot(bandLevels.toList(), exactFilters, preampDb, shelfEndsEnabled, isParametricMode)
        if (activeCompareSlot == 0) slotASnapshot = currentSnap else slotBSnapshot = currentSnap
        val restore = if (targetSlot == 0) slotASnapshot else slotBSnapshot
        activeCompareSlot = targetSlot
        for (i in 0 until bandCount) bandLevels[i] = restore.bandLevels.getOrElse(i) { 0f }
        preampDb = restore.preampDb
        shelfEndsEnabled = restore.shelfEnds
        ParametricEqEngine.setShelfEndsEnabled(context, restore.shelfEnds)
        isParametricMode = restore.isParametricMode && restore.exactFilters.isNotEmpty()
        if (isParametricMode) {
            selectedParamBand = selectedParamBand.coerceIn(0, (restore.exactFilters.size - 1).coerceAtLeast(0))
            persistParametric(restore.exactFilters, eqEnabled)
        } else {
            persistGraphic(eqEnabled)
        }
        if (!hasShownAbHint && targetSlot == 1) {
            hasShownAbHint = true
            Toast.makeText(context, context.getString(R.string.eq_ab_switched_hint), Toast.LENGTH_SHORT).show()
        }
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun copyActiveSlotToOther() {
        val snap = EqSlotSnapshot(bandLevels.toList(), exactFilters, preampDb, shelfEndsEnabled, isParametricMode)
        if (activeCompareSlot == 0) {
            slotBSnapshot = snap
            Toast.makeText(context, context.getString(R.string.eq_ab_copied_toast, "A", "B"), Toast.LENGTH_SHORT).show()
        } else {
            slotASnapshot = snap
            Toast.makeText(context, context.getString(R.string.eq_ab_copied_toast, "B", "A"), Toast.LENGTH_SHORT).show()
        }
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun convertGraphicToParametric() {
        val converted = ParametricEqEngine.solveDecoupledGraphicSpecs(bandLevels.toList(), shelfEndsEnabled).ifEmpty {
            listOf(
                ParametricEqEngine.ParametricFilterBand("LS", 80f, 0f, 0.71f),
                ParametricEqEngine.ParametricFilterBand("PK", 250f, 0f, 1.20f),
                ParametricEqEngine.ParametricFilterBand("PK", 1000f, 0f, 1.41f),
                ParametricEqEngine.ParametricFilterBand("PK", 4000f, 0f, 1.41f),
                ParametricEqEngine.ParametricFilterBand("HS", 10000f, 0f, 0.71f)
            )
        }
        isParametricMode = true
        selectedParamBand = 0
        persistParametric(converted, eqEnabled)
    }

    fun applyCuratedPreset(name: String, vals: List<Float>) {
        for (i in 0 until bandCount) bandLevels[i] = vals[i]
        preampDb = ParametricEqEngine.recommendedAutoPreampDb(vals, shelfEndsEnabled)
        val shouldEnable = name != "Flat"
        if (isParametricMode) {
            val converted = if (!shouldEnable) {
                if (exactFilters.isNotEmpty()) exactFilters.map { it.copy(gainDb = 0f) }
                else ParametricEqEngine.solveDecoupledGraphicSpecs(vals, shelfEndsEnabled)
            } else {
                ParametricEqEngine.solveDecoupledGraphicSpecs(vals, shelfEndsEnabled)
            }
            selectedParamBand = 0
            persistParametric(converted, shouldEnable)
        } else {
            persistGraphic(shouldEnable)
        }
    }

    fun applyCustomPreset(preset: EqPreset) {
        val raw = preset.bandLevels.trim()
        val decodedExact = ParametricEqEngine.decodeExactPreset(raw)
        if (decodedExact != null && decodedExact.second.isNotEmpty()) {
            preampDb = decodedExact.first
            isParametricMode = true
            selectedParamBand = 0
            persistParametric(decodedExact.second, true)
            return
        }
        if (raw.startsWith("PEQ10:")) {
            val body = raw.removePrefix("PEQ10:")
            preampDb = body.substringBefore("|", "0").toFloatOrNull()?.coerceIn(minPreampDb, maxPreampDb) ?: 0f
            val gains = body.substringAfter("|").split(",").mapNotNull { it.trim().toFloatOrNull() }
            for (i in 0 until bandCount) bandLevels[i] = (gains.getOrNull(i) ?: 0f).coerceIn(minDb, maxDb)
        } else {
            val legacy = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
            if (legacy.size == bandCount) {
                for (i in 0 until bandCount) bandLevels[i] = legacy[i].coerceIn(minDb, maxDb)
            }
        }
        isParametricMode = false
        persistGraphic(true)
    }

    fun resetCurrentEq() {
        for (i in 0 until bandCount) bandLevels[i] = 0f
        preampDb = 0f
        if (isParametricMode) {
            val flat = exactFilters.map { it.copy(gainDb = 0f) }
            if (flat.isNotEmpty()) persistParametric(flat, false)
            else {
                isParametricMode = false
                persistGraphic(false)
            }
        } else {
            persistGraphic(false)
        }
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun addParametricBand(freqHz: Float? = null, gainDb: Float = 0f) {
        if (exactFilters.size >= 16) return
        val newFreq = freqHz ?: when (exactFilters.size % 5) {
            0 -> 120f
            1 -> 500f
            2 -> 2000f
            3 -> 6000f
            else -> 12000f
        }
        val updated = exactFilters + ParametricEqEngine.ParametricFilterBand("PK", newFreq.coerceIn(20f, 20000f), gainDb.coerceIn(minDb, maxDb), 1.41f)
        selectedParamBand = updated.lastIndex
        persistParametric(updated, true)
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val autoEqLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = withContext(Dispatchers.IO) {
                try {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@withContext null
                    val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.trim().orEmpty().ifEmpty { "AutoEQ" }
                    ParametricEqEngine.parseAutoEqText(raw, name)
                } catch (_: Exception) { null }
            }
            if (imported != null) {
                for (i in 0 until bandCount) bandLevels[i] = imported.bandGainsDb.getOrElse(i) { 0f }
                preampDb = imported.preampDb.coerceIn(minPreampDb, maxPreampDb)
                val encoded = if (imported.exactFilters.isNotEmpty()) {
                    isParametricMode = true
                    selectedParamBand = 0
                    persistParametric(imported.exactFilters, true)
                    ParametricEqEngine.encodeExactPreset(preampDb, imported.exactFilters)
                } else {
                    isParametricMode = false
                    persistGraphic(true)
                    "PEQ10:${String.format(Locale.US, "%.2f", preampDb)}|" +
                        bandLevels.joinToString(",") { String.format(Locale.US, "%.2f", it) }
                }
                db.eqPresetDao().insertPreset(EqPreset(name = imported.name, bandLevels = encoded))
                Toast.makeText(context, context.getString(R.string.autoeq_imported_toast, imported.name), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, context.getString(R.string.autoeq_import_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    var showSaveNameDialog by remember { mutableStateOf(false) }
    var saveNameText by remember { mutableStateOf("") }
    var activeConsoleTab by remember { mutableIntStateOf(0) } // 0 = EQ, 1 = Crossfeed, 2 = Output
    val presetRowState = rememberLazyListState()
    var isCanvasDragging by remember { mutableStateOf(false) }

    // Studio Dual-Trace RTA FFT spectrum (64 bins, 20Hz..20kHz frequency-locked):
    // - preRtaBins: raw Pre-EQ source energy
    // - postRtaBins: true Post-EQ output energy (after Preamp + Biquads + Soft Limiter)
    var rtaMode by remember { mutableStateOf(prefs.getString("eq_rta_mode", "dual") ?: "dual") } // dual | post | pre | off
    val cycleRtaMode: () -> Unit = {
        val next = when (rtaMode) {
            "dual" -> "post"
            "post" -> "pre"
            "pre" -> "off"
            else -> "dual"
        }
        rtaMode = next
        prefs.edit().putString("eq_rta_mode", next).apply()
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    DisposableEffect(activeConsoleTab, rtaMode) {
        val needRta = activeConsoleTab == 0 && rtaMode != "off"
        VisualizerData.setPostEqRtaRequested(needRta)
        onDispose {
            VisualizerData.setPostEqRtaRequested(false)
        }
    }
    val preRtaBins = remember { FloatArray(64) }
    val postRtaBins = remember { FloatArray(64) }
    var rtaTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(activeConsoleTab, rtaMode, eqEnabled) {
        if (activeConsoleTab != 0 || rtaMode == "off") {
            preRtaBins.fill(0f)
            postRtaBins.fill(0f)
            rtaTick++
            return@LaunchedEffect
        }
        while (isActive) {
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val audioActive = VisualizerData.isPlaying && (nowMs - VisualizerData.lastFrameElapsedMs) < 350L
            val hasPost = audioActive && eqEnabled && !ParametricEqEngine.bypassedForDirect &&
                (nowMs - VisualizerData.lastPostEqFrameElapsedMs) < 400L
            val preSrc = VisualizerData.eqPreRta64
            val postSrc = VisualizerData.eqPostRta64
            var changed = false
            for (i in 0 until 64) {
                val preTarget = if (audioActive) preSrc[i].coerceIn(0f, 1f) else 0f
                val postTarget = if (!audioActive) 0f else if (hasPost) postSrc[i].coerceIn(0f, 1f) else preTarget

                val nextPre = if (preTarget > preRtaBins[i]) preRtaBins[i] * 0.42f + preTarget * 0.58f else preRtaBins[i] * 0.80f + preTarget * 0.20f
                val clampedPre = if (nextPre < 0.004f) 0f else nextPre
                if (abs(clampedPre - preRtaBins[i]) > 0.002f) changed = true
                preRtaBins[i] = clampedPre

                val nextPost = if (postTarget > postRtaBins[i]) postRtaBins[i] * 0.42f + postTarget * 0.58f else postRtaBins[i] * 0.80f + postTarget * 0.20f
                val clampedPost = if (nextPost < 0.004f) 0f else nextPost
                if (abs(clampedPost - postRtaBins[i]) > 0.002f) changed = true
                postRtaBins[i] = clampedPost
            }
            if (changed) rtaTick++
            delay(33L)
        }
    }

    // Shared real-time DSP response computation
    val activeExact = if (isParametricMode) exactFilters else emptyList()
    val curveSamples = remember(bandLevels.toList(), shelfEndsEnabled, activeExact, isParametricMode) {
        ParametricEqEngine.evaluateCombinedResponseCurve(
            gainsDb = bandLevels.toList(),
            sampleCount = 128,
            shelfEnds = shelfEndsEnabled,
            exactFilters = activeExact
        )
    }
    val peakBoostDb = remember(curveSamples) {
        var m = 0f
        for (v in curveSamples) if (v > m) m = v
        m
    }
    val maxAbsCurveDb = remember(curveSamples) {
        var m = 0f
        for (v in curveSamples) if (abs(v) > m) m = abs(v)
        m
    }
    // 统一采用专业母带标准的 ±18 dB 默认量程（完全容纳任意单频段 ±15 dB 及 Low/High Shelf 最高峰值，
    // 绝不在拖过 50Hz 等频点时突然跳变到 ±24 dB）；仅在多频段叠加总增益超过 ±17.5 dB 时平滑扩至 ±24 dB
    val graphMaxDb = if (maxAbsCurveDb > 17.5f) 24f else 18f
    val netHeadroomDb = peakBoostDb + preampDb
    val isClippingRisk = eqEnabled && netHeadroomDb > 0.25f

    val selectedFilterSpec = remember(
        isParametricMode, selectedGraphicBand, selectedParamBand,
        bandLevels.toList(), shelfEndsEnabled, exactFilters
    ) {
        if (isParametricMode) {
            exactFilters.getOrNull(selectedParamBand)
        } else {
            val idx = selectedGraphicBand.coerceIn(0, bandCount - 1)
            ParametricEqEngine.graphicBandFilterSpec(idx, bandLevels[idx], shelfEndsEnabled)
        }
    }
    val selectedEnvelope = remember(selectedFilterSpec) {
        selectedFilterSpec?.let { ParametricEqEngine.evaluateSingleFilterCurve(it, sampleCount = 128) }
    }

    val accent = MaterialTheme.colorScheme.primary.ensureReadableOnDark()

    fun applyAutoGain() {
        val auto = ParametricEqEngine.recommendedAutoPreampDb(
            gainsDb = bandLevels.toList(),
            shelfEnds = shelfEndsEnabled,
            exactFilters = activeExact
        )
        preampDb = auto
        if (isParametricMode && exactFilters.isNotEmpty()) persistParametric(exactFilters, eqEnabled)
        else persistGraphic(eqEnabled)
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun handleGraphicDrag(idx: Int, gainDb: Float, finished: Boolean) {
        selectedGraphicBand = idx
        isCanvasDragging = !finished
        bandLevels[idx] = gainDb
        if (!eqEnabled) eqEnabled = true
        if (finished) {
            persistGraphic(true)
        } else {
            if (exactFilters.isNotEmpty()) {
                exactFilters = emptyList()
                ParametricEqEngine.clearExactFilters(context)
            }
            ParametricEqEngine.applyLiveIfAttached(true, bandLevels.toList(), preampDb)
        }
    }

    fun handleParamDrag(idx: Int, freqHz: Float, gainDb: Float, finished: Boolean) {
        if (idx !in exactFilters.indices) return
        selectedParamBand = idx
        isCanvasDragging = !finished
        val updated = exactFilters.toMutableList()
        updated[idx] = updated[idx].copy(
            freqHz = freqHz.coerceIn(20f, 20000f),
            gainDb = gainDb.coerceIn(minDb, maxDb)
        )
        exactFilters = updated
        if (!eqEnabled) eqEnabled = true
        if (finished) persistParametric(updated, true)
        else ParametricEqEngine.applyLiveExactFilters(true, updated, preampDb)
    }

    fun handlePreampChange(v: Float, finished: Boolean) {
        preampDb = (v * 2f).roundToInt() / 2f
        if (finished) {
            if (isParametricMode && exactFilters.isNotEmpty()) persistParametric(exactFilters, eqEnabled)
            else persistGraphic(eqEnabled)
        } else {
            if (isParametricMode && exactFilters.isNotEmpty()) ParametricEqEngine.applyLiveExactFilters(eqEnabled, exactFilters, preampDb)
            else ParametricEqEngine.applyLiveIfAttached(eqEnabled, bandLevels.toList(), preampDb)
        }
    }

    Dialog(
        onDismissRequest = {
            exitStudioFullscreen()
            onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        ApplyDialogBlur()
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            val isLandscape = maxWidth > maxHeight
            val isTabletLandscape = isLandscape && maxWidth >= 840.dp && maxHeight >= 500.dp
            val inFullscreenStudio = wantStudioFullscreen && isLandscape
            val showRotatePrompt = wantStudioFullscreen && !isLandscape

            BackHandler(enabled = wantStudioFullscreen) {
                exitStudioFullscreen()
            }

            // Smooth animated transition between Compact Modal <-> Rotate Prompt <-> Fullscreen Studio Desk
            val stageKey = when {
                inFullscreenStudio -> 2
                showRotatePrompt -> 1
                else -> 0
            }

            AnimatedContent(
                targetState = stageKey,
                transitionSpec = {
                    (fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                        scaleIn(initialScale = 0.95f, animationSpec = tween(260, easing = FastOutSlowInEasing))) togetherWith
                        (fadeOut(tween(180)) + scaleOut(targetScale = 0.96f, animationSpec = tween(180)))
                },
                label = "eqStudioModeTransition",
                modifier = Modifier.fillMaxSize()
            ) { stage ->
                when (stage) {
                    1 -> {
                        // ── PORTRAIT ROTATE-TO-LANDSCAPE STUDIO PROMPT ──
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.45f))
                                .clickable { wantStudioFullscreen = false },
                            contentAlignment = Alignment.Center
                        ) {
                            RotateToLandscapeStudioPrompt(
                                accent = accent,
                                glassFill = glass.fill,
                                onForceLandscape = {
                                    forcedLandscapeByEq = true
                                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                },
                                onCancel = { wantStudioFullscreen = false }
                            )
                        }
                    }

                    2 -> {
                        // ── FULL-SCREEN LANDSCAPE STUDIO EQ DESK (Distinct Phone vs Tablet Layouts!) ──
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.radialGradient(
                                        colors = listOf(
                                            accent.copy(alpha = 0.14f),
                                            Color(0xF60A0D14)
                                        ),
                                        radius = 1200f
                                    )
                                )
                                .systemBarsPadding()
                                .padding(
                                    horizontal = if (isTabletLandscape) 20.dp else 12.dp,
                                    vertical = if (isTabletLandscape) 14.dp else 8.dp
                                )
                        ) {
                            if (isTabletLandscape) {
                                // ── TABLET MASTERING WORKSTATION (Generous 2-Column Mastering Console) ──
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    // Studio Top Bar (48dp)
                                    // ── Tablet Studio Top Bar (Responsive across 800dp..1440dp+ tablets & split-screen!) ──
                                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                        val compactTablet = maxWidth < 1060.dp
                                        val tabW = if (maxWidth < 920.dp) 176.dp else if (compactTablet) 204.dp else 252.dp
                                        val barGap = if (compactTablet) 6.dp else 10.dp
                                        val btnSize = if (maxWidth < 920.dp) 30.dp else 32.dp
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(barGap)
                                        ) {
                                            Column(
                                                modifier = Modifier.widthIn(max = if (compactTablet) 156.dp else 220.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.eq_studio_fullscreen_title),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = audioRoute.shortLabel(context),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (deviceBoundProfile != null) accent else Color.White.copy(alpha = 0.56f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (!compactTablet) Spacer(Modifier.width(4.dp))
                                            Box(modifier = Modifier.width(tabW)) {
                                                AuralisSegmentedTabs(
                                                    items = listOf(
                                                        stringResource(R.string.eq_tab_equalizer),
                                                        stringResource(R.string.eq_tab_crossfeed)
                                                    ),
                                                    selectedIndex = activeConsoleTab.coerceIn(0, 1),
                                                    onSelect = { activeConsoleTab = it }
                                                )
                                            }
                                            if (activeConsoleTab == 0) {
                                                EqModeTogglePill(
                                                    isParametricMode = isParametricMode,
                                                    onSelectMode = { param ->
                                                        if (param && !isParametricMode) convertGraphicToParametric()
                                                        else if (!param && isParametricMode) {
                                                            isParametricMode = false
                                                            persistGraphic(eqEnabled)
                                                        }
                                                    }
                                                )
                                            }
                                            Spacer(Modifier.weight(1f))
                                            StudioCircleIcon(
                                                icon = if (isCurrentlyPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                                description = stringResource(R.string.content_desc_play_pause),
                                                tint = if (isCurrentlyPlaying) accent else Color.White.copy(alpha = 0.92f),
                                                size = btnSize,
                                                onClick = togglePlayback
                                            )
                                            if (activeConsoleTab == 0) {
                                                AbCompareControl(
                                                    activeSlot = activeCompareSlot,
                                                    accent = accent,
                                                    onSelectSlot = ::switchToCompareSlot,
                                                    onCopyToOther = ::copyActiveSlotToOther,
                                                    copyIconSize = btnSize.coerceAtMost(30.dp)
                                                )
                                                if (!compactTablet) {
                                                    AuralisActionButton(
                                                        text = stringResource(R.string.action_import_autoeq),
                                                        style = AuralisButtonStyle.TONAL,
                                                        height = 32.dp,
                                                        pill = true,
                                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                                        leadingIcon = { Icon(Icons.Filled.FileOpen, null, modifier = Modifier.size(13.dp)) },
                                                        onClick = { autoEqLauncher.launch(arrayOf("text/plain", "*/*")) }
                                                    )
                                                } else {
                                                    StudioCircleIcon(
                                                        icon = Icons.Filled.FileOpen,
                                                        description = stringResource(R.string.action_import_autoeq),
                                                        tint = Color.White.copy(alpha = 0.84f),
                                                        size = btnSize,
                                                        onClick = { autoEqLauncher.launch(arrayOf("text/plain", "*/*")) }
                                                    )
                                                }
                                                StudioCircleIcon(
                                                    icon = Icons.Filled.Save,
                                                    description = stringResource(R.string.action_save_preset),
                                                    tint = accent,
                                                    size = btnSize,
                                                    onClick = { showSaveNameDialog = true }
                                                )
                                                StudioCircleIcon(
                                                    icon = Icons.Filled.Refresh,
                                                    description = stringResource(R.string.action_reset),
                                                    tint = Color.White.copy(alpha = 0.82f),
                                                    size = btnSize,
                                                    onClick = ::resetCurrentEq
                                                )
                                                AuralisSwitch(
                                                    checked = eqEnabled,
                                                    onCheckedChange = { checked ->
                                                        if (isParametricMode && exactFilters.isNotEmpty()) persistParametric(exactFilters, checked)
                                                        else persistGraphic(checked)
                                                    }
                                                )
                                            } else {
                                                AuralisSwitch(
                                                    checked = crossfeedEnabled,
                                                    onCheckedChange = { checked ->
                                                        crossfeedEnabled = checked
                                                        PlaybackService.instance?.applyCrossfeedConfig(checked, crossfeedPreset, crossfeedAngleDeg)
                                                            ?: CrossfeedEngine.saveSettings(context, checked, crossfeedPreset, crossfeedAngleDeg)
                                                    }
                                                )
                                            }
                                            StudioCircleIcon(
                                                icon = Icons.Filled.FullscreenExit,
                                                description = stringResource(R.string.eq_exit_fullscreen),
                                                tint = Color.White.copy(alpha = 0.88f),
                                                size = btnSize,
                                                onClick = { exitStudioFullscreen() }
                                            )
                                            StudioCircleIcon(
                                                icon = Icons.Filled.Close,
                                                description = stringResource(R.string.action_close),
                                                tint = Color.White.copy(alpha = 0.88f),
                                                size = btnSize,
                                                onClick = { exitStudioFullscreen(); onDismiss() }
                                            )
                                        }
                                    }

                                    if (activeConsoleTab == 1) {
                                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                            CrossfeedConsoleTab(
                                                crossfeedEnabled = crossfeedEnabled,
                                                crossfeedPreset = crossfeedPreset,
                                                crossfeedAngleDeg = crossfeedAngleDeg,
                                                accent = accent,
                                                canvasHeight = 260.dp,
                                                onPresetChange = { presetItem ->
                                                    crossfeedPreset = presetItem
                                                    if (!crossfeedEnabled) crossfeedEnabled = true
                                                    PlaybackService.instance?.applyCrossfeedConfig(true, presetItem, crossfeedAngleDeg)
                                                        ?: CrossfeedEngine.saveSettings(context, true, presetItem, crossfeedAngleDeg)
                                                },
                                                onAngleChange = { deg, finished ->
                                                    crossfeedAngleDeg = deg
                                                    if (finished) CrossfeedEngine.saveSettings(context, crossfeedEnabled, crossfeedPreset, deg)
                                                    else CrossfeedEngine.updateRuntime(crossfeedEnabled, crossfeedPreset, deg)
                                                },
                                                onReset = {
                                                    crossfeedEnabled = false
                                                    crossfeedPreset = CrossfeedPreset.BS2B
                                                    crossfeedAngleDeg = 60f
                                                    PlaybackService.instance?.applyCrossfeedConfig(false, CrossfeedPreset.BS2B, 60f)
                                                        ?: CrossfeedEngine.saveSettings(context, false, CrossfeedPreset.BS2B, 60f)
                                                }
                                            )
                                        }
                                    } else {
                                        // Tablet Asymmetric Golden Ratio Split (Left 68% Analyzer + Faders | Right 32% Mastering Rail)
                                        Row(
                                            modifier = Modifier.weight(1f).fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            // LEFT MASTERING STAGE (68%)
                                            Column(
                                                modifier = Modifier.weight(0.68f).fillMaxHeight(),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                EqPresetsRibbon(
                                                    presetRowState = presetRowState,
                                                    customPresets = customPresets,
                                                    curatedPresets = curatedPresets,
                                                    isParametricMode = isParametricMode,
                                                    bandLevels = bandLevels,
                                                    accent = accent,
                                                    onApplyCustom = ::applyCustomPreset,
                                                    onDeleteCustom = { id -> scope.launch { db.eqPresetDao().deletePreset(id) } },
                                                    onApplyCurated = ::applyCuratedPreset
                                                )

                                                ProEqAnalyzerCanvas(
                                                    curveSamples = curveSamples,
                                                    selectedEnvelope = selectedEnvelope,
                                                    preRtaBins = preRtaBins,
                                                    postRtaBins = postRtaBins,
                                                    rtaMode = rtaMode,
                                                    onCycleRtaMode = cycleRtaMode,
                                                    rtaTick = rtaTick,
                                                    graphMaxDb = graphMaxDb,
                                                    eqEnabled = eqEnabled,
                                                    accent = accent,
                                                    isParametricMode = isParametricMode,
                                                    bandLevels = bandLevels,
                                                    exactFilters = exactFilters,
                                                    selectedGraphicBand = selectedGraphicBand,
                                                    selectedParamBand = selectedParamBand,
                                                    isDragging = isCanvasDragging,
                                                    selectedFilterSpec = selectedFilterSpec,
                                                    onSelectGraphicBand = { selectedGraphicBand = it },
                                                    onGraphicDrag = ::handleGraphicDrag,
                                                    onSelectParamBand = { selectedParamBand = it },
                                                    onParamDrag = ::handleParamDrag,
                                                    onDoubleTapAddParam = { fHz, gDb -> addParametricBand(fHz, gDb) },
                                                    modifier = Modifier.weight(1f).fillMaxWidth()
                                                )

                                                if (!isParametricMode) {
                                                    VerticalFaderBank(
                                                        bandLabels = bandLabels,
                                                        bandLevels = bandLevels,
                                                        selectedBand = selectedGraphicBand,
                                                        minDb = minDb,
                                                        maxDb = maxDb,
                                                        accent = accent,
                                                        enabled = eqEnabled,
                                                        height = 148.dp,
                                                        onSelectBand = { selectedGraphicBand = it },
                                                        onBandChange = ::handleGraphicDrag
                                                    )
                                                } else {
                                                    ParametricBandRibbonCard(
                                                        filters = exactFilters,
                                                        selectedIndex = selectedParamBand.coerceIn(0, (exactFilters.size - 1).coerceAtLeast(0)),
                                                        accent = accent,
                                                        onSelectBand = { selectedParamBand = it },
                                                        onAddBand = { addParametricBand() },
                                                        onRemoveBand = { idx ->
                                                            if (exactFilters.size > 1 && idx in exactFilters.indices) {
                                                                val updated = exactFilters.toMutableList().also { it.removeAt(idx) }
                                                                selectedParamBand = idx.coerceAtMost(updated.lastIndex)
                                                                persistParametric(updated, eqEnabled)
                                                            }
                                                        }
                                                    )
                                                }
                                            }

                                            // RIGHT MASTERING SIDEBAR (32%)
                                            Column(
                                                modifier = Modifier
                                                    .weight(0.32f)
                                                    .fillMaxHeight()
                                                    .clip(RoundedCornerShape(22.dp))
                                                    .background(Color.White.copy(alpha = 0.045f))
                                                    .border(0.6.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(22.dp))
                                                    .verticalScroll(rememberScrollState())
                                                    .padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                // 1) Headroom & Preamp Mastering Card
                                                StudioHeadroomCard(
                                                    preampDb = preampDb,
                                                    minPreampDb = minPreampDb,
                                                    maxPreampDb = maxPreampDb,
                                                    netHeadroomDb = netHeadroomDb,
                                                    isClippingRisk = isClippingRisk,
                                                    accent = accent,
                                                    onPreampChange = ::handlePreampChange,
                                                    onAutoGain = ::applyAutoGain
                                                )

                                                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                                                // 2) Active Band Inspector (Mode-Specific)
                                                if (isParametricMode) {
                                                    ParametricBandInspectorControls(
                                                        filters = exactFilters,
                                                        selectedIndex = selectedParamBand.coerceIn(0, (exactFilters.size - 1).coerceAtLeast(0)),
                                                        accent = accent,
                                                        onUpdateBand = { idx, updatedBand, finished ->
                                                            if (idx in exactFilters.indices) {
                                                                val updated = exactFilters.toMutableList()
                                                                updated[idx] = updatedBand
                                                                exactFilters = updated
                                                                if (!eqEnabled) eqEnabled = true
                                                                if (finished) persistParametric(updated, true)
                                                                else ParametricEqEngine.applyLiveExactFilters(true, updated, preampDb)
                                                            }
                                                        }
                                                    )
                                                } else {
                                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                text = stringResource(
                                                                    R.string.eq_selected_band_label,
                                                                    formatFreqLabel(ParametricEqEngine.BAND_FREQS_HZ[selectedGraphicBand])
                                                                ),
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = Color.White
                                                            )
                                                            Text(
                                                                text = String.format(Locale.US, "%+.1f dB", bandLevels[selectedGraphicBand]),
                                                                fontFamily = FontFamily.Monospace,
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                color = accent
                                                            )
                                                        }
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            AuralisChip(
                                                                label = stringResource(R.string.eq_shelf_ends_label),
                                                                selected = shelfEndsEnabled,
                                                                onClick = {
                                                                    shelfEndsEnabled = !shelfEndsEnabled
                                                                    ParametricEqEngine.setShelfEndsEnabled(context, shelfEndsEnabled)
                                                                }
                                                            )
                                                        }
                                                    }
                                                }

                                                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                                                // 3) Integrated Output, L/R Balance, Mono Mix & Device Binding (Tablet Exclusive!)
                                                StudioOutputBalanceCompactCard(
                                                    balanceDb = balanceDb,
                                                    monoMix = monoMix,
                                                    accent = accent,
                                                    deviceBound = deviceBoundProfile != null,
                                                    deviceName = audioRoute.displayName,
                                                    onBalanceChange = {
                                                        balanceDb = it
                                                        ParametricEqEngine.setChannelBalanceDb(context, it)
                                                    },
                                                    onMonoMixChange = {
                                                        monoMix = it
                                                        ParametricEqEngine.setMonoMix(context, it)
                                                    },
                                                    onToggleBind = ::toggleDeviceBinding
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                // ── PHONE LANDSCAPE FOCUSED STUDIO DESK (Ultra-Clean, Giant Graph, Zero Clutter!) ──
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    // Slim 38dp Phone Studio Header
                                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                        val compactLand = maxWidth < 680.dp
                                        val showTitle = maxWidth >= 610.dp
                                        val iconSz = if (compactLand) 28.dp else 32.dp
                                        val rowGap = if (compactLand) 4.dp else 6.dp
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(rowGap)
                                        ) {
                                            if (showTitle) {
                                                Text(
                                                    text = stringResource(R.string.eq_studio_fullscreen_short),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            EqModeTogglePill(
                                                isParametricMode = isParametricMode,
                                                onSelectMode = { param ->
                                                    if (param && !isParametricMode) convertGraphicToParametric()
                                                    else if (!param && isParametricMode) {
                                                        isParametricMode = false
                                                        persistGraphic(eqEnabled)
                                                    }
                                                }
                                            )
                                            Spacer(Modifier.weight(1f))
                                            StudioCircleIcon(
                                                icon = if (isCurrentlyPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                                description = stringResource(R.string.content_desc_play_pause),
                                                tint = if (isCurrentlyPlaying) accent else Color.White.copy(alpha = 0.92f),
                                                size = iconSz,
                                                onClick = togglePlayback
                                            )
                                            AbCompareControl(
                                                activeSlot = activeCompareSlot,
                                                accent = accent,
                                                onSelectSlot = ::switchToCompareSlot,
                                                onCopyToOther = ::copyActiveSlotToOther,
                                                copyIconSize = iconSz
                                            )
                                            StudioCircleIcon(
                                                icon = Icons.Filled.FileOpen,
                                                description = stringResource(R.string.action_import_autoeq),
                                                tint = Color.White.copy(alpha = 0.82f),
                                                size = iconSz,
                                                onClick = { autoEqLauncher.launch(arrayOf("text/plain", "*/*")) }
                                            )
                                            StudioCircleIcon(
                                                icon = Icons.Filled.Save,
                                                description = stringResource(R.string.action_save_preset),
                                                tint = accent,
                                                size = iconSz,
                                                onClick = { showSaveNameDialog = true }
                                            )
                                            StudioCircleIcon(
                                                icon = Icons.Filled.Refresh,
                                                description = stringResource(R.string.action_reset),
                                                tint = Color.White.copy(alpha = 0.82f),
                                                size = iconSz,
                                                onClick = ::resetCurrentEq
                                            )
                                            AuralisSwitch(
                                                checked = eqEnabled,
                                                onCheckedChange = { checked ->
                                                    if (isParametricMode && exactFilters.isNotEmpty()) persistParametric(exactFilters, checked)
                                                    else persistGraphic(checked)
                                                }
                                            )
                                            StudioCircleIcon(
                                                icon = Icons.Filled.FullscreenExit,
                                                description = stringResource(R.string.eq_exit_fullscreen),
                                                tint = Color.White.copy(alpha = 0.88f),
                                                size = iconSz,
                                                onClick = { exitStudioFullscreen() }
                                            )
                                        }
                                    }

                                    // Phone Focused 2-Column Split (Left 65% Giant Analyzer + Presets/Bands | Right 35% Precision Rail)
                                    Row(
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(0.65f).fillMaxHeight(),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            ProEqAnalyzerCanvas(
                                                curveSamples = curveSamples,
                                                selectedEnvelope = selectedEnvelope,
                                                preRtaBins = preRtaBins,
                                                postRtaBins = postRtaBins,
                                                rtaMode = rtaMode,
                                                onCycleRtaMode = cycleRtaMode,
                                                rtaTick = rtaTick,
                                                graphMaxDb = graphMaxDb,
                                                eqEnabled = eqEnabled,
                                                accent = accent,
                                                isParametricMode = isParametricMode,
                                                bandLevels = bandLevels,
                                                exactFilters = exactFilters,
                                                selectedGraphicBand = selectedGraphicBand,
                                                selectedParamBand = selectedParamBand,
                                                isDragging = isCanvasDragging,
                                                selectedFilterSpec = selectedFilterSpec,
                                                onSelectGraphicBand = { selectedGraphicBand = it },
                                                onGraphicDrag = ::handleGraphicDrag,
                                                onSelectParamBand = { selectedParamBand = it },
                                                onParamDrag = ::handleParamDrag,
                                                onDoubleTapAddParam = { fHz, gDb -> addParametricBand(fHz, gDb) },
                                                modifier = Modifier.weight(1f).fillMaxWidth()
                                            )

                                            if (!isParametricMode) {
                                                EqPresetsRibbon(
                                                    presetRowState = presetRowState,
                                                    customPresets = customPresets,
                                                    curatedPresets = curatedPresets,
                                                    isParametricMode = false,
                                                    bandLevels = bandLevels,
                                                    accent = accent,
                                                    onApplyCustom = ::applyCustomPreset,
                                                    onDeleteCustom = { id -> scope.launch { db.eqPresetDao().deletePreset(id) } },
                                                    onApplyCurated = ::applyCuratedPreset
                                                )
                                            } else {
                                                ParametricBandRibbonCard(
                                                    filters = exactFilters,
                                                    selectedIndex = selectedParamBand.coerceIn(0, (exactFilters.size - 1).coerceAtLeast(0)),
                                                    accent = accent,
                                                    onSelectBand = { selectedParamBand = it },
                                                    onAddBand = { addParametricBand() },
                                                    onRemoveBand = { idx ->
                                                        if (exactFilters.size > 1 && idx in exactFilters.indices) {
                                                            val updated = exactFilters.toMutableList().also { it.removeAt(idx) }
                                                            selectedParamBand = idx.coerceAtMost(updated.lastIndex)
                                                            persistParametric(updated, eqEnabled)
                                                        }
                                                    }
                                                )
                                            }
                                        }

                                        // Right Focused Precision Column (Phone Landscape — compact spacing so Preamp + Freq/Gain/Q ALL fit cleanly!)
                                        Column(
                                            modifier = Modifier
                                                .weight(0.35f)
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(Color.White.copy(alpha = 0.045f))
                                                .border(0.6.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(18.dp))
                                                .verticalScroll(rememberScrollState())
                                                .padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            StudioHeadroomCard(
                                                preampDb = preampDb,
                                                minPreampDb = minPreampDb,
                                                maxPreampDb = maxPreampDb,
                                                netHeadroomDb = netHeadroomDb,
                                                isClippingRisk = isClippingRisk,
                                                accent = accent,
                                                onPreampChange = ::handlePreampChange,
                                                onAutoGain = ::applyAutoGain
                                            )

                                            if (isParametricMode) {
                                                ParametricBandInspectorControls(
                                                    filters = exactFilters,
                                                    selectedIndex = selectedParamBand.coerceIn(0, (exactFilters.size - 1).coerceAtLeast(0)),
                                                    accent = accent,
                                                    compact = true,
                                                    onUpdateBand = { idx, updatedBand, finished ->
                                                        if (idx in exactFilters.indices) {
                                                            val updated = exactFilters.toMutableList()
                                                            updated[idx] = updatedBand
                                                            exactFilters = updated
                                                            if (!eqEnabled) eqEnabled = true
                                                            if (finished) persistParametric(updated, true)
                                                            else ParametricEqEngine.applyLiveExactFilters(true, updated, preampDb)
                                                        }
                                                    }
                                                )
                                            } else {
                                                val selGain = bandLevels[selectedGraphicBand]
                                                StudioParamRow(
                                                    label = bandLabels[selectedGraphicBand],
                                                    valueText = String.format(Locale.US, "%+.1fdB", selGain),
                                                    accent = accent,
                                                    value = selGain,
                                                    valueRange = minDb..maxDb,
                                                    onValueChange = { v ->
                                                        val snapped = (v * 2f).roundToInt() / 2f
                                                        handleGraphicDrag(selectedGraphicBand, if (abs(snapped) < 0.25f) 0f else snapped, false)
                                                    },
                                                    onValueChangeFinished = {
                                                        handleGraphicDrag(selectedGraphicBand, bandLevels[selectedGraphicBand], true)
                                                    }
                                                )
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    AuralisChip(
                                                        label = stringResource(R.string.eq_shelf_ends_label),
                                                        selected = shelfEndsEnabled,
                                                        onClick = {
                                                            shelfEndsEnabled = !shelfEndsEnabled
                                                            ParametricEqEngine.setShelfEndsEnabled(context, shelfEndsEnabled)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        // ── COMPACT MODAL STUDIO SHEET (Zero Clipping on Phone Portrait & Tablet Landscape!) ──
                        val rootMaxHeight = this@BoxWithConstraints.maxHeight
                        val compactVertical = rootMaxHeight < 650.dp
                        val analyzerHeight = if (compactVertical) 168.dp else 200.dp
                        val faderHeight = if (compactVertical) 114.dp else 132.dp

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .systemBarsPadding(),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth(0.95f)
                                    .widthIn(max = 620.dp)
                                    .heightIn(max = (rootMaxHeight - 24.dp).coerceAtMost(760.dp))
                                    .auralisGlassDialogBorder(RoundedCornerShape(28.dp)),
                                shape = RoundedCornerShape(28.dp),
                                color = glass.fill,
                                tonalElevation = 0.dp
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = if (compactVertical) 10.dp else 14.dp)
                                ) {
                                    // ── Studio Header Row (Airy & Uncrushed: Title + Device full visibility, 4 primary controls only!) ──
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.dsp_console_title),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = audioRoute.shortLabel(context),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (deviceBoundProfile != null) accent else Color.White.copy(alpha = 0.58f),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (deviceBoundProfile != null) {
                                                    Icon(Icons.Filled.Link, null, tint = accent, modifier = Modifier.size(12.dp))
                                                }
                                            }
                                        }

                                        StudioCircleIcon(
                                            icon = if (isCurrentlyPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                            description = stringResource(R.string.content_desc_play_pause),
                                            tint = if (isCurrentlyPlaying) accent else Color.White.copy(alpha = 0.92f),
                                            onClick = togglePlayback
                                        )

                                        if (activeConsoleTab == 0) {
                                            StudioCircleIcon(
                                                icon = Icons.Filled.Fullscreen,
                                                description = stringResource(R.string.eq_enter_fullscreen),
                                                tint = Color.White.copy(alpha = 0.88f),
                                                onClick = { wantStudioFullscreen = true }
                                            )
                                            AuralisSwitch(
                                                checked = eqEnabled,
                                                onCheckedChange = { checked ->
                                                    if (isParametricMode && exactFilters.isNotEmpty()) persistParametric(exactFilters, checked)
                                                    else persistGraphic(checked)
                                                }
                                            )
                                        } else if (activeConsoleTab == 1) {
                                            AuralisSwitch(
                                                checked = crossfeedEnabled,
                                                onCheckedChange = { checked ->
                                                    crossfeedEnabled = checked
                                                    PlaybackService.instance?.applyCrossfeedConfig(checked, crossfeedPreset, crossfeedAngleDeg)
                                                        ?: CrossfeedEngine.saveSettings(context, checked, crossfeedPreset, crossfeedAngleDeg)
                                                }
                                            )
                                        }

                                        StudioCircleIcon(
                                            icon = Icons.Filled.Close,
                                            description = stringResource(R.string.action_close),
                                            tint = Color.White.copy(alpha = 0.88f),
                                            onClick = onDismiss
                                        )
                                    }

                                    Spacer(Modifier.height(if (compactVertical) 8.dp else 11.dp))

                                    AuralisSegmentedTabs(
                                        items = listOf(
                                            stringResource(R.string.eq_tab_equalizer),
                                            stringResource(R.string.eq_tab_crossfeed),
                                            stringResource(R.string.eq_tab_output)
                                        ),
                                        selectedIndex = activeConsoleTab,
                                        onSelect = { activeConsoleTab = it }
                                    )

                                    Spacer(Modifier.height(if (compactVertical) 8.dp else 11.dp))

                                    when (activeConsoleTab) {
                                        0 -> {
                                            // Responsive Mode + A/B + Studio Utilities Strip (adapts cleanly to 320dp..540dp+ screens with zero squishing!)
                                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                                val wideStrip = maxWidth >= 386.dp
                                                if (wideStrip) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                    ) {
                                                        EqModeTogglePill(
                                                            isParametricMode = isParametricMode,
                                                            onSelectMode = { paramMode ->
                                                                if (paramMode && !isParametricMode) convertGraphicToParametric()
                                                                else if (!paramMode && isParametricMode) {
                                                                    isParametricMode = false
                                                                    persistGraphic(eqEnabled)
                                                                }
                                                            }
                                                        )
                                                        Spacer(Modifier.weight(1f))
                                                        AbCompareControl(
                                                            activeSlot = activeCompareSlot,
                                                            accent = accent,
                                                            onSelectSlot = ::switchToCompareSlot,
                                                            onCopyToOther = ::copyActiveSlotToOther
                                                        )
                                                        StudioCircleIcon(
                                                            icon = Icons.Filled.FileOpen,
                                                            description = stringResource(R.string.action_import_autoeq),
                                                            tint = Color.White.copy(alpha = 0.82f),
                                                            size = 28.dp,
                                                            onClick = { autoEqLauncher.launch(arrayOf("text/plain", "*/*")) }
                                                        )
                                                        StudioCircleIcon(
                                                            icon = Icons.Filled.Save,
                                                            description = stringResource(R.string.action_save_preset),
                                                            tint = accent,
                                                            size = 28.dp,
                                                            onClick = { showSaveNameDialog = true }
                                                        )
                                                        StudioCircleIcon(
                                                            icon = Icons.Filled.Refresh,
                                                            description = stringResource(R.string.action_reset),
                                                            tint = Color.White.copy(alpha = 0.78f),
                                                            size = 28.dp,
                                                            onClick = ::resetCurrentEq
                                                        )
                                                    }
                                                } else {
                                                    Column(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            EqModeTogglePill(
                                                                isParametricMode = isParametricMode,
                                                                onSelectMode = { paramMode ->
                                                                    if (paramMode && !isParametricMode) convertGraphicToParametric()
                                                                    else if (!paramMode && isParametricMode) {
                                                                        isParametricMode = false
                                                                        persistGraphic(eqEnabled)
                                                                    }
                                                                }
                                                            )
                                                            Spacer(Modifier.weight(1f))
                                                            AbCompareControl(
                                                                activeSlot = activeCompareSlot,
                                                                accent = accent,
                                                                onSelectSlot = ::switchToCompareSlot,
                                                                onCopyToOther = ::copyActiveSlotToOther,
                                                                showCopy = false
                                                            )
                                                        }
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            StudioCompactActionPill(
                                                                icon = Icons.Filled.ContentCopy,
                                                                label = stringResource(R.string.action_copy),
                                                                tint = Color.White.copy(alpha = 0.80f),
                                                                modifier = Modifier.weight(1f),
                                                                onClick = ::copyActiveSlotToOther
                                                            )
                                                            StudioCompactActionPill(
                                                                icon = Icons.Filled.FileOpen,
                                                                label = stringResource(R.string.eq_action_import_short),
                                                                tint = Color.White.copy(alpha = 0.82f),
                                                                modifier = Modifier.weight(1f),
                                                                onClick = { autoEqLauncher.launch(arrayOf("text/plain", "*/*")) }
                                                            )
                                                            StudioCompactActionPill(
                                                                icon = Icons.Filled.Save,
                                                                label = stringResource(R.string.action_save),
                                                                tint = accent,
                                                                modifier = Modifier.weight(1f),
                                                                onClick = { showSaveNameDialog = true }
                                                            )
                                                            StudioCompactActionPill(
                                                                icon = Icons.Filled.Refresh,
                                                                label = stringResource(R.string.action_reset),
                                                                tint = Color.White.copy(alpha = 0.82f),
                                                                modifier = Modifier.weight(1f),
                                                                onClick = ::resetCurrentEq
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            Spacer(Modifier.height(if (compactVertical) 6.dp else 8.dp))

                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .weight(1f, fill = false)
                                                    .verticalScroll(rememberScrollState()),
                                                verticalArrangement = Arrangement.spacedBy(if (compactVertical) 7.dp else 9.dp)
                                            ) {
                                                EqPresetsRibbon(
                                                    presetRowState = presetRowState,
                                                    customPresets = customPresets,
                                                    curatedPresets = curatedPresets,
                                                    isParametricMode = isParametricMode,
                                                    bandLevels = bandLevels,
                                                    accent = accent,
                                                    onApplyCustom = ::applyCustomPreset,
                                                    onDeleteCustom = { id -> scope.launch { db.eqPresetDao().deletePreset(id) } },
                                                    onApplyCurated = ::applyCuratedPreset
                                                )

                                                ProEqAnalyzerCanvas(
                                                    curveSamples = curveSamples,
                                                    selectedEnvelope = selectedEnvelope,
                                                    preRtaBins = preRtaBins,
                                                    postRtaBins = postRtaBins,
                                                    rtaMode = rtaMode,
                                                    onCycleRtaMode = cycleRtaMode,
                                                    rtaTick = rtaTick,
                                                    graphMaxDb = graphMaxDb,
                                                    eqEnabled = eqEnabled,
                                                    accent = accent,
                                                    isParametricMode = isParametricMode,
                                                    bandLevels = bandLevels,
                                                    exactFilters = exactFilters,
                                                    selectedGraphicBand = selectedGraphicBand,
                                                    selectedParamBand = selectedParamBand,
                                                    isDragging = isCanvasDragging,
                                                    selectedFilterSpec = selectedFilterSpec,
                                                    onSelectGraphicBand = { selectedGraphicBand = it },
                                                    onGraphicDrag = ::handleGraphicDrag,
                                                    onSelectParamBand = { selectedParamBand = it },
                                                    onParamDrag = ::handleParamDrag,
                                                    onDoubleTapAddParam = { fHz, gDb -> addParametricBand(fHz, gDb) },
                                                    modifier = Modifier.fillMaxWidth().height(analyzerHeight)
                                                )

                                                // Preamp & Headroom Clip-Guard Strip
                                                StudioHeadroomCard(
                                                    preampDb = preampDb,
                                                    minPreampDb = minPreampDb,
                                                    maxPreampDb = maxPreampDb,
                                                    netHeadroomDb = netHeadroomDb,
                                                    isClippingRisk = isClippingRisk,
                                                    accent = accent,
                                                    onPreampChange = ::handlePreampChange,
                                                    onAutoGain = ::applyAutoGain
                                                )

                                                if (!isParametricMode) {
                                                    VerticalFaderBank(
                                                        bandLabels = bandLabels,
                                                        bandLevels = bandLevels,
                                                        selectedBand = selectedGraphicBand,
                                                        minDb = minDb,
                                                        maxDb = maxDb,
                                                        accent = accent,
                                                        enabled = eqEnabled,
                                                        height = faderHeight,
                                                        onSelectBand = { selectedGraphicBand = it },
                                                        onBandChange = ::handleGraphicDrag
                                                    )
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        AuralisChip(
                                                            label = stringResource(R.string.eq_shelf_ends_label),
                                                            selected = shelfEndsEnabled,
                                                            onClick = {
                                                                shelfEndsEnabled = !shelfEndsEnabled
                                                                ParametricEqEngine.setShelfEndsEnabled(context, shelfEndsEnabled)
                                                            }
                                                        )
                                                        Text(
                                                            text = stringResource(R.string.eq_double_tap_reset_hint),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = Color.White.copy(alpha = 0.48f),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                } else {
                                                    ParametricBandRibbonCard(
                                                        filters = exactFilters,
                                                        selectedIndex = selectedParamBand.coerceIn(0, (exactFilters.size - 1).coerceAtLeast(0)),
                                                        accent = accent,
                                                        onSelectBand = { selectedParamBand = it },
                                                        onAddBand = { addParametricBand() },
                                                        onRemoveBand = { idx ->
                                                            if (exactFilters.size > 1 && idx in exactFilters.indices) {
                                                                val updated = exactFilters.toMutableList().also { it.removeAt(idx) }
                                                                selectedParamBand = idx.coerceAtMost(updated.lastIndex)
                                                                persistParametric(updated, eqEnabled)
                                                            }
                                                        }
                                                    )
                                                    ParametricBandInspectorControls(
                                                        filters = exactFilters,
                                                        selectedIndex = selectedParamBand.coerceIn(0, (exactFilters.size - 1).coerceAtLeast(0)),
                                                        accent = accent,
                                                        onUpdateBand = { idx, updatedBand, finished ->
                                                            if (idx in exactFilters.indices) {
                                                                val updated = exactFilters.toMutableList()
                                                                updated[idx] = updatedBand
                                                                exactFilters = updated
                                                                if (!eqEnabled) eqEnabled = true
                                                                if (finished) persistParametric(updated, true)
                                                                else ParametricEqEngine.applyLiveExactFilters(true, updated, preampDb)
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        1 -> {
                                            CrossfeedConsoleTab(
                                                crossfeedEnabled = crossfeedEnabled,
                                                crossfeedPreset = crossfeedPreset,
                                                crossfeedAngleDeg = crossfeedAngleDeg,
                                                accent = accent,
                                                canvasHeight = if (compactVertical) 128.dp else 152.dp,
                                                onPresetChange = { presetItem ->
                                                    crossfeedPreset = presetItem
                                                    if (!crossfeedEnabled) crossfeedEnabled = true
                                                    PlaybackService.instance?.applyCrossfeedConfig(true, presetItem, crossfeedAngleDeg)
                                                        ?: CrossfeedEngine.saveSettings(context, true, presetItem, crossfeedAngleDeg)
                                                },
                                                onAngleChange = { deg, finished ->
                                                    crossfeedAngleDeg = deg
                                                    if (finished) CrossfeedEngine.saveSettings(context, crossfeedEnabled, crossfeedPreset, deg)
                                                    else CrossfeedEngine.updateRuntime(crossfeedEnabled, crossfeedPreset, deg)
                                                },
                                                onReset = {
                                                    crossfeedEnabled = false
                                                    crossfeedPreset = CrossfeedPreset.BS2B
                                                    crossfeedAngleDeg = 60f
                                                    PlaybackService.instance?.applyCrossfeedConfig(false, CrossfeedPreset.BS2B, 60f)
                                                        ?: CrossfeedEngine.saveSettings(context, false, CrossfeedPreset.BS2B, 60f)
                                                }
                                            )
                                        }

                                        else -> {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .verticalScroll(rememberScrollState()),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                AuralisModalGroup {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = stringResource(R.string.device_eq_active_badge, audioRoute.shortLabel(context)),
                                                                style = MaterialTheme.typography.bodyMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = Color.White,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = stringResource(R.string.eq_device_binding_desc),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = Color.White.copy(alpha = 0.60f)
                                                            )
                                                        }
                                                        AuralisActionButton(
                                                            text = stringResource(
                                                                if (deviceBoundProfile != null) R.string.device_eq_unbind
                                                                else R.string.device_eq_bind_current
                                                            ),
                                                            style = if (deviceBoundProfile != null) AuralisButtonStyle.PRIMARY else AuralisButtonStyle.TONAL,
                                                            height = 32.dp,
                                                            pill = true,
                                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                                            leadingIcon = {
                                                                Icon(
                                                                    if (deviceBoundProfile != null) Icons.Filled.LinkOff else Icons.Filled.Link,
                                                                    null,
                                                                    modifier = Modifier.size(14.dp)
                                                                )
                                                            },
                                                            onClick = ::toggleDeviceBinding
                                                        )
                                                    }
                                                }

                                                AuralisModalGroup {
                                                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(stringResource(R.string.eq_balance_label), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
                                                            Text(
                                                                text = when {
                                                                    balanceDb < -0.05f -> stringResource(R.string.eq_balance_left, -balanceDb)
                                                                    balanceDb > 0.05f -> stringResource(R.string.eq_balance_right, balanceDb)
                                                                    else -> stringResource(R.string.eq_balance_center)
                                                                },
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontFamily = FontFamily.Monospace,
                                                                color = accent,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.clickable {
                                                                    balanceDb = 0f
                                                                    ParametricEqEngine.setChannelBalanceDb(context, 0f)
                                                                }
                                                            )
                                                        }
                                                        Spacer(Modifier.height(4.dp))
                                                        AuralisSlider(
                                                            value = balanceDb,
                                                            onValueChange = {
                                                                val snapped = (it * 10f).roundToInt() / 10f
                                                                balanceDb = if (abs(snapped) < 0.25f) 0f else snapped
                                                                ParametricEqEngine.setChannelBalanceDb(context, balanceDb)
                                                            },
                                                            valueRange = -12f..12f
                                                        )
                                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                            Text("L -12 dB", fontSize = 10.sp, color = Color.White.copy(alpha = 0.45f))
                                                            Text("0 dB", fontSize = 10.sp, color = Color.White.copy(alpha = 0.45f))
                                                            Text("R +12 dB", fontSize = 10.sp, color = Color.White.copy(alpha = 0.45f))
                                                        }
                                                    }
                                                    HorizontalDivider(modifier = Modifier.padding(horizontal = 14.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(stringResource(R.string.eq_mono_mix_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Color.White)
                                                            Text(stringResource(R.string.eq_mono_mix_subtitle), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.60f))
                                                        }
                                                        AuralisSwitch(
                                                            checked = monoMix,
                                                            onCheckedChange = {
                                                                monoMix = it
                                                                ParametricEqEngine.setMonoMix(context, it)
                                                            }
                                                        )
                                                    }
                                                }

                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(Color.White.copy(alpha = 0.045f))
                                                        .border(0.5.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(14.dp))
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.eq_engine_spec_badge),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color.White.copy(alpha = 0.62f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSaveNameDialog) {
        AlertDialog(
            onDismissRequest = { showSaveNameDialog = false },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = glass.fill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.action_save_preset)) },
            text = {
                AuralisTextField(
                    value = saveNameText,
                    onValueChange = { saveNameText = it },
                    placeholder = stringResource(R.string.preset_name_label),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                ApplyDialogBlur()
                AuralisActionButton(
                    text = stringResource(R.string.action_save),
                    style = AuralisButtonStyle.PRIMARY,
                    onClick = {
                        if (saveNameText.isNotBlank()) {
                            scope.launch {
                                val encoded = if (isParametricMode && exactFilters.isNotEmpty()) {
                                    ParametricEqEngine.encodeExactPreset(preampDb, exactFilters)
                                } else {
                                    "PEQ10:${String.format(Locale.US, "%.2f", preampDb)}|" +
                                        bandLevels.joinToString(",") { String.format(Locale.US, "%.2f", it) }
                                }
                                db.eqPresetDao().insertPreset(EqPreset(name = saveNameText.trim(), bandLevels = encoded))
                                showSaveNameDialog = false
                                saveNameText = ""
                            }
                        }
                    }
                )
            },
            dismissButton = {
                AuralisActionButton(
                    text = stringResource(R.string.action_cancel),
                    style = AuralisButtonStyle.GHOST,
                    onClick = { showSaveNameDialog = false }
                )
            }
        )
    }
}

@Composable
private fun RotateToLandscapeStudioPrompt(
    accent: Color,
    glassFill: Color,
    onForceLandscape: () -> Unit,
    onCancel: () -> Unit
) {
    val infinite = rememberInfiniteTransition(label = "rotatePhoneHint")
    val phoneAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = -90f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, delayMillis = 350, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "phoneTiltAngle"
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth(0.86f)
            .widthIn(max = 360.dp)
            .auralisGlassDialogBorder(RoundedCornerShape(26.dp))
            .clickable(enabled = false) {},
        shape = RoundedCornerShape(26.dp),
        color = glassFill,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(74.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f))
                    .border(0.8.dp, accent.copy(alpha = 0.36f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.StayCurrentPortrait,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier
                        .size(36.dp)
                        .graphicsLayer { rotationZ = phoneAngle }
                )
            }
            Text(
                text = stringResource(R.string.eq_rotate_studio_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.eq_rotate_studio_desc),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AuralisActionButton(
                    text = stringResource(R.string.action_cancel),
                    style = AuralisButtonStyle.GHOST,
                    pill = true,
                    modifier = Modifier.weight(1f),
                    onClick = onCancel
                )
                AuralisActionButton(
                    text = stringResource(R.string.eq_force_landscape_btn),
                    style = AuralisButtonStyle.PRIMARY,
                    pill = true,
                    leadingIcon = { Icon(Icons.Filled.ScreenRotation, null, modifier = Modifier.size(15.dp)) },
                    modifier = Modifier.weight(1.4f),
                    onClick = onForceLandscape
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AbCompareControl(
    activeSlot: Int,
    accent: Color,
    onSelectSlot: (Int) -> Unit,
    onCopyToOther: () -> Unit,
    showCopy: Boolean = true,
    copyIconSize: Dp = 28.dp
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { AuralisGlassTooltip(stringResource(R.string.eq_ab_tooltip)) },
            state = rememberTooltipState()
        ) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                listOf(0 to "A", 1 to "B").forEach { (slot, label) ->
                    val active = activeSlot == slot
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (active) accent.copy(alpha = 0.30f) else Color.Transparent)
                            .clickable { onSelectSlot(slot) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (active) Color.White else Color.White.copy(alpha = 0.56f)
                        )
                    }
                }
            }
        }
        if (showCopy) {
            StudioCircleIcon(
                icon = Icons.Filled.ContentCopy,
                description = stringResource(R.string.eq_ab_copy_desc),
                tint = Color.White.copy(alpha = 0.72f),
                size = copyIconSize,
                onClick = onCopyToOther
            )
        }
    }
}

@Composable
private fun StudioCompactActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(28.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.075f))
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White.copy(alpha = 0.88f),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioCircleIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit,
    size: Dp = 32.dp
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { AuralisGlassTooltip(description) },
        state = rememberTooltipState()
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.09f))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(size * 0.52f))
        }
    }
}

@Composable
private fun EqModeTogglePill(
    isParametricMode: Boolean,
    onSelectMode: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.07f))
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), CircleShape)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        listOf(
            false to stringResource(R.string.eq_mode_graphic_short),
            true to stringResource(R.string.eq_mode_parametric_short)
        ).forEach { (paramMode, label) ->
            val active = isParametricMode == paramMode
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelectMode(paramMode) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = Color.White.copy(alpha = if (active) 0.96f else 0.56f),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun EqPresetsRibbon(
    presetRowState: androidx.compose.foundation.lazy.LazyListState,
    customPresets: List<EqPreset>,
    curatedPresets: List<Pair<String, List<Float>>>,
    isParametricMode: Boolean,
    bandLevels: List<Float>,
    accent: Color,
    onApplyCustom: (EqPreset) -> Unit,
    onDeleteCustom: (Int) -> Unit,
    onApplyCurated: (String, List<Float>) -> Unit
) {
    LazyRow(
        state = presetRowState,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val fadeLeft = presetRowState.canScrollBackward
                val fadeRight = presetRowState.canScrollForward
                if (fadeLeft || fadeRight) {
                    val fadeFrac = (20.dp.toPx() / size.width.coerceAtLeast(1f)).coerceIn(0.02f, 0.16f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0f to (if (fadeLeft) Color.Transparent else Color.Black),
                                fadeFrac to Color.Black,
                                (1f - fadeFrac) to Color.Black,
                                1f to (if (fadeRight) Color.Transparent else Color.Black)
                            )
                        ),
                        blendMode = BlendMode.DstIn
                    )
                }
            },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(customPresets, key = { "custom_${it.id}" }) { preset ->
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f))
                    .border(0.6.dp, accent.copy(alpha = 0.36f), CircleShape)
                    .clickable { onApplyCustom(preset) }
                    .padding(start = 11.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    preset.name,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1
                )
                Icon(
                    Icons.Filled.Close,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.62f),
                    modifier = Modifier
                        .size(14.dp)
                        .clickable { onDeleteCustom(preset.id) }
                )
            }
        }
        items(curatedPresets, key = { "curated_${it.first}" }) { (name, vals) ->
            val isCurrent = !isParametricMode && bandLevels.indices.all { i -> abs(bandLevels[i] - vals[i]) < 0.05f }
            AuralisChip(
                label = name,
                selected = isCurrent,
                onClick = { onApplyCurated(name, vals) }
            )
        }
    }
}

@Composable
private fun StudioHeadroomCard(
    preampDb: Float,
    minPreampDb: Float,
    maxPreampDb: Float,
    netHeadroomDb: Float,
    isClippingRisk: Boolean,
    accent: Color,
    onPreampChange: (Float, Boolean) -> Unit,
    onAutoGain: () -> Unit
) {
    val pillBg = if (isClippingRisk) Color(0x38FF6B6B) else Color.White.copy(alpha = 0.08f)
    val pillBorder = if (isClippingRisk) Color(0xBBFF7B7B) else Color.White.copy(alpha = 0.14f)
    val pillTextColor = if (isClippingRisk) Color(0xFFFFB4B4) else Color.White.copy(alpha = 0.86f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.055f))
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                stringResource(R.string.eq_preamp_label),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.72f),
                maxLines = 1
            )
            Text(
                text = String.format(Locale.US, "%+.1f dB", preampDb),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1
            )
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(0.6.dp, pillBorder, CircleShape)
                    .clickable(onClick = onAutoGain)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Filled.AutoFixHigh, null, tint = pillTextColor, modifier = Modifier.size(11.dp))
                Text(
                    text = String.format(
                        Locale.US,
                        "%s %+.1f",
                        stringResource(if (isClippingRisk) R.string.eq_clip_auto_gain else R.string.eq_auto_gain_label),
                        netHeadroomDb
                    ),
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = pillTextColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        AuralisSlider(
            value = preampDb,
            onValueChange = { onPreampChange(it, false) },
            onValueChangeFinished = { onPreampChange(preampDb, true) },
            valueRange = minPreampDb..maxPreampDb,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun StudioOutputBalanceCompactCard(
    balanceDb: Float,
    monoMix: Boolean,
    accent: Color,
    deviceBound: Boolean,
    deviceName: String,
    onBalanceChange: (Float) -> Unit,
    onMonoMixChange: (Boolean) -> Unit,
    onToggleBind: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.eq_balance_label), style = MaterialTheme.typography.labelMedium, color = Color.White)
            Text(
                text = when {
                    balanceDb < -0.05f -> stringResource(R.string.eq_balance_left, -balanceDb)
                    balanceDb > 0.05f -> stringResource(R.string.eq_balance_right, balanceDb)
                    else -> stringResource(R.string.eq_balance_center)
                },
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = accent,
                modifier = Modifier.clickable { onBalanceChange(0f) }
            )
        }
        AuralisSlider(
            value = balanceDb,
            onValueChange = {
                val snapped = (it * 10f).roundToInt() / 10f
                onBalanceChange(if (abs(snapped) < 0.25f) 0f else snapped)
            },
            valueRange = -12f..12f
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(stringResource(R.string.eq_mono_mix_title), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f))
            AuralisSwitch(checked = monoMix, onCheckedChange = onMonoMixChange)
        }
        AuralisActionButton(
            text = if (deviceBound) "${stringResource(R.string.device_eq_unbind)} · $deviceName" else stringResource(R.string.device_eq_bind_current),
            style = if (deviceBound) AuralisButtonStyle.PRIMARY else AuralisButtonStyle.TONAL,
            height = 32.dp,
            pill = true,
            leadingIcon = { Icon(if (deviceBound) Icons.Filled.LinkOff else Icons.Filled.Link, null, modifier = Modifier.size(14.dp)) },
            modifier = Modifier.fillMaxWidth(),
            onClick = onToggleBind
        )
    }
}

/**
 * Studio Frequency Response Analyzer Canvas:
 * - Exact pixel-aligned dB scale ticks (via `dbToY(tick)`, never misaligned with grid lines!)
 * - Auto-dodging HUD (moves to bottom-left when selected node is high so it NEVER covers the curve!)
 * - Double-tap canvas in Parametric mode to add a new band right where you tapped (FabFilter Pro-Q style!)
 */
@Composable
private fun ProEqAnalyzerCanvas(
    curveSamples: FloatArray,
    selectedEnvelope: FloatArray?,
    preRtaBins: FloatArray,
    postRtaBins: FloatArray,
    rtaMode: String,
    onCycleRtaMode: () -> Unit,
    rtaTick: Int,
    graphMaxDb: Float,
    eqEnabled: Boolean,
    accent: Color,
    isParametricMode: Boolean,
    bandLevels: List<Float>,
    exactFilters: List<ParametricEqEngine.ParametricFilterBand>,
    selectedGraphicBand: Int,
    selectedParamBand: Int,
    isDragging: Boolean,
    selectedFilterSpec: ParametricEqEngine.ParametricFilterBand?,
    onSelectGraphicBand: (Int) -> Unit,
    onGraphicDrag: (Int, Float, Boolean) -> Unit,
    onSelectParamBand: (Int) -> Unit,
    onParamDrag: (Int, Float, Float, Boolean) -> Unit,
    onDoubleTapAddParam: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val gridFreqs = ParametricEqEngine.BAND_FREQS_HZ
    val gridLabels = ParametricEqEngine.BAND_LABELS
    val dbTicks = if (graphMaxDb > 18f) listOf(24f, 12f, 0f, -12f, -24f) else listOf(18f, 12f, 6f, 0f, -6f, -12f, -18f)
    var dragParamIdx by remember { mutableIntStateOf(-1) }
    var dragGraphicIdx by remember { mutableIntStateOf(-1) }

    val latestParamMode by rememberUpdatedState(isParametricMode)
    val latestExactFilters by rememberUpdatedState(exactFilters)
    val latestGraphMaxDb by rememberUpdatedState(graphMaxDb)
    val latestOnGraphicDrag by rememberUpdatedState(onGraphicDrag)
    val latestOnParamDrag by rememberUpdatedState(onParamDrag)
    val latestOnSelectGraphic by rememberUpdatedState(onSelectGraphicBand)
    val latestOnSelectParam by rememberUpdatedState(onSelectParamBand)
    val latestOnDoubleTapAdd by rememberUpdatedState(onDoubleTapAddParam)

    val topPad = 10.dp
    val bottomPad = 20.dp
    val startPad = 10.dp
    val endPad = 32.dp

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xB8090C13))
            .border(0.6.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
    ) {
        val narrowCanvas = maxWidth < 360.dp
        // Interactive Canvas area
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = startPad, end = endPad, top = topPad, bottom = bottomPad)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { offset ->
                            if (latestParamMode) {
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val maxD = latestGraphMaxDb
                                val freq = normXToFreq((offset.x / w).coerceIn(0f, 1f))
                                val gain = (maxD - (offset.y / h).coerceIn(0f, 1f) * (2f * maxD))
                                    .coerceIn(-15f, 15f)
                                    .let { (it * 2f).roundToInt() / 2f }
                                latestOnDoubleTapAdd(freq, gain)
                            }
                        },
                        onTap = { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val maxD = latestGraphMaxDb
                            val gain = (maxD - (offset.y / h).coerceIn(0f, 1f) * (2f * maxD))
                                .coerceIn(-15f, 15f)
                                .let { (it * 2f).roundToInt() / 2f }
                            if (latestParamMode) {
                                val list = latestExactFilters
                                if (list.isNotEmpty()) {
                                    var bestIdx = 0
                                    var bestDist = Float.MAX_VALUE
                                    list.forEachIndexed { idx, f ->
                                        val fx = freqToNormX(f.freqHz.toDouble()) * w
                                        val fy = ((maxD - f.gainDb) / (2f * maxD)).coerceIn(0f, 1f) * h
                                        val dx = fx - offset.x
                                        val dy = fy - offset.y
                                        val d = dx * dx + dy * dy
                                        if (d < bestDist) {
                                            bestDist = d
                                            bestIdx = idx
                                        }
                                    }
                                    latestOnSelectParam(bestIdx)
                                }
                            } else {
                                var bestIdx = 0
                                var bestDx = Float.MAX_VALUE
                                gridFreqs.forEachIndexed { idx, f ->
                                    val dx = abs(freqToNormX(f.toDouble()) * w - offset.x)
                                    if (dx < bestDx) {
                                        bestDx = dx
                                        bestIdx = idx
                                    }
                                }
                                latestOnSelectGraphic(bestIdx)
                                latestOnGraphicDrag(bestIdx, gain, true)
                            }
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { start ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val maxD = latestGraphMaxDb
                            if (latestParamMode) {
                                val list = latestExactFilters
                                var bestIdx = -1
                                var bestDist = Float.MAX_VALUE
                                list.forEachIndexed { idx, f ->
                                    val fx = freqToNormX(f.freqHz.toDouble()) * w
                                    val fy = ((maxD - f.gainDb) / (2f * maxD)).coerceIn(0f, 1f) * h
                                    val dx = fx - start.x
                                    val dy = fy - start.y
                                    val d = dx * dx + dy * dy
                                    if (d < bestDist) {
                                        bestDist = d
                                        bestIdx = idx
                                    }
                                }
                                dragParamIdx = bestIdx
                                if (bestIdx >= 0) latestOnSelectParam(bestIdx)
                            } else {
                                var bestIdx = 0
                                var bestDx = Float.MAX_VALUE
                                gridFreqs.forEachIndexed { idx, f ->
                                    val dx = abs(freqToNormX(f.toDouble()) * w - start.x)
                                    if (dx < bestDx) {
                                        bestDx = dx
                                        bestIdx = idx
                                    }
                                }
                                dragGraphicIdx = bestIdx
                                latestOnSelectGraphic(bestIdx)
                            }
                        },
                        onDragEnd = {
                            if (latestParamMode && dragParamIdx in latestExactFilters.indices) {
                                val f = latestExactFilters[dragParamIdx]
                                latestOnParamDrag(dragParamIdx, f.freqHz, f.gainDb, true)
                            } else if (!latestParamMode && dragGraphicIdx in gridFreqs.indices) {
                                latestOnGraphicDrag(dragGraphicIdx, bandLevels[dragGraphicIdx], true)
                            }
                            dragParamIdx = -1
                            dragGraphicIdx = -1
                        },
                        onDragCancel = {
                            dragParamIdx = -1
                            dragGraphicIdx = -1
                        }
                    ) { change, _ ->
                        change.consume()
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val maxD = latestGraphMaxDb
                        val gain = (maxD - (change.position.y / h).coerceIn(0f, 1f) * (2f * maxD))
                            .coerceIn(-15f, 15f)
                            .let { (it * 2f).roundToInt() / 2f }
                        if (latestParamMode) {
                            val idx = dragParamIdx
                            if (idx in latestExactFilters.indices) {
                                val newFreq = normXToFreq((change.position.x / w).coerceIn(0f, 1f))
                                latestOnParamDrag(idx, newFreq, gain, false)
                            }
                        } else {
                            var bestIdx = 0
                            var bestDx = Float.MAX_VALUE
                            gridFreqs.forEachIndexed { idx, f ->
                                val dx = abs(freqToNormX(f.toDouble()) * w - change.position.x)
                                if (dx < bestDx) {
                                    bestDx = dx
                                    bestIdx = idx
                                }
                            }
                            dragGraphicIdx = bestIdx
                            latestOnGraphicDrag(bestIdx, gain, false)
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val _tick = rtaTick
                val w = size.width
                val h = size.height
                val midY = h / 2f
                fun dbToY(dbVal: Float): Float =
                    (h * (1f - ((dbVal + graphMaxDb) / (2f * graphMaxDb)).coerceIn(0f, 1f)))

                for (f in gridFreqs) {
                    val x = freqToNormX(f.toDouble()) * w
                    drawLine(
                        color = Color.White.copy(alpha = 0.065f),
                        start = Offset(x, 0f),
                        end = Offset(x, h),
                        strokeWidth = 0.7.dp.toPx()
                    )
                }
                for (tick in dbTicks) {
                    val y = dbToY(tick)
                    val isZero = tick == 0f
                    drawLine(
                        color = Color.White.copy(alpha = if (isZero) 0.22f else 0.065f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = (if (isZero) 1.dp else 0.7.dp).toPx()
                    )
                }

                // Studio Real-time FFT RTA Backdrop (20Hz..20kHz frequency-locked Pre / Post Dual-Trace)
                val showPreTrace = rtaMode == "dual" || rtaMode == "pre"
                val showPostTrace = rtaMode == "dual" || rtaMode == "post"

                fun drawRtaTrace(
                    binsArr: FloatArray,
                    strokeColor: Color,
                    strokeWidthPx: Float,
                    fillTopColor: Color?
                ) {
                    var hasEnergy = false
                    for (v in binsArr) if (v > 0.008f) { hasEnergy = true; break }
                    if (!hasEnergy) return
                    val linePath = Path()
                    val fillPath = if (fillTopColor != null) Path() else null
                    val n = binsArr.size
                    for (i in 0 until n) {
                        val x = i.toFloat() / (n - 1) * w
                        val y = h - (binsArr[i].coerceIn(0f, 1f) * h * 0.80f)
                        if (i == 0) {
                            linePath.moveTo(x, y)
                            fillPath?.moveTo(x, h)
                            fillPath?.lineTo(x, y)
                        } else {
                            linePath.lineTo(x, y)
                            fillPath?.lineTo(x, y)
                        }
                    }
                    if (fillPath != null && fillTopColor != null) {
                        fillPath.lineTo(w, h)
                        fillPath.close()
                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(listOf(fillTopColor, Color.Transparent))
                        )
                    }
                    drawPath(
                        path = linePath,
                        color = strokeColor,
                        style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // 1) Pre-EQ Raw Source Ghost Trace (neutral translucent hairline in Dual mode, subtle fill in Pre-only mode)
                if (showPreTrace) {
                    drawRtaTrace(
                        binsArr = preRtaBins,
                        strokeColor = if (rtaMode == "dual") Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.36f),
                        strokeWidthPx = (if (rtaMode == "dual") 0.95.dp else 1.2.dp).toPx(),
                        fillTopColor = if (rtaMode == "pre") Color.White.copy(alpha = 0.11f) else null
                    )
                }
                // 2) Post-EQ Real Output Trace (reacts live to Biquad boosts/cuts, Q, Shelf Ends, Preamp, A/B & Soft Limiter!)
                if (showPostTrace) {
                    drawRtaTrace(
                        binsArr = postRtaBins,
                        strokeColor = accent.copy(alpha = if (eqEnabled) 0.56f else 0.32f),
                        strokeWidthPx = 1.35.dp.toPx(),
                        fillTopColor = accent.copy(alpha = if (eqEnabled) 0.20f else 0.10f)
                    )
                }

                // Selected Band Solo Envelope
                if (selectedEnvelope != null && selectedEnvelope.size >= 2 && eqEnabled) {
                    val envPath = Path()
                    val n = selectedEnvelope.lastIndex
                    envPath.moveTo(0f, midY)
                    for (s in 0..n) {
                        val x = s.toFloat() / n * w
                        val y = dbToY(selectedEnvelope[s])
                        envPath.lineTo(x, y)
                    }
                    envPath.lineTo(w, midY)
                    envPath.close()
                    drawPath(path = envPath, color = accent.copy(alpha = 0.16f))
                }

                // Single Authoritative 128-Point Real Biquad Response Curve
                if (curveSamples.size >= 2) {
                    val linePath = Path()
                    val fillPath = Path()
                    val n = curveSamples.lastIndex
                    for (s in 0..n) {
                        val x = s.toFloat() / n * w
                        val y = dbToY(curveSamples[s])
                        if (s == 0) {
                            linePath.moveTo(x, y)
                            fillPath.moveTo(x, midY)
                            fillPath.lineTo(x, y)
                        } else {
                            linePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    fillPath.lineTo(w, midY)
                    fillPath.close()
                    drawPath(path = fillPath, color = accent.copy(alpha = if (eqEnabled) 0.16f else 0.06f))
                    if (eqEnabled) {
                        drawPath(
                            path = linePath,
                            color = accent.copy(alpha = 0.28f),
                            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                    drawPath(
                        path = linePath,
                        color = if (eqEnabled) Color.White.copy(alpha = 0.96f) else Color.White.copy(alpha = 0.40f),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // Interactive Nodes
                if (isParametricMode) {
                    exactFilters.forEachIndexed { idx, f ->
                        val nx = freqToNormX(f.freqHz.toDouble()) * w
                        val ny = dbToY(f.gainDb)
                        val selected = idx == selectedParamBand
                        val nodeColor = when (f.type.uppercase()) {
                            "LS", "LSC" -> Color(0xFFFFC168)
                            "HS", "HSC" -> Color(0xFF7BE0FF)
                            else -> accent
                        }
                        if (selected) {
                            drawCircle(color = nodeColor.copy(alpha = 0.30f), radius = 11.dp.toPx(), center = Offset(nx, ny))
                        }
                        drawCircle(
                            color = if (eqEnabled) nodeColor else nodeColor.copy(alpha = 0.45f),
                            radius = (if (selected) 5.5.dp else 4.2.dp).toPx(),
                            center = Offset(nx, ny)
                        )
                        drawCircle(
                            color = Color.White,
                            radius = (if (selected) 2.2.dp else 1.5.dp).toPx(),
                            center = Offset(nx, ny)
                        )
                    }
                } else {
                    gridFreqs.forEachIndexed { idx, freq ->
                        val nx = freqToNormX(freq.toDouble()) * w
                        val gain = bandLevels.getOrElse(idx) { 0f }
                        val ny = dbToY(gain)
                        val selected = idx == selectedGraphicBand
                        if (selected) {
                            drawCircle(color = accent.copy(alpha = 0.32f), radius = 9.5.dp.toPx(), center = Offset(nx, ny))
                        }
                        drawCircle(
                            color = if (eqEnabled) accent else accent.copy(alpha = 0.45f),
                            radius = (if (selected) 4.6.dp else 3.2.dp).toPx(),
                            center = Offset(nx, ny)
                        )
                        if (selected) {
                            drawCircle(color = Color.White, radius = 2.dp.toPx(), center = Offset(nx, ny))
                        }
                    }
                }
            }
        }

        // Exact Pixel-Aligned Right dB Scale Ticks (placed at true dbToY(tick)!)
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(endPad)
                .padding(top = topPad, bottom = bottomPad, end = 5.dp)
        ) {
            val axisH = maxHeight
            dbTicks.forEach { tick ->
                val fracY = (1f - ((tick + graphMaxDb) / (2f * graphMaxDb)).coerceIn(0f, 1f))
                val yDp = (axisH * fracY - 6.dp).coerceIn(0.dp, (axisH - 12.dp).coerceAtLeast(0.dp))
                Text(
                    text = if (tick > 0f) "+${tick.toInt()}" else "${tick.toInt()}",
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color.White.copy(alpha = if (tick == 0f) 0.76f else 0.42f),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(y = yDp)
                )
            }
        }

        // Bottom Logarithmic Frequency Axis Labels
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(bottomPad)
                .padding(start = startPad, end = endPad)
        ) {
            val axisWidth = maxWidth
            gridFreqs.forEachIndexed { idx, f ->
                val frac = freqToNormX(f.toDouble())
                val xDp = (axisWidth * frac - 12.dp).coerceIn(0.dp, (axisWidth - 24.dp).coerceAtLeast(0.dp))
                Text(
                    text = gridLabels[idx],
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color.White.copy(alpha = if (!isParametricMode && idx == selectedGraphicBand) 0.92f else 0.42f),
                    fontWeight = if (!isParametricMode && idx == selectedGraphicBand) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .offset(x = xDp, y = 2.dp)
                        .width(24.dp)
                )
            }
        }

        // Compact Studio RTA Mode Selector Pill (auto-dodges to BottomEnd when low-end curve rises above +7 dB!)
        val lowEndHigh = remember(curveSamples) {
            val end = (curveSamples.size / 4).coerceAtLeast(1)
            var high = false
            for (i in 0 until end) {
                if (curveSamples[i] > 7f) { high = true; break }
            }
            high
        }
        Row(
            modifier = Modifier
                .align(if (lowEndHigh) Alignment.BottomEnd else Alignment.TopStart)
                .padding(
                    start = if (lowEndHigh) 0.dp else 10.dp,
                    top = if (lowEndHigh) 0.dp else 6.dp,
                    end = if (lowEndHigh) endPad + 6.dp else 0.dp,
                    bottom = if (lowEndHigh) 24.dp else 0.dp
                )
                .clip(CircleShape)
                .background(Color(0xC0111622))
                .border(0.5.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                .clickable(onClick = onCycleRtaMode)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (rtaMode == "dual" || rtaMode == "pre") {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.45f))
                )
            }
            if (rtaMode == "dual" || rtaMode == "post") {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.90f))
                )
            }
            val rtaLabel = when (rtaMode) {
                "dual" -> "Pre+Post"
                "post" -> "Post"
                "pre" -> "Pre"
                else -> "RTA Off"
            }
            Text(
                text = rtaLabel,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = if (rtaMode == "off") Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.80f),
                maxLines = 1
            )
        }

        // Auto-Dodging Floating Telemetry HUD (zero collision with RTA pill on narrow phones!)
        if (selectedFilterSpec != null) {
            val highGainRegion = selectedFilterSpec.gainDb > 3.5f || curveSamples.any { it > 9.5f }
            val placeBottom = if (narrowCanvas) !lowEndHigh else highGainRegion
            val hudText = String.format(
                Locale.US,
                "%s · %s · %+.1f dB · Q %.2f",
                selectedFilterSpec.type,
                formatFreqLabel(selectedFilterSpec.freqHz),
                selectedFilterSpec.gainDb,
                selectedFilterSpec.q
            )
            Box(
                modifier = Modifier
                    .align(if (placeBottom) Alignment.BottomStart else Alignment.TopEnd)
                    .padding(
                        start = if (placeBottom) 10.dp else 0.dp,
                        end = if (placeBottom) 0.dp else endPad + 6.dp,
                        bottom = if (placeBottom) 24.dp else 0.dp,
                        top = if (placeBottom) 0.dp else 6.dp
                    )
                    .clip(CircleShape)
                    .background(Color(0xD8111622))
                    .border(
                        0.5.dp,
                        if (isDragging) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f),
                        CircleShape
                    )
                    .padding(horizontal = if (narrowCanvas) 8.dp else 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = hudText,
                    fontSize = if (narrowCanvas) 9.sp else 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDragging) Color.White else Color.White.copy(alpha = 0.84f),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun VerticalFaderBank(
    bandLabels: List<String>,
    bandLevels: List<Float>,
    selectedBand: Int,
    minDb: Float,
    maxDb: Float,
    accent: Color,
    enabled: Boolean,
    height: Dp = 132.dp,
    onSelectBand: (Int) -> Unit,
    onBandChange: (Int, Float, Boolean) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .border(0.5.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(16.dp))
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        bandLabels.indices.forEach { idx ->
            val gain = bandLevels.getOrElse(idx) { 0f }
            val selected = idx == selectedBand
            val latestOnChange by rememberUpdatedState(onBandChange)
            val latestOnSelect by rememberUpdatedState(onSelectBand)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) Color.White.copy(alpha = 0.06f) else Color.Transparent)
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = when {
                        gain > 0.05f -> String.format(Locale.US, "+%.0f", gain)
                        gain < -0.05f -> String.format(Locale.US, "%.0f", gain)
                        else -> "0"
                    },
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (selected || abs(gain) > 0.05f) FontWeight.Bold else FontWeight.Normal,
                    color = when {
                        !enabled -> Color.White.copy(alpha = 0.36f)
                        gain > 0.05f -> accent
                        gain < -0.05f -> Color(0xFFFF8F8F)
                        else -> Color.White.copy(alpha = 0.50f)
                    },
                    maxLines = 1
                )

                Spacer(Modifier.height(2.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(idx) {
                            detectTapGestures(
                                onDoubleTap = {
                                    latestOnChange(idx, 0f, true)
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                },
                                onTap = { offset ->
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val raw = maxDb - (offset.y / h).coerceIn(0f, 1f) * (maxDb - minDb)
                                    val snapped = (raw * 2f).roundToInt() / 2f
                                    latestOnSelect(idx)
                                    latestOnChange(idx, if (abs(snapped) < 0.3f) 0f else snapped, true)
                                }
                            )
                        }
                        .pointerInput(idx) {
                            var lastVal = gain
                            detectVerticalDragGestures(
                                onDragStart = { start ->
                                    latestOnSelect(idx)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val raw = maxDb - (start.y / h).coerceIn(0f, 1f) * (maxDb - minDb)
                                    lastVal = (raw * 2f).roundToInt() / 2f
                                    latestOnChange(idx, lastVal, false)
                                },
                                onDragEnd = { latestOnChange(idx, lastVal, true) },
                                onDragCancel = { latestOnChange(idx, lastVal, true) }
                            ) { change, _ ->
                                change.consume()
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val raw = maxDb - (change.position.y / h).coerceIn(0f, 1f) * (maxDb - minDb)
                                val snapped = (raw * 2f).roundToInt() / 2f
                                val finalVal = if (abs(snapped) < 0.3f) 0f else snapped
                                if (finalVal != lastVal) {
                                    if (finalVal == 0f) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    lastVal = finalVal
                                    latestOnChange(idx, finalVal, false)
                                }
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val padY = 5.dp.toPx()
                        val trackTop = padY
                        val trackBottom = (size.height - padY).coerceAtLeast(trackTop + 1f)
                        val trackH = trackBottom - trackTop
                        val midY = trackTop + trackH * 0.5f
                        val norm = ((gain - minDb) / (maxDb - minDb)).coerceIn(0f, 1f)
                        val thumbY = trackBottom - norm * trackH

                        drawLine(
                            color = Color.White.copy(alpha = 0.24f),
                            start = Offset(cx - 5.dp.toPx(), midY),
                            end = Offset(cx + 5.dp.toPx(), midY),
                            strokeWidth = 0.8.dp.toPx()
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.14f),
                            start = Offset(cx, trackTop),
                            end = Offset(cx, trackBottom),
                            strokeWidth = 2.6.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        val barColor = when {
                            !enabled -> Color.White.copy(alpha = 0.25f)
                            gain >= 0f -> accent
                            else -> Color(0xFFFF8A8A)
                        }
                        if (abs(thumbY - midY) > 1f) {
                            drawLine(
                                color = barColor,
                                start = Offset(cx, midY),
                                end = Offset(cx, thumbY),
                                strokeWidth = 3.2.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                        val thumbW = (if (selected) 14.dp else 11.dp).toPx()
                        val thumbH = (if (selected) 5.5.dp else 4.5.dp).toPx()
                        drawRoundRect(
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.86f),
                            topLeft = Offset(cx - thumbW / 2f, thumbY - thumbH / 2f),
                            size = Size(thumbW, thumbH),
                            cornerRadius = CornerRadius(thumbH / 2f, thumbH / 2f)
                        )
                    }
                }

                Spacer(Modifier.height(2.dp))

                Text(
                    text = bandLabels[idx],
                    fontSize = 8.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = Color.White.copy(alpha = if (selected) 0.92f else 0.50f),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ParametricBandRibbonCard(
    filters: List<ParametricEqEngine.ParametricFilterBand>,
    selectedIndex: Int,
    accent: Color,
    onSelectBand: (Int) -> Unit,
    onAddBand: () -> Unit,
    onRemoveBand: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .border(0.5.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            filters.forEachIndexed { idx, band ->
                val sel = idx == selectedIndex
                val chipColor = when (band.type.uppercase()) {
                    "LS", "LSC" -> Color(0xFFFFC168)
                    "HS", "HSC" -> Color(0xFF7BE0FF)
                    else -> accent
                }
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (sel) chipColor.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.07f))
                        .border(0.7.dp, if (sel) chipColor.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.12f), CircleShape)
                        .clickable { onSelectBand(idx) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("${idx + 1}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = chipColor)
                    Text(
                        text = formatFreqShort(band.freqHz),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color.White.copy(alpha = if (sel) 0.96f else 0.72f),
                        maxLines = 1
                    )
                }
            }
        }
        if (filters.size < 16) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.20f))
                    .border(0.6.dp, accent.copy(alpha = 0.48f), CircleShape)
                    .clickable(onClick = onAddBand),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.eq_add_band), tint = Color.White, modifier = Modifier.size(15.dp))
            }
        }
        if (filters.size > 1) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable { onRemoveBand(selectedIndex) },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = stringResource(R.string.eq_remove_band), tint = Color(0xFFFF9090), modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun ParametricBandInspectorControls(
    filters: List<ParametricEqEngine.ParametricFilterBand>,
    selectedIndex: Int,
    accent: Color,
    onUpdateBand: (Int, ParametricEqEngine.ParametricFilterBand, Boolean) -> Unit,
    compact: Boolean = false
) {
    val active = filters.getOrNull(selectedIndex) ?: return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .border(0.5.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(14.dp))
            .padding(horizontal = if (compact) 9.dp else 11.dp, vertical = if (compact) 7.dp else 9.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            listOf(
                "PK" to (if (compact) "PK" else stringResource(R.string.eq_filter_peak)),
                "LS" to (if (compact) "LS" else stringResource(R.string.eq_filter_low_shelf)),
                "HS" to (if (compact) "HS" else stringResource(R.string.eq_filter_high_shelf))
            ).forEach { (code, label) ->
                val activeType = when (active.type.uppercase()) {
                    "LS", "LSC" -> "LS"
                    "HS", "HSC" -> "HS"
                    else -> "PK"
                }
                val sel = activeType == code
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (sel) accent.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.06f))
                        .border(0.6.dp, if (sel) accent.copy(alpha = 0.56f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(10.dp))
                        .clickable { onUpdateBand(selectedIndex, active.copy(type = code), true) }
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 10.5.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = Color.White.copy(alpha = if (sel) 0.96f else 0.64f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        StudioParamRow(
            label = stringResource(R.string.eq_param_freq),
            valueText = formatFreqLabel(active.freqHz),
            accent = accent,
            value = freqToNormX(active.freqHz.toDouble()),
            valueRange = 0f..1f,
            onValueChange = { norm -> onUpdateBand(selectedIndex, active.copy(freqHz = normXToFreq(norm)), false) },
            onValueChangeFinished = { onUpdateBand(selectedIndex, active, true) }
        )
        StudioParamRow(
            label = stringResource(R.string.eq_param_gain),
            valueText = String.format(Locale.US, "%+.1f dB", active.gainDb),
            accent = accent,
            value = active.gainDb,
            valueRange = -15f..15f,
            onValueChange = { g ->
                val snapped = (g * 2f).roundToInt() / 2f
                onUpdateBand(selectedIndex, active.copy(gainDb = if (abs(snapped) < 0.25f) 0f else snapped), false)
            },
            onValueChangeFinished = { onUpdateBand(selectedIndex, active, true) }
        )
        StudioParamRow(
            label = stringResource(R.string.eq_param_q),
            valueText = String.format(Locale.US, "%.2f", active.q),
            accent = accent,
            value = qToNorm(active.q),
            valueRange = 0f..1f,
            onValueChange = { norm -> onUpdateBand(selectedIndex, active.copy(q = normToQ(norm)), false) },
            onValueChangeFinished = { onUpdateBand(selectedIndex, active, true) }
        )
    }
}

@Composable
private fun StudioParamRow(
    label: String,
    valueText: String,
    accent: Color,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.68f),
            modifier = Modifier.width(34.dp),
            maxLines = 1
        )
        AuralisSlider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = valueText,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = accent,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.width(58.dp)
        )
    }
}

@Composable
private fun CrossfeedConsoleTab(
    crossfeedEnabled: Boolean,
    crossfeedPreset: CrossfeedPreset,
    crossfeedAngleDeg: Float,
    accent: Color,
    canvasHeight: Dp = 152.dp,
    onPresetChange: (CrossfeedPreset) -> Unit,
    onAngleChange: (Float, Boolean) -> Unit,
    onReset: () -> Unit
) {
    val stageOutline = MaterialTheme.colorScheme.onSurfaceVariant
    val stageSpeakerBody = Color.White.copy(alpha = 0.90f)
    val stageHeadFill = Color(0xFF1A202E)
    val visualAngle = when (crossfeedPreset) {
        CrossfeedPreset.SPEAKER -> crossfeedAngleDeg
        CrossfeedPreset.BS2B -> 60f
        CrossfeedPreset.CHU_MOY -> 68f
        CrossfeedPreset.JAN_MEIER -> 48f
    }

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xB8090C13))
                .border(0.6.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.crossfeed_section_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Color.White)
                    Text(stringResource(R.string.crossfeed_section_desc), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.58f))
                }
                StudioCircleIcon(
                    icon = Icons.Filled.Refresh,
                    description = stringResource(R.string.action_reset),
                    tint = Color.White.copy(alpha = 0.78f),
                    size = 30.dp,
                    onClick = onReset
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(canvasHeight)
                    .alpha(if (crossfeedEnabled) 1f else 0.42f)
            ) {
                val cx = size.width / 2f
                val cy = size.height * 0.68f
                val radius = minOf(size.width * 0.34f, size.height * 0.56f)
                val halfRad = Math.toRadians(visualAngle / 2.0)

                drawArc(
                    color = Color.White.copy(alpha = 0.18f),
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(cx - radius, cy - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 7f)))
                )

                val azimuths = floatArrayOf(-halfRad.toFloat(), halfRad.toFloat())
                val speakerPositions = azimuths.map { az -> Offset(cx + radius * sin(az), cy - radius * cos(az)) }
                speakerPositions.forEach { p ->
                    drawLine(
                        color = accent.copy(alpha = if (crossfeedEnabled) 0.56f else 0.24f),
                        start = p,
                        end = Offset(cx, cy),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))
                    )
                }

                val wedgeR = radius * 0.42f
                drawArc(
                    color = accent.copy(alpha = 0.90f),
                    startAngle = -90f - visualAngle / 2f,
                    sweepAngle = visualAngle,
                    useCenter = false,
                    topLeft = Offset(cx - wedgeR, cy - wedgeR),
                    size = Size(wedgeR * 2f, wedgeR * 2f),
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                )

                val headR = radius * 0.17f
                drawCircle(color = stageHeadFill, radius = headR, center = Offset(cx, cy))
                drawCircle(color = Color.White.copy(alpha = 0.62f), radius = headR, center = Offset(cx, cy), style = Stroke(width = 1.4.dp.toPx()))
                intArrayOf(-1, 1).forEach { side ->
                    drawCircle(color = Color.White.copy(alpha = 0.62f), radius = headR * 0.28f, center = Offset(cx + side * headR, cy), style = Stroke(width = 1.4.dp.toPx()))
                }
                val nose = Path().apply {
                    moveTo(cx - headR * 0.26f, cy - headR * 0.90f)
                    lineTo(cx + headR * 0.26f, cy - headR * 0.90f)
                    lineTo(cx, cy - headR * 1.38f)
                    close()
                }
                drawPath(nose, color = Color.White.copy(alpha = 0.72f))

                speakerPositions.forEachIndexed { idx, p ->
                    val facingDeg = Math.toDegrees(azimuths[idx].toDouble()).toFloat()
                    val w = radius * 0.22f
                    val h = radius * 0.30f
                    withTransform({ rotate(degrees = facingDeg, pivot = p) }) {
                        drawRoundRect(color = stageSpeakerBody, topLeft = Offset(p.x - w / 2f, p.y - h), size = Size(w, h), cornerRadius = CornerRadius(w * 0.22f, w * 0.22f))
                        drawCircle(color = if (crossfeedEnabled) accent else stageOutline, radius = w * 0.26f, center = Offset(p.x, p.y - h * 0.30f))
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CrossfeedPreset.entries.forEach { presetItem ->
                    AuralisChip(
                        label = stringResource(presetItem.labelRes),
                        selected = crossfeedPreset == presetItem,
                        onClick = { onPresetChange(presetItem) }
                    )
                }
            }

            if (crossfeedPreset == CrossfeedPreset.SPEAKER) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.crossfeed_speaker_angle_label), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.weight(1f))
                    Text("${crossfeedAngleDeg.roundToInt()}°", style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = accent, textAlign = TextAlign.End, modifier = Modifier.width(52.dp))
                }
                AuralisSlider(
                    value = crossfeedAngleDeg,
                    onValueChange = { onAngleChange(it, false) },
                    onValueChangeFinished = { onAngleChange(crossfeedAngleDeg, true) },
                    enabled = crossfeedEnabled,
                    valueRange = 30f..180f,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.crossfeed_narrow_hint), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.50f), modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.crossfeed_wide_hint), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.50f))
                }
            } else {
                Text(
                    text = String.format(Locale.US, "%.0f Hz LPF · %.1f dB feed · %.0f µs ITD", crossfeedPreset.cutoffHz, crossfeedPreset.feedDb, crossfeedPreset.delayUs),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = accent,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
