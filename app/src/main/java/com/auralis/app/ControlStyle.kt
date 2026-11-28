package com.auralis.app

import android.content.SharedPreferences
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * 全屏播放器的控件风格（胶囊、切换条、工具按钮、歌手标签……共用同一套）：
 *  - GLASS：半透明玻璃底 + 发丝描边，选中时描边和底色带主题色；
 *  - SOLID：实心底，选中时整块填主题色。
 */
enum class ControlStyle { GLASS, SOLID }

/** 封面款式：圆角方块 / 黑胶唱片（播放时旋转）/ 融入背景（边缘羽化）。 */
enum class CoverStyle { CARD, VINYL, FADE }

/** 进度条拖拽联动黑胶搓盘状态（稳定引用 + Compose State 字段，拖动时仅图形层读取，零树级重组闪烁）。 */
@Stable
class CoverScrubState {
    var isDragging by mutableStateOf(false)
    var dragDeltaProgress by mutableFloatStateOf(0f)
}

val LocalControlStyle = compositionLocalOf { ControlStyle.GLASS }
val LocalCoverStyle = compositionLocalOf { CoverStyle.CARD }
val LocalCoverPlaying = compositionLocalOf { false }
val LocalCoverScrubState = staticCompositionLocalOf { CoverScrubState() }

/**
 * 背景是不是"饱和的深色大色块"（深色主题下的封面光晕）。
 * 这种背景上，主题色做的文字 / 描边会和背景同色系、几乎看不清——所以所有控件改用白色系的玻璃。
 */
val LocalVividBackground = compositionLocalOf { false }

fun controlStyleFromKey(key: String?): ControlStyle = if (key == "solid") ControlStyle.SOLID else ControlStyle.GLASS
fun coverStyleFromKey(key: String?): CoverStyle = when (key) { "vinyl" -> CoverStyle.VINYL; "fade" -> CoverStyle.FADE; else -> CoverStyle.CARD }

/** 响应式监听 SharedPreferences 变更：设置页修改控件/封面/背景/歌词开关后，全屏播放器无需重开即可热生效。 */
@Composable
fun rememberPrefString(prefs: SharedPreferences, key: String, default: String): String {
    var value by remember(prefs, key) { mutableStateOf(prefs.getString(key, default) ?: default) }
    DisposableEffect(prefs, key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, changed ->
            if (changed == key) value = sp.getString(key, default) ?: default
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}

@Composable
fun rememberPrefBoolean(prefs: SharedPreferences, key: String, default: Boolean): Boolean {
    var value by remember(prefs, key) { mutableStateOf(prefs.getBoolean(key, default)) }
    DisposableEffect(prefs, key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, changed ->
            if (changed == key) value = sp.getBoolean(key, default)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return value
}

/** 统一的磨砂玻璃表面 Token，让胶囊、浮层卡片、队列面板、迷你播放器保持同一种质感。 */
@Immutable
data class GlassSurfaceStyle(
    val fill: Color,
    val border: Color,
    val highlight: Color
)

@Composable
fun rememberGlassSurfaceStyle(strong: Boolean = false): GlassSurfaceStyle {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val vivid = LocalVividBackground.current
    val surface = MaterialTheme.colorScheme.surface
    return remember(isDark, vivid, strong, surface) {
        if (isDark || vivid) {
            GlassSurfaceStyle(
                fill = if (strong) Color(0xFF141822).copy(alpha = 0.62f) else Color.White.copy(alpha = 0.10f),
                border = Color.White.copy(alpha = if (strong) 0.20f else 0.15f),
                highlight = Color.White.copy(alpha = if (strong) 0.14f else 0.08f)
            )
        } else {
            GlassSurfaceStyle(
                fill = if (strong) Color(0xFFF8FAFF).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.56f),
                border = Color.Black.copy(alpha = if (strong) 0.10f else 0.07f),
                highlight = Color.White.copy(alpha = if (strong) 0.72f else 0.48f)
            )
        }
    }
}

@Immutable
class ControlColors(
    val container: Color,
    val border: Color,
    val content: Color,
    val selectedContainer: Color,
    val selectedBorder: Color,
    val selectedContent: Color,
    /** 用于无胶囊底板的独立图标按钮激活色（如随机播放/循环、播放队列），避免 SOLID 模式下变成黑底黑字。 */
    val activeTint: Color
)

@Composable
fun controlColors(): ControlColors {
    val style = LocalControlStyle.current
    val vivid = LocalVividBackground.current
    val cs = MaterialTheme.colorScheme
    val primary = cs.primary
    val onSurface = cs.onSurface
    val onSurfaceVariant = cs.onSurfaceVariant
    val onPrimary = cs.onPrimary
    val isDark = cs.background.luminance() < 0.5f
    val readableAccent = if (isDark) primary.ensureReadableOnDark() else primary
    return remember(style, vivid, primary, onSurface, onSurfaceVariant, onPrimary, isDark) {
        if (vivid) {
            when (style) {
                ControlStyle.GLASS -> ControlColors(
                    container = Color.White.copy(alpha = 0.12f), border = Color.White.copy(alpha = 0.22f), content = Color.White.copy(alpha = 0.88f),
                    selectedContainer = Color.White.copy(alpha = 0.26f), selectedBorder = Color.White.copy(alpha = 0.50f), selectedContent = Color.White,
                    activeTint = Color.White
                )
                ControlStyle.SOLID -> ControlColors(
                    container = Color.Black.copy(alpha = 0.22f), border = Color.Transparent, content = Color.White.copy(alpha = 0.90f),
                    selectedContainer = Color.White.copy(alpha = 0.94f), selectedBorder = Color.Transparent, selectedContent = Color.Black.copy(alpha = 0.78f),
                    activeTint = Color.White
                )
            }
        } else {
            when (style) {
                ControlStyle.GLASS -> ControlColors(
                    container = onSurface.copy(alpha = 0.07f), border = onSurface.copy(alpha = 0.08f), content = onSurfaceVariant,
                    selectedContainer = primary.copy(alpha = 0.20f), selectedBorder = primary.copy(alpha = 0.38f), selectedContent = readableAccent,
                    activeTint = readableAccent
                )
                ControlStyle.SOLID -> ControlColors(
                    container = onSurface.copy(alpha = 0.10f), border = Color.Transparent, content = onSurfaceVariant,
                    selectedContainer = primary, selectedBorder = Color.Transparent, selectedContent = onPrimary,
                    activeTint = readableAccent
                )
            }
        }
    }
}
