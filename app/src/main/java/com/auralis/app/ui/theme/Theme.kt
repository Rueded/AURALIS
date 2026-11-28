package com.auralis.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.auralis.app.ThemeManager

// 注意：这里以前对 ColorScheme 的 22 个颜色逐个做 600ms 的 animateColorAsState。
// 每一帧都会产生一个新的 ColorScheme，整个 App 里所有读取 MaterialTheme.colorScheme 的界面都跟着逐帧重组——
// 每次切歌（主题色随封面变化）都会触发约 36 帧的全局重组，正好和封面切换动画撞在一起，这是切歌卡顿的主要原因。
// 现在主题色直接切换；颜色的平滑过渡改由各个装饰层（背景、进度条……）在绘制阶段自己做，不再触发重组。

@Composable
fun AuralisTheme(content: @Composable () -> Unit) {
    val preset         by ThemeManager.preset.collectAsState()
    val artworkPrimary by ThemeManager.artworkPrimary.collectAsState()
    val customHue      by ThemeManager.customHue.collectAsState()
    val forceDark      by ThemeManager.forceDark.collectAsState()

    val systemDark = isSystemInDarkTheme()
    val isDark = forceDark ?: systemDark
    val context = LocalContext.current

    // 相同输入不重复构建 ColorScheme（它有 20 多个字段，每次重组都重新算一遍没有意义）
    val colorScheme = remember(preset, artworkPrimary, customHue, isDark, context) {
        ThemeManager.buildScheme(preset, artworkPrimary, customHue, isDark, context)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = Shapes,
        content = content
    )
}
