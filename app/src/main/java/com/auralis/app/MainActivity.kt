package com.auralis.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.auralis.app.ui.theme.AuralisTheme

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

    // 在 attachBaseContext 阶段就把 Context 换成正确语言的版本，
    // 这样整个 Activity（包括它开出来的所有 Window）从创建的那一刻起就是对的语言。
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

        // 沉浸状态栏：默认隐藏，需要时从顶部下滑临时唤出（不占布局空间）
        // 显式声明全屏延伸至挖孔区，防止 OEM ROM（MIUI/HyperOS/OneUI）仅对 Release APK 启用挖孔黑边兼容偏移
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false
        insetsController.hide(WindowInsetsCompat.Type.statusBars())
        insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        audioPermissionGranted.value = hasPermission()

        // 多语言：App 一启动就把上次选的语言读出来
        LocalizationManager.init(this)

        // 识别从通知点击、NFC 或外部文件管理器「打开方式」进来的 Intent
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
            PlayerStateHolder.requestOpenPlayer()
        } else if (NfcSongShareManager.handleNfcIntent(intent)) {
            // Delivered via NFC tap-to-share state flow
        } else if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            PlayerStateHolder.requestOpenUri(intent.data)
        }
    }
}

@androidx.media3.common.util.UnstableApi
@Composable
fun EqDialog(onDismiss: () -> Unit) {
    ProEqConsoleDialog(onDismiss = onDismiss)
}
