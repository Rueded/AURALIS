package com.auralis.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color

/**
 * 全屏播放器的控件风格（胶囊、切换条、工具按钮、歌手标签……共用同一套）：
 *  - GLASS：半透明玻璃底 + 发丝描边，选中时描边和底色带主题色；
 *  - SOLID：实心底，选中时整块填主题色。
 */
enum class ControlStyle { GLASS, SOLID }

/** 封面款式：圆角方块 / 黑胶唱片（播放时旋转）/ 融入背景（边缘羽化）。 */
enum class CoverStyle { CARD, VINYL, FADE }

val LocalControlStyle = compositionLocalOf { ControlStyle.GLASS }
val LocalCoverStyle = compositionLocalOf { CoverStyle.CARD }
val LocalCoverPlaying = compositionLocalOf { false }

/**
 * 背景是不是"饱和的深色大色块"（深色主题下的封面光晕）。
 * 这种背景上，主题色做的文字 / 描边会和背景同色系、几乎看不清——所以所有控件改用白色系的玻璃。
 */
val LocalVividBackground = compositionLocalOf { false }

fun controlStyleFromKey(key: String?): ControlStyle = if (key == "solid") ControlStyle.SOLID else ControlStyle.GLASS
fun coverStyleFromKey(key: String?): CoverStyle = when (key) { "vinyl" -> CoverStyle.VINYL; "fade" -> CoverStyle.FADE; else -> CoverStyle.CARD }

@Immutable
class ControlColors(
    val container: Color,
    val border: Color,
    val content: Color,
    val selectedContainer: Color,
    val selectedBorder: Color,
    val selectedContent: Color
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
    val readableAccent = primary.ensureReadableOnDark()
    return remember(style, vivid, primary, onSurface, onSurfaceVariant, onPrimary) {
        if (vivid) {
            when (style) {
                ControlStyle.GLASS -> ControlColors(
                    container = Color.White.copy(alpha = 0.12f), border = Color.White.copy(alpha = 0.22f), content = Color.White.copy(alpha = 0.88f),
                    selectedContainer = Color.White.copy(alpha = 0.26f), selectedBorder = Color.White.copy(alpha = 0.50f), selectedContent = Color.White
                )
                ControlStyle.SOLID -> ControlColors(
                    container = Color.Black.copy(alpha = 0.22f), border = Color.Transparent, content = Color.White.copy(alpha = 0.90f),
                    selectedContainer = Color.White.copy(alpha = 0.94f), selectedBorder = Color.Transparent, selectedContent = Color.Black.copy(alpha = 0.78f)
                )
            }
        } else {
            when (style) {
                ControlStyle.GLASS -> ControlColors(
                    container = onSurface.copy(alpha = 0.07f), border = onSurface.copy(alpha = 0.08f), content = onSurfaceVariant,
                    selectedContainer = primary.copy(alpha = 0.20f), selectedBorder = primary.copy(alpha = 0.38f), selectedContent = readableAccent
                )
                ControlStyle.SOLID -> ControlColors(
                    container = onSurface.copy(alpha = 0.10f), border = Color.Transparent, content = onSurfaceVariant,
                    selectedContainer = primary, selectedBorder = Color.Transparent, selectedContent = onPrimary
                )
            }
        }
    }
}
