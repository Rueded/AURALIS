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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.pointer.pointerInput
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

    val audioSessionId = PlaybackService.audioSessionId
    if (audioSessionId == 0) {
        AlertDialog(
            onDismissRequest = onDismiss,
            shape = RoundedCornerShape(24.dp),
            containerColor = glassFill,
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

    val bandFreqs = ParametricEqEngine.BAND_LABELS
    val bandCount = ParametricEqEngine.BAND_FREQS_HZ.size
    val minDb = -15f
    val maxDb = 15f
    val bandLevels = remember { mutableStateListOf<Float>().apply { addAll(ParametricEqEngine.readBandGains(context)) } }
    var preampDb by remember { mutableFloatStateOf(ParametricEqEngine.readPreampDb(context)) }
    var eqEnabled by remember { mutableStateOf(ParametricEqEngine.isEnabled(context)) }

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
    var deviceBoundProfile by remember(audioRoute.deviceKey) {
        mutableStateOf(DeviceEqProfileStore.getProfile(context, audioRoute.deviceKey))
    }

    fun syncEngine(enabled: Boolean = eqEnabled) {
        eqEnabled = enabled
        ParametricEqEngine.saveSettings(context, enabled, bandLevels.toList(), preampDb)
        if (deviceBoundProfile != null) {
            DeviceEqProfileStore.bindCurrentProfile(context, audioRoute, enabled, preampDb, bandLevels.toList())
            deviceBoundProfile = DeviceEqProfileStore.getProfile(context, audioRoute.deviceKey)
        }
    }

    val autoEqLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@withContext null
                    val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')?.trim().orEmpty().ifEmpty { "AutoEQ" }
                    ParametricEqEngine.parseAutoEqText(raw, name)
                } catch (_: Exception) { null }
            }
            if (imported != null) {
                for (i in 0 until bandCount) {
                    bandLevels[i] = imported.bandGainsDb.getOrElse(i) { 0f }
                }
                preampDb = imported.preampDb
                syncEngine(true)
                val encoded = "PEQ10:${String.format(java.util.Locale.US, "%.2f", preampDb)}|" +
                    bandLevels.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) }
                db.eqPresetDao().insertPreset(EqPreset(name = imported.name, bandLevels = encoded))
                Toast.makeText(context, context.getString(R.string.autoeq_imported_toast, imported.name), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, context.getString(R.string.autoeq_import_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    var showSaveNameDialog by remember { mutableStateOf(false) }
    var saveNameText by remember { mutableStateOf("") }
    val presetRowState = rememberLazyListState()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = glassFill,
        tonalElevation = 0.dp,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.audiophile_equalizer_title),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = eqEnabled,
                    onCheckedChange = { syncEngine(it) }
                )
                IconButton(onClick = { showSaveNameDialog = true }) {
                    Icon(Icons.Default.Save, stringResource(R.string.action_save_preset), tint = MaterialTheme.colorScheme.primary)
                }
            }
        },
        text = {
            ApplyDialogBlur()
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                // 当前输出路由徽章 + 按设备绑定 EQ 开关
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.device_eq_active_badge, audioRoute.shortLabel(context)),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                        FilterChip(
                            selected = deviceBoundProfile != null,
                            onClick = {
                                if (deviceBoundProfile == null) {
                                    DeviceEqProfileStore.bindCurrentProfile(
                                        context, audioRoute, eqEnabled, preampDb, bandLevels.toList()
                                    )
                                    deviceBoundProfile = DeviceEqProfileStore.getProfile(context, audioRoute.deviceKey)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.device_eq_bound_toast, audioRoute.displayName),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    DeviceEqProfileStore.unbindProfile(context, audioRoute.deviceKey)
                                    deviceBoundProfile = null
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.device_eq_unbound_toast, audioRoute.displayName),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            label = {
                                Text(
                                    text = stringResource(
                                        if (deviceBoundProfile != null) R.string.device_eq_unbind
                                        else R.string.device_eq_bind_current
                                    ),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.system_presets_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        onClick = { autoEqLauncher.launch(arrayOf("text/plain", "*/*")) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Icon(Icons.Filled.FileOpen, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_import_autoeq), fontSize = 11.sp, maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.height(6.dp))

                // 自定义预设区域
                if (customPresets.isNotEmpty()) {
                    Text(stringResource(R.string.my_presets_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(customPresets) { preset ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    val raw = preset.bandLevels.trim()
                                    if (raw.startsWith("PEQ10:")) {
                                        val body = raw.removePrefix("PEQ10:")
                                        preampDb = body.substringBefore("|", "0").toFloatOrNull()?.coerceIn(-12f, 6f) ?: 0f
                                        val gains = body.substringAfter("|").split(",").mapNotNull { it.trim().toFloatOrNull() }
                                        for (i in 0 until bandCount) bandLevels[i] = (gains.getOrNull(i) ?: 0f).coerceIn(minDb, maxDb)
                                    } else {
                                        val legacy = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
                                        if (legacy.size == bandCount) {
                                            for (i in 0 until bandCount) bandLevels[i] = legacy[i].coerceIn(minDb, maxDb)
                                        } else if (legacy.isNotEmpty()) {
                                            // 兼容旧版 5 段毫贝 (-1500..1500) 自动插值到 10 段 dB
                                            for (i in 0 until bandCount) {
                                                val pos = i.toFloat() / (bandCount - 1) * (legacy.size - 1)
                                                val i0 = pos.toInt().coerceIn(0, legacy.lastIndex)
                                                val i1 = (i0 + 1).coerceIn(0, legacy.lastIndex)
                                                val t = pos - i0
                                                val mb = legacy[i0] + (legacy[i1] - legacy[i0]) * t
                                                bandLevels[i] = (mb / 100f).coerceIn(minDb, maxDb)
                                            }
                                        }
                                    }
                                    syncEngine(true)
                                },
                                label = { Text(preset.name, fontSize = 11.sp, maxLines = 1, softWrap = false) },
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
                    Spacer(Modifier.height(8.dp))
                }

                // 精选曲线预设：左端首位不渐隐，仅在可向对应方向滚动时才渐隐边缘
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
                                val fadeFrac = (22.dp.toPx() / size.width.coerceAtLeast(1f)).coerceIn(0.02f, 0.18f)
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(curatedPresets) { (name, vals) ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                for (i in 0 until bandCount) bandLevels[i] = vals[i]
                                val maxBoost = vals.maxOrNull()?.coerceAtLeast(0f) ?: 0f
                                preampDb = (-maxBoost * 0.8f).coerceIn(-12f, 0f)
                                syncEngine(true)
                            },
                            label = { Text(name, fontSize = 11.sp, maxLines = 1, softWrap = false) }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                // 可交互拖拽频响曲线画布
                val curvePrimary = MaterialTheme.colorScheme.primary
                val baselineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                var activeDragBand by remember { mutableIntStateOf(-1) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f))
                        .border(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .pointerInput(bandCount) {
                            detectTapGestures { offset ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val idx = ((offset.x / w) * (bandCount - 1)).roundToInt().coerceIn(0, bandCount - 1)
                                val gain = (maxDb - (offset.y / h).coerceIn(0f, 1f) * (maxDb - minDb))
                                    .let { (it * 2f).roundToInt() / 2f }
                                bandLevels[idx] = gain
                                syncEngine(true)
                            }
                        }
                        .pointerInput(bandCount) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    activeDragBand = ((start.x / w) * (bandCount - 1)).roundToInt().coerceIn(0, bandCount - 1)
                                },
                                onDragEnd = { activeDragBand = -1; syncEngine(true) },
                                onDragCancel = { activeDragBand = -1 }
                            ) { change, _ ->
                                change.consume()
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val idx = ((change.position.x / w) * (bandCount - 1)).roundToInt().coerceIn(0, bandCount - 1)
                                val gain = (maxDb - (change.position.y / h).coerceIn(0f, 1f) * (maxDb - minDb))
                                    .let { (it * 2f).roundToInt() / 2f }
                                activeDragBand = idx
                                bandLevels[idx] = gain
                                ParametricEqEngine.applyLiveIfAttached(true, bandLevels.toList(), preampDb)
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val midY = size.height / 2f
                        drawLine(
                            color = baselineColor,
                            start = Offset(0f, midY),
                            end = Offset(size.width, midY),
                            strokeWidth = 1.dp.toPx()
                        )
                        val points = bandLevels.mapIndexed { idx, lvl ->
                            val x = idx.toFloat() / (bandCount - 1) * size.width
                            val norm = ((lvl - minDb) / (maxDb - minDb)).coerceIn(0f, 1f)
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
                                    listOf(curvePrimary.copy(alpha = if (eqEnabled) 0.30f else 0.12f), Color.Transparent)
                                )
                            )
                            drawPath(
                                path = linePath,
                                color = if (eqEnabled) curvePrimary else curvePrimary.copy(alpha = 0.45f),
                                style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                        points.forEachIndexed { idx, pt ->
                            val selected = idx == activeDragBand
                            drawCircle(
                                color = curvePrimary.copy(alpha = if (selected) 0.42f else 0.22f),
                                radius = (if (selected) 8.dp else 5.dp).toPx(),
                                center = pt
                            )
                            drawCircle(
                                color = if (eqEnabled) curvePrimary else curvePrimary.copy(alpha = 0.55f),
                                radius = (if (selected) 4.2.dp else 2.8.dp).toPx(),
                                center = pt
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.eq_drag_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                )
                Spacer(Modifier.height(8.dp))

                // Preamp 滑块
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.eq_preamp_label), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                    Text(
                        String.format(java.util.Locale.US, "%+.1f dB", preampDb),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = preampDb,
                    onValueChange = {
                        preampDb = (it * 2f).roundToInt() / 2f
                        ParametricEqEngine.applyLiveIfAttached(true, bandLevels.toList(), preampDb)
                    },
                    onValueChangeFinished = { syncEngine(true) },
                    valueRange = -12f..6f,
                    modifier = Modifier.fillMaxWidth()
                )

                // 10 段频点滑块
                repeat(bandCount) { bandIdx ->
                    val gainVal = bandLevels[bandIdx]
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                        Text("${bandFreqs[bandIdx]}Hz", style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(46.dp), fontSize = 10.sp)
                        Slider(
                            value = gainVal,
                            onValueChange = { newVal ->
                                bandLevels[bandIdx] = (newVal * 2f).roundToInt() / 2f
                                eqEnabled = true
                                ParametricEqEngine.applyLiveIfAttached(true, bandLevels.toList(), preampDb)
                            },
                            onValueChangeFinished = { syncEngine(true) },
                            valueRange = minDb..maxDb,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            String.format(java.util.Locale.US, "%+.1fdB", gainVal),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.width(46.dp),
                            textAlign = TextAlign.End,
                            fontSize = 10.sp,
                            maxLines = 1,
                            color = when {
                                gainVal > 0.05f -> MaterialTheme.colorScheme.primary
                                gainVal < -0.05f -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done), maxLines = 1, softWrap = false) } },
        dismissButton = {
            TextButton(onClick = {
                for (i in 0 until bandCount) bandLevels[i] = 0f
                preampDb = 0f
                syncEngine(false)
            }) { Text(stringResource(R.string.action_reset), maxLines = 1, softWrap = false) }
        }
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
                ApplyDialogBlur()
                Button(onClick = {
                    if (saveNameText.isNotBlank()) {
                        scope.launch {
                            val encoded = "PEQ10:${String.format(java.util.Locale.US, "%.2f", preampDb)}|" +
                                bandLevels.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) }
                            db.eqPresetDao().insertPreset(EqPreset(name = saveNameText.trim(), bandLevels = encoded))
                            showSaveNameDialog = false
                            saveNameText = ""
                        }
                    }
                }) { Text(stringResource(R.string.action_save), maxLines = 1, softWrap = false) }
            },
            dismissButton = { TextButton(onClick = { showSaveNameDialog = false }) { Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false) } }
        )
    }
}