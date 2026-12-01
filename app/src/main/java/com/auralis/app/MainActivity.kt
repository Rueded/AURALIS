package com.auralis.app

import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.audiofx.Equalizer
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.auralis.app.ui.theme.AuralisTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider

/**
 * 专门用来传递 Activity 引用的 CompositionLocal。
 * 之所以不能直接用 LocalContext.current as MainActivity，是因为 LocalizedContent
 * 会把 LocalContext 替换成 createConfigurationContext 生成的普通 ContextImpl，
 * 那个 Context 跟 MainActivity 没有继承关系，强转会崩溃（ClassCastException）。
 * LocalActivity 在 LocalizedContent 外层提供，不会被语言切换影响。
 */
val LocalActivity = staticCompositionLocalOf<MainActivity> {
    error("LocalActivity 没有被提供，请确认调用栈在 CompositionLocalProvider(LocalActivity provides ...) 内部")
}
@androidx.media3.common.util.UnstableApi
class MainActivity : ComponentActivity() {
    val audioPermissionGranted = mutableStateOf(false)

    // 之前的做法（只在 Compose 树里用 CompositionLocalProvider 包一层 LocalContext）
    // 对普通 Text/Button 有效，但 AlertDialog/Dialog 这些另开 Window 的控件拿 Context
    // 有些路径不走 LocalContext.current，导致弹窗一直显示系统默认语言。
    // 这里在 attachBaseContext 阶段就把 Context 换成正确语言的版本，
    // 这样整个 Activity（包括它开出来的所有 Window）从创建的那一刻起就是对的语言，
    // 不存在“某些控件绕过了包装”的问题。
    override fun attachBaseContext(newBase: Context) {
        val lang = LocalizationManager.readSavedLanguage(newBase)
        super.attachBaseContext(LocalizationManager.wrapContext(newBase, lang))
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        audioPermissionGranted.value = hasPermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 游戏式沉浸状态栏：默认隐藏，需要时从顶部下滑临时唤出（不占布局空间）
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false
        insetsController.hide(WindowInsetsCompat.Type.statusBars())
        insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        audioPermissionGranted.value = hasPermission()

        // 多语言：App 一启动就把上次选的语言读出来
        LocalizationManager.init(this)

        // 关键：如果是从通知点击或外部文件管理器「打开方式」进来的，要能识别到
        val shouldOpenPlayer = mutableStateOf(false)
        if (intent?.action == "OPEN_PLAYER" || intent?.action == "OPEN_PLAYER_FULLSCREEN") {
            shouldOpenPlayer.value = true
        } else if (intent?.action == Intent.ACTION_VIEW && intent.data != null) {
            PlayerStateHolder.requestOpenUri(intent.data)
        }

        setContent {
            CompositionLocalProvider(LocalActivity provides this) {
                LocalizedContent {
                    AuralisTheme {
                        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            MusicAppScreen(shouldOpenPlayer = shouldOpenPlayer)
                            // 应用内更新：启动自动检查 + 更新弹窗 + 提示 Toast
                            UpdateHost()
                        }
                    }
                }
            }
        }
    }

    fun requestRuntimePermissions() {
        val permissions = mutableListOf(audioReadPermission())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissions.add(Manifest.permission.RECORD_AUDIO)
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun audioReadPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    private fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, audioReadPermission()) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            // 从后台切回来、或分屏/多任务切换后，系统可能会重新显示状态栏，这里保证它还是收起的
            WindowCompat.getInsetsController(window, window.decorView)
                .hide(WindowInsetsCompat.Type.statusBars())
        }
    }

    override fun onResume() {
        super.onResume()
        audioPermissionGranted.value = hasPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == "OPEN_PLAYER" || intent.action == "OPEN_PLAYER_FULLSCREEN") {
            // Notify Compose via the global flag in PlayerStateHolder
            PlayerStateHolder.requestOpenPlayer()
        } else if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            PlayerStateHolder.requestOpenUri(intent.data)
        }
    }
}

