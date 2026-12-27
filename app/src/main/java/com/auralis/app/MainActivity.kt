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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.auralis.app.ui.theme.AuralisTheme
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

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
        } else if (NfcSongShareManager.handleNfcIntent(intent)) {
            // NFC tap-to-share payload queued for UI card dialog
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
        NfcSongShareManager.syncForegroundPassiveReceive(this)
    }

    override fun onPause() {
        super.onPause()
        NfcSongShareManager.pauseAllNfcModes(this)
    }

    override fun onDestroy() {
        NfcSongShareManager.pauseAllNfcModes(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == "OPEN_PLAYER" || intent.action == "OPEN_PLAYER_FULLSCREEN") {
            // Notify Compose via the global flag in PlayerStateHolder
            PlayerStateHolder.requestOpenPlayer()
        } else if (NfcSongShareManager.handleNfcIntent(intent)) {
            // Delivered via NFC tap-to-share state flow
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
            modifier = Modifier.auralisGlassDialogBorder(),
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
    var shelfEndsEnabled by remember {
        mutableStateOf(context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE).getBoolean("peq_shelf_ends", true))
    }
    var exactFilters by remember { mutableStateOf(ParametricEqEngine.readExactFilters(context)) }
    var balanceDb by remember {
        mutableFloatStateOf(
            context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
                .getFloat(ParametricEqEngine.KEY_CHANNEL_BALANCE_DB, 0f).coerceIn(-12f, 12f)
        )
    }
    var monoMix by remember {
        mutableStateOf(
            context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
                .getBoolean(ParametricEqEngine.KEY_MONO_MIX, false)
        )
    }
    var crossfeedEnabled by remember { mutableStateOf(CrossfeedEngine.enabled) }
    var crossfeedPreset by remember { mutableStateOf(CrossfeedEngine.preset) }
    var crossfeedAngleDeg by remember { mutableFloatStateOf(CrossfeedEngine.speakerAngleDeg) }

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
                if (imported.exactFilters.isNotEmpty()) {
                    exactFilters = imported.exactFilters
                    ParametricEqEngine.saveExactFilters(context, imported.exactFilters)
                } else {
                    exactFilters = emptyList()
                    ParametricEqEngine.clearExactFilters(context)
                }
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
    var activeEqTab by remember { mutableIntStateOf(0) }
    val presetRowState = rememberLazyListState()

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.auralisGlassDialogBorder(),
        shape = RoundedCornerShape(24.dp),
        containerColor = glassFill,
        tonalElevation = 0.dp,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.dsp_console_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                AuralisSegmentedTabs(
                    items = listOf(
                        stringResource(R.string.eq_tab_peq),
                        stringResource(R.string.eq_tab_crossfeed)
                    ),
                    selectedIndex = activeEqTab,
                    onSelect = { activeEqTab = it }
                )
            }
        },
        text = {
            ApplyDialogBlur()
            if (activeEqTab == 1) {
                val stageAccent = MaterialTheme.colorScheme.primary
                val stageOutline = MaterialTheme.colorScheme.onSurfaceVariant
                val stageSpeakerBody = MaterialTheme.colorScheme.onSurface
                val stageHeadFill = MaterialTheme.colorScheme.surfaceContainerHighest
                val visualAngle = when (crossfeedPreset) {
                    CrossfeedPreset.SPEAKER -> crossfeedAngleDeg
                    CrossfeedPreset.BS2B -> 60f
                    CrossfeedPreset.CHU_MOY -> 68f
                    CrossfeedPreset.JAN_MEIER -> 48f
                }

                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Dedicated Crossfeed Master Header Card (independent from EQ!)
                    AuralisModalGroup {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.crossfeed_section_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    stringResource(R.string.crossfeed_section_desc),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            AuralisSwitch(
                                checked = crossfeedEnabled,
                                onCheckedChange = { checked ->
                                    crossfeedEnabled = checked
                                    PlaybackService.instance?.applyCrossfeedConfig(checked, crossfeedPreset, crossfeedAngleDeg)
                                        ?: CrossfeedEngine.saveSettings(context, checked, crossfeedPreset, crossfeedAngleDeg)
                                }
                            )
                        }
                    }

                    // Live Top-Down Soundstage Visualizer
                    AuralisModalGroup {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(132.dp)
                                    .alpha(if (crossfeedEnabled) 1f else 0.45f)
                            ) {
                                val cx = size.width / 2f
                                val cy = size.height * 0.66f
                                val radius = minOf(size.width * 0.34f, size.height * 0.54f)
                                val halfRad = Math.toRadians(visualAngle / 2.0)

                                // Front semicircular soundstage track
                                drawArc(
                                    color = stageOutline.copy(alpha = 0.28f),
                                    startAngle = 180f,
                                    sweepAngle = 180f,
                                    useCenter = false,
                                    topLeft = Offset(cx - radius, cy - radius),
                                    size = Size(radius * 2f, radius * 2f),
                                    style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 7f)))
                                )

                                val azimuths = floatArrayOf(-halfRad.toFloat(), halfRad.toFloat())
                                val speakerPositions = azimuths.map { az ->
                                    Offset(cx + radius * sin(az), cy - radius * cos(az))
                                }
                                // Acoustic paths to sweet spot
                                speakerPositions.forEach { p ->
                                    drawLine(
                                        color = stageAccent.copy(alpha = if (crossfeedEnabled) 0.50f else 0.24f),
                                        start = p,
                                        end = Offset(cx, cy),
                                        strokeWidth = 1.4.dp.toPx(),
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))
                                    )
                                }

                                // Spread arc wedge
                                val wedgeR = radius * 0.40f
                                drawArc(
                                    color = stageAccent.copy(alpha = 0.88f),
                                    startAngle = -90f - visualAngle / 2f,
                                    sweepAngle = visualAngle,
                                    useCenter = false,
                                    topLeft = Offset(cx - wedgeR, cy - wedgeR),
                                    size = Size(wedgeR * 2f, wedgeR * 2f),
                                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                                )

                                // Listener head (circle + L/R ears + front nose)
                                val headR = radius * 0.17f
                                drawCircle(color = stageHeadFill, radius = headR, center = Offset(cx, cy))
                                drawCircle(color = stageOutline, radius = headR, center = Offset(cx, cy), style = Stroke(width = 1.4.dp.toPx()))
                                intArrayOf(-1, 1).forEach { side ->
                                    drawCircle(
                                        color = stageOutline,
                                        radius = headR * 0.28f,
                                        center = Offset(cx + side * headR, cy),
                                        style = Stroke(width = 1.4.dp.toPx())
                                    )
                                }
                                val nose = Path().apply {
                                    moveTo(cx - headR * 0.26f, cy - headR * 0.90f)
                                    lineTo(cx + headR * 0.26f, cy - headR * 0.90f)
                                    lineTo(cx, cy - headR * 1.38f)
                                    close()
                                }
                                drawPath(nose, color = stageOutline)

                                // Left & Right virtual speaker cabinets aimed toward listener
                                speakerPositions.forEachIndexed { idx, p ->
                                    val facingDeg = Math.toDegrees(azimuths[idx].toDouble()).toFloat()
                                    val w = radius * 0.22f
                                    val h = radius * 0.30f
                                    withTransform({ rotate(degrees = facingDeg, pivot = p) }) {
                                        drawRoundRect(
                                            color = stageSpeakerBody,
                                            topLeft = Offset(p.x - w / 2f, p.y - h),
                                            size = Size(w, h),
                                            cornerRadius = CornerRadius(w * 0.22f, w * 0.22f)
                                        )
                                        drawCircle(
                                            color = if (crossfeedEnabled) stageAccent else stageOutline,
                                            radius = w * 0.26f,
                                            center = Offset(p.x, p.y - h * 0.30f)
                                        )
                                    }
                                }
                            }

                            // Network preset selector
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CrossfeedPreset.entries.forEach { presetItem ->
                                    val sel = crossfeedPreset == presetItem
                                    AuralisChip(
                                        label = stringResource(presetItem.labelRes),
                                        selected = sel,
                                        onClick = {
                                            crossfeedPreset = presetItem
                                            if (!crossfeedEnabled) crossfeedEnabled = true
                                            PlaybackService.instance?.applyCrossfeedConfig(true, presetItem, crossfeedAngleDeg)
                                                ?: CrossfeedEngine.saveSettings(context, true, presetItem, crossfeedAngleDeg)
                                        }
                                    )
                                }
                            }

                            if (crossfeedPreset == CrossfeedPreset.SPEAKER) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        stringResource(R.string.crossfeed_speaker_angle_label),
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        "${crossfeedAngleDeg.roundToInt()}°",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = stageAccent,
                                        textAlign = TextAlign.End,
                                        modifier = Modifier.width(52.dp)
                                    )
                                }
                                AuralisSlider(
                                    value = crossfeedAngleDeg,
                                    onValueChange = { deg ->
                                        crossfeedAngleDeg = deg
                                        CrossfeedEngine.updateRuntime(crossfeedEnabled, crossfeedPreset, deg)
                                    },
                                    onValueChangeFinished = {
                                        CrossfeedEngine.saveSettings(context, crossfeedEnabled, crossfeedPreset, crossfeedAngleDeg)
                                    },
                                    enabled = crossfeedEnabled,
                                    valueRange = 30f..180f,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        stringResource(R.string.crossfeed_narrow_hint),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = stageOutline.copy(alpha = 0.72f),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        stringResource(R.string.crossfeed_wide_hint),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = stageOutline.copy(alpha = 0.72f)
                                    )
                                }
                            } else {
                                Text(
                                    text = String.format(
                                        java.util.Locale.US,
                                        "%.0f Hz LPF · %.1f dB feed · %.0f µs ITD",
                                        crossfeedPreset.cutoffHz,
                                        crossfeedPreset.feedDb,
                                        crossfeedPreset.delayUs
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = stageAccent,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            } else {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                // Dedicated 10-Band PEQ Master Control Card (separate from Crossfeed!)
                AuralisModalGroup(modifier = Modifier.padding(bottom = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.eq_master_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { showSaveNameDialog = true }) {
                            Icon(Icons.Default.Save, stringResource(R.string.action_save_preset), tint = MaterialTheme.colorScheme.primary)
                        }
                        AuralisSwitch(
                            checked = eqEnabled,
                            onCheckedChange = { syncEngine(it) }
                        )
                    }
                }
                // 当前输出路由徽章 + 按设备绑定 EQ 开关
                AuralisModalGroup(modifier = Modifier.padding(bottom = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.device_eq_active_badge, audioRoute.shortLabel(context)),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        AuralisChip(
                            label = stringResource(
                                if (deviceBoundProfile != null) R.string.device_eq_unbind
                                else R.string.device_eq_bind_current
                            ),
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
                    AuralisActionButton(
                        text = stringResource(R.string.action_import_autoeq),
                        style = AuralisButtonStyle.TONAL,
                        height = 30.dp,
                        pill = true,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        leadingIcon = { Icon(Icons.Filled.FileOpen, null, modifier = Modifier.size(14.dp)) },
                        onClick = { autoEqLauncher.launch(arrayOf("text/plain", "*/*")) }
                    )
                }
                Spacer(Modifier.height(6.dp))

                // 自定义预设区域
                if (customPresets.isNotEmpty()) {
                    Text(stringResource(R.string.my_presets_label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(customPresets) { preset ->
                            AuralisChip(
                                label = preset.name,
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
                                }
                            )
                            IconButton(
                                onClick = { scope.launch { db.eqPresetDao().deletePreset(preset.id) } },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    null,
                                    modifier = Modifier.size(14.dp),
                                    tint = Color.White.copy(alpha = 0.56f)
                                )
                            }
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
                        AuralisChip(
                            label = name,
                            selected = false,
                            onClick = {
                                for (i in 0 until bandCount) bandLevels[i] = vals[i]
                                val maxBoost = vals.maxOrNull()?.coerceAtLeast(0f) ?: 0f
                                preampDb = (-maxBoost * 0.8f).coerceIn(-12f, 0f)
                                syncEngine(true)
                            }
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
                        .background(Color.White.copy(alpha = 0.055f))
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
                                if (exactFilters.isNotEmpty()) {
                                    exactFilters = emptyList()
                                    ParametricEqEngine.clearExactFilters(context)
                                }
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
                        // 预计算 10 段 Biquad 系数后批量采样整条响应曲线（零拖动卡顿）
                        val biquadPath = Path()
                        val samples = 64
                        val curveDb = ParametricEqEngine.evaluateCombinedResponseCurve(
                            gainsDb = bandLevels,
                            sampleCount = samples,
                            shelfEnds = shelfEndsEnabled,
                            exactFilters = exactFilters
                        )
                        for (s in 0..samples) {
                            val t = s.toFloat() / samples
                            val x = t * size.width
                            val norm = ((curveDb[s] - minDb) / (maxDb - minDb)).coerceIn(0f, 1f)
                            val y = size.height * (1f - norm)
                            if (s == 0) biquadPath.moveTo(x, y) else biquadPath.lineTo(x, y)
                        }
                        drawPath(
                            path = biquadPath,
                            color = curvePrimary.copy(alpha = if (eqEnabled) 0.42f else 0.18f),
                            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
                        )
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.eq_drag_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.weight(1f)
                    )
                    if (exactFilters.isNotEmpty()) {
                        AuralisChip(
                            label = stringResource(R.string.eq_exact_autoeq_badge, exactFilters.size) + " ×",
                            selected = true,
                            onClick = {
                                exactFilters = emptyList()
                                ParametricEqEngine.clearExactFilters(context)
                            }
                        )
                    } else {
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
                AuralisSlider(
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
                        AuralisSlider(
                            value = gainVal,
                            onValueChange = { newVal ->
                                bandLevels[bandIdx] = (newVal * 2f).roundToInt() / 2f
                                if (exactFilters.isNotEmpty()) {
                                    exactFilters = emptyList()
                                    ParametricEqEngine.clearExactFilters(context)
                                }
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
                Spacer(Modifier.height(10.dp))
                // L/R Channel Balance & Mono Mix
                AuralisModalGroup {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                stringResource(R.string.eq_balance_label),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = when {
                                    balanceDb < -0.05f -> stringResource(R.string.eq_balance_left, -balanceDb)
                                    balanceDb > 0.05f -> stringResource(R.string.eq_balance_right, balanceDb)
                                    else -> stringResource(R.string.eq_balance_center)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable {
                                    balanceDb = 0f
                                    ParametricEqEngine.setChannelBalanceDb(context, 0f)
                                }
                            )
                        }
                        AuralisSlider(
                            value = balanceDb,
                            onValueChange = {
                                val snapped = kotlin.math.round(it * 10f) / 10f
                                balanceDb = snapped
                                ParametricEqEngine.setChannelBalanceDb(context, snapped)
                            },
                            valueRange = -12f..12f
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.eq_mono_mix_title), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(stringResource(R.string.eq_mono_mix_subtitle), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_done), maxLines = 1, softWrap = false) } },
        dismissButton = {
            TextButton(onClick = {
                if (activeEqTab == 1) {
                    crossfeedEnabled = false
                    crossfeedPreset = CrossfeedPreset.BS2B
                    crossfeedAngleDeg = 60f
                    PlaybackService.instance?.applyCrossfeedConfig(false, CrossfeedPreset.BS2B, 60f)
                        ?: CrossfeedEngine.saveSettings(context, false, CrossfeedPreset.BS2B, 60f)
                } else {
                    for (i in 0 until bandCount) bandLevels[i] = 0f
                    preampDb = 0f
                    syncEngine(false)
                }
            }) { Text(stringResource(R.string.action_reset), maxLines = 1, softWrap = false) }
        }
    )

    if (showSaveNameDialog) {
        AlertDialog(
            onDismissRequest = { showSaveNameDialog = false },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = glassFill,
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
                                val encoded = "PEQ10:${String.format(java.util.Locale.US, "%.2f", preampDb)}|" +
                                    bandLevels.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) }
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