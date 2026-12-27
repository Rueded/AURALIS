package com.auralis.app

import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * 全屏播放器的统一液态玻璃控件风格（v16 起全应用收口为单一 Liquid Glass 体系）。
 */
enum class ControlStyle { GLASS }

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

fun controlStyleFromKey(@Suppress("UNUSED_PARAMETER") key: String?): ControlStyle = ControlStyle.GLASS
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

/** 统一的 Apple 风格深邃毛玻璃表面 Token（禁止在半透明 Surface 上叠加 shadowElevation 避免阴影透灰）。 */
@Immutable
data class GlassSurfaceStyle(
    val fill: Color,
    val border: Color,
    val highlight: Color
)

@Composable
fun rememberGlassSurfaceStyle(strong: Boolean = false): GlassSurfaceStyle {
    // 全应用唯一液态玻璃 Token 源（LiquidGlass.kt），微融当前主题主色，彻底消除“下白上黑”与冷灰死板感
    val tokens = rememberLiquidGlassTokens(
        tier = if (strong) AuralisGlassTier.REGULAR else AuralisGlassTier.CLEAR
    )
    return remember(tokens) {
        GlassSurfaceStyle(
            fill = tokens.fill,
            border = tokens.borderColor,
            highlight = tokens.highlightTop
        )
    }
}

/** 统一弹窗发丝微光边框：均匀 0.5dp 微光细边（零黑白渐变框）。 */
@Composable
fun Modifier.auralisGlassDialogBorder(shape: Shape = RoundedCornerShape(24.dp)): Modifier {
    val tokens = rememberLiquidGlassTokens(tier = AuralisGlassTier.REGULAR)
    return this.border(width = 0.5.dp, brush = tokens.borderBrush, shape = shape)
}

/** 统一均匀磨砂文字气泡（无顶部白雾渐变）。 */
@Composable
fun AuralisGlassTooltip(text: String) {
    val glass = rememberGlassSurfaceStyle(strong = true)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = glass.fill,
        border = BorderStroke(0.5.dp, glass.border),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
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
    val vivid = LocalVividBackground.current
    val cs = MaterialTheme.colorScheme
    val primary = cs.primary
    val onSurface = cs.onSurface
    val readableAccent = primary.ensureReadableOnDark()
    // 与顶栏 < 展开栏、平板侧栏、弹窗 100% 共享同一套液态玻璃 Token，消除“下白上黑”
    val tokens = rememberLiquidGlassTokens(tier = AuralisGlassTier.CLEAR, vividBackdrop = vivid)
    return remember(vivid, primary, onSurface, readableAccent, tokens) {
        if (vivid) {
            ControlColors(
                container = tokens.fill,
                border = tokens.borderColor,
                content = Color.White.copy(alpha = 0.90f),
                selectedContainer = tokens.selectedFill,
                selectedBorder = tokens.selectedBorderColor,
                selectedContent = Color.White,
                activeTint = Color.White
            )
        } else {
            ControlColors(
                container = tokens.fill,
                border = tokens.borderColor,
                content = onSurface.copy(alpha = 0.86f),
                selectedContainer = primary.copy(alpha = 0.22f),
                selectedBorder = primary.copy(alpha = 0.45f),
                selectedContent = readableAccent,
                activeTint = readableAccent
            )
        }
    }
}