// ==========================================
// 均衡器对话框
// ==========================================
@androidx.media3.common.util.UnstableApi
@Composable
fun EqDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.getDatabase(context) }
    val customPresets by db.eqPresetDao().getAllPresets().collectAsState(initial = emptyList())

    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }
    val isBitPerfect = prefs.getBoolean("enable_bit_perfect", false)
    val isOffload = prefs.getBoolean("enable_offload", false)

    val glassFill = rememberGlassSurfaceStyle(strong = true).fill

    if (isBitPerfect || isOffload) {
        AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(24.dp),
            containerColor = glassFill,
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
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_understood)) }
            }
        )
        return
    }

    var eqErrorMessage by remember { mutableStateOf<String?>(null) }
    val eq = remember {
        try {
            if (PlaybackService.audioSessionId != 0) {
                Equalizer(0, PlaybackService.audioSessionId).also { it.enabled = true }
            } else {
                eqErrorMessage = context.getString(R.string.audio_session_not_ready)
                null
            }
        } catch (e: Exception) {
            eqErrorMessage = context.getString(R.string.equalizer_request_rejected, e.message)
            null
        }
    }

    if (eq == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(24.dp),
            containerColor = glassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.equalizer_unavailable_title)) },
            text = { Text(eqErrorMessage ?: stringResource(R.string.unknown_error)) },
            confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致
 TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
        )
        return
    }

    val numBands = eq.numberOfBands.toInt()
    val bandRange = eq.bandLevelRange
    val minLevel = bandRange[0].toFloat()
    val maxLevel = bandRange[1].toFloat()
    val bandLevels = remember { mutableStateListOf<Int>().apply { repeat(numBands) { i -> add(eq.getBandLevel(i.toShort()).toInt()) } } }
    val numPresets = eq.numberOfPresets.toInt()
    val presetNames = remember { (0 until numPresets).map { eq.getPresetName(it.toShort()) } }
    val eqPrefs = remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }
    fun persistEqState(enabled: Boolean = true) {
        eqPrefs.edit()
            .putBoolean("eq_enabled", enabled)
            .putString("eq_bands", bandLevels.joinToString(","))
            .apply()
    }

    var showSaveNameDialog by remember { mutableStateOf(false) }
    var saveNameText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = glassFill,
        tonalElevation = 0.dp,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.audiophile_equalizer_title), fontWeight = FontWeight.Bold)
                IconButton(onClick = { showSaveNameDialog = true }) {
                    Icon(Icons.Default.Save, stringResource(R.string.action_save_preset), tint = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            // 给这个对话框的窗口加上"背后模糊"的毛玻璃效果——安卓12以下自动跳过，
            // 不影响对话框本身的显示，只是没有模糊这一层
            ApplyDialogBlur()
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                // 自定义预设区域
                if (customPresets.isNotEmpty()) {
                    Text(stringResource(R.string.my_presets_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(customPresets) { preset ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    val levels = preset.bandLevels.split(",").map { it.toShort() }
                                    levels.forEachIndexed { idx, level ->
                                        if (idx < numBands) {
                                            eq.setBandLevel(idx.toShort(), level)
                                            bandLevels[idx] = level.toInt()
                                        }
                                    }
                                    eq.enabled = true
                                    persistEqState(true)
                                },
                                label = { Text(preset.name, fontSize = 11.sp) },
                                trailingIcon = {
                                    Icon(
                                        Icons.Default.Close,
                                        null,
                                        modifier = Modifier.size(14.dp).clickable {
                                            scope.launch { db.eqPresetDao().deletePreset(preset.id) }
                                        }
                                    )
                                }
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                if (presetNames.isNotEmpty()) {
                    Text(stringResource(R.string.system_presets_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                val fadePx = 22.dp.toPx()
                                drawRect(
                                    brush = Brush.horizontalGradient(
                                        colorStops = arrayOf(
                                            0f to Color.Transparent,
                                            (fadePx / size.width.coerceAtLeast(1f)).coerceIn(0f, 0.25f) to Color.Black,
                                            (1f - fadePx / size.width.coerceAtLeast(1f)).coerceIn(0.75f, 1f) to Color.Black,
                                            1f to Color.Transparent
                                        )
                                    ),
                                    blendMode = BlendMode.DstIn
                                )
                            },
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(presetNames) { idx, name ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    eq.usePreset(idx.toShort())
                                    repeat(numBands) { i -> bandLevels[i] = eq.getBandLevel(i.toShort()).toInt() }
                                    eq.enabled = true
                                    persistEqState(true)
                                },
                                label = { Text(name, fontSize = 11.sp, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // 频响曲线实时预览（磨砂底卡 + 0dB 基准线 + 平滑三次贝塞尔曲线）
                if (bandLevels.isNotEmpty() && maxLevel > minLevel) {
                    val curvePrimary = MaterialTheme.colorScheme.primary
                    val baselineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(78.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val midY = size.height / 2f
                            drawLine(
                                color = baselineColor,
                                start = Offset(0f, midY),
                                end = Offset(size.width, midY),
                                strokeWidth = 1.dp.toPx()
                            )
                            val count = bandLevels.size
                            val points = bandLevels.mapIndexed { idx, lvl ->
                                val x = if (count <= 1) size.width / 2f else idx.toFloat() / (count - 1) * size.width
                                val norm = ((lvl - minLevel) / (maxLevel - minLevel)).coerceIn(0f, 1f)
                                val y = size.height * (1f - norm)
                                Offset(x, y)
                            }
                            if (points.size >= 2) {
                                val linePath = Path().apply {
                                    moveTo(points.first().x, points.first().y)
                                    for (i in 0 until points.lastIndex) {
                                        val p0 = points[i]
                                        val p1 = points[i + 1]
                                        val cx = (p0.x + p1.x) / 2f
                                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                                    }
                                }
                                val fillPath = Path().apply {
                                    addPath(linePath)
                                    lineTo(points.last().x, size.height)
                                    lineTo(points.first().x, size.height)
                                    close()
                                }
                                drawPath(
                                    path = fillPath,
                                    brush = Brush.verticalGradient(
                                        listOf(curvePrimary.copy(alpha = 0.28f), Color.Transparent)
                                    )
                                )
                                drawPath(
                                    path = linePath,
                                    color = curvePrimary,
                                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                                )
                            }
                            points.forEach { pt ->
                                drawCircle(color = curvePrimary.copy(alpha = 0.28f), radius = 6.dp.toPx(), center = pt)
                                drawCircle(color = curvePrimary, radius = 3.2.dp.toPx(), center = pt)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                repeat(numBands) { bandIdx ->
                    val freqRange = eq.getBandFreqRange(bandIdx.toShort())
                    val centerFreq = (freqRange[0] + freqRange[1]) / 2
                    val freqLabel = if (centerFreq >= 1000000) "${centerFreq / 1000000}k" else "${centerFreq / 1000}"
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text("${freqLabel}Hz", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(48.dp), fontSize = 10.sp)
                        Slider(
                            value = bandLevels[bandIdx].toFloat(),
                            onValueChange = { newVal ->
                                val level = newVal.roundToInt().toShort()
                                bandLevels[bandIdx] = level.toInt()
                                eq.setBandLevel(bandIdx.toShort(), level)
                                eq.enabled = true
                            },
                            onValueChangeFinished = { persistEqState(true) },
                            valueRange = minLevel..maxLevel,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${bandLevels[bandIdx] / 100}dB",
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(40.dp), textAlign = TextAlign.End, fontSize = 10.sp,
                            color = when {
                                bandLevels[bandIdx] > 0 -> MaterialTheme.colorScheme.primary
                                bandLevels[bandIdx] < 0 -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done), maxLines = 1, softWrap = false) } },
        dismissButton = { TextButton(onClick = { repeat(numBands) { i -> eq.setBandLevel(i.toShort(), 0); bandLevels[i] = 0 }; eq.enabled = false; persistEqState(false) }) { Text(stringResource(R.string.action_reset), maxLines = 1, softWrap = false) } }
    )

    if (showSaveNameDialog) {
        AlertDialog(
            onDismissRequest = { showSaveNameDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = glassFill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.action_save_preset)) },
            text = {
                OutlinedTextField(
                    value = saveNameText,
                    onValueChange = { saveNameText = it },
                    label = { Text(stringResource(R.string.preset_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
            ApplyDialogBlur() // 统一的"背后模糊"（Android 12+），和均衡器对话框一致

                Button(onClick = {
                    if (saveNameText.isNotBlank()) {
                        scope.launch {
                            val levelsStr = bandLevels.joinToString(",")
                            db.eqPresetDao().insertPreset(EqPreset(name = saveNameText, bandLevels = levelsStr))
                            showSaveNameDialog = false
                            saveNameText = ""
                        }
                    }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { showSaveNameDialog = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
}