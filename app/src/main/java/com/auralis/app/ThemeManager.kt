package com.auralis.app

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 保证这个颜色放在 [bg] 上至少有 [minRatio]:1 的对比度（WCAG 对比度公式）。
 * 够了就原样返回；不够就一点点往白色混，直到够为止——色相保留，只是变浅。
 *
 * 为什么需要：专辑取色里 HSV 的"明度"下限（V≥0.5）不等于"看起来够亮"。
 * 深蓝色即使 V=0.5，感知亮度也很低，放在近黑的深色背景上几乎看不见。
 * 要按感知亮度（luminance）来保证，而不是按 HSV 的 V。
 */
fun Color.ensureContrastOn(bg: Color, minRatio: Float = 4.5f): Color {
    fun ratio(a: Color, b: Color): Float {
        val la = a.luminance(); val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }
    if (ratio(this, bg) >= minRatio) return this
    for (i in 1..20) {
        val c = lerp(this, Color.White, i / 20f)
        if (ratio(c, bg) >= minRatio) return c
    }
    return Color.White
}

enum class AuralisPreset(val label: String) {
    DYNAMIC("专辑色"),
    MATERIAL_YOU("跟随壁纸"),
    OBSIDIAN("黑曜石"),
    MIDNIGHT("深海"),
    AMBER("琥珀"),
    ROSE("玫瑰"),
    JADE("翠玉"),
    AURORA("极光"),
    VIOLET("烟紫"),
    SOLAR("正午"),
    CUSTOM("自定义")
}

object ThemeManager {

    private val _preset = MutableStateFlow(AuralisPreset.DYNAMIC)
    val preset: StateFlow<AuralisPreset> = _preset.asStateFlow()

    private val _artworkPalette = MutableStateFlow<AlbumPalette?>(null)
    val artworkPalette: StateFlow<AlbumPalette?> = _artworkPalette.asStateFlow()

    private val _artworkPrimary = MutableStateFlow(Color(0xFF80CBC4))
    val artworkPrimary: StateFlow<Color> = _artworkPrimary.asStateFlow()

    private val _customHue = MutableStateFlow(200f)
    val customHue: StateFlow<Float> = _customHue.asStateFlow()

    fun setPreset(preset: AuralisPreset, context: Context) {
        _preset.value = preset
        context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            .edit().putString("theme_preset", preset.name).apply()
    }

    fun setCustomHue(hue: Float, context: Context) {
        _customHue.value = hue.coerceIn(0f, 360f)
        _preset.value = AuralisPreset.CUSTOM
        context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
            .edit().putFloat("custom_hue", hue).putString("theme_preset", AuralisPreset.CUSTOM.name).apply()
    }

    fun loadSaved(context: Context) {
        val prefs = context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE)
        val savedPreset = prefs.getString("theme_preset", AuralisPreset.DYNAMIC.name)
        _preset.value = AuralisPreset.entries.firstOrNull { it.name == savedPreset } ?: AuralisPreset.DYNAMIC
        _customHue.value = prefs.getFloat("custom_hue", 200f)
    }

    fun updateFromPalette(palette: AlbumPalette) {
        _artworkPalette.value = palette
        _artworkPrimary.value = palette.primary
    }

    fun getHue(color: Color): Float {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(color.toArgb(), hsv)
        return hsv[0]
    }

    // context 只有 MATERIAL_YOU 这个分支需要（读取系统壁纸取色得靠它）。设成可空、给默认值 null，
    // 不破坏其他调用点——大部分预设根本用不上 Context。
    // 安卓 12（S）以下没有 dynamicDarkColorScheme 这套 API，或者调用方
    // 没传 context 进来（比如某些纯预览场景），就退化成黑曜石这套中性方案兜底，不会崩。
    fun buildScheme(preset: AuralisPreset, artworkPrimary: Color, customHue: Float, context: Context? = null): ColorScheme = when (preset) {
        AuralisPreset.DYNAMIC -> dynamicDark(artworkPrimary, _artworkPalette.value)
        AuralisPreset.MATERIAL_YOU -> {
            if (context != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                androidx.compose.material3.dynamicDarkColorScheme(context)
            } else {
                obsidianDark()
            }
        }
        AuralisPreset.CUSTOM   -> hueToSchemeDark(customHue)
        AuralisPreset.OBSIDIAN -> obsidianDark()
        AuralisPreset.MIDNIGHT -> midnightDark()
        AuralisPreset.AMBER    -> amberDark()
        AuralisPreset.ROSE     -> roseDark()
        AuralisPreset.JADE     -> jadeDark()
        AuralisPreset.AURORA   -> auroraDark()
        AuralisPreset.VIOLET   -> violetDark()
        AuralisPreset.SOLAR    -> solarDark()
    }

    fun isMaterialYouSupported(): Boolean = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S

    fun previewColor(preset: AuralisPreset, artworkPrimary: Color, customHue: Float): Color = when (preset) {
        AuralisPreset.DYNAMIC -> artworkPrimary
        AuralisPreset.MATERIAL_YOU -> Color(0xFF9E9E9E) // 没有 Context 拿不到真实壁纸色，中性灰占位
        AuralisPreset.CUSTOM  -> hueToColor(customHue)
        AuralisPreset.OBSIDIAN -> Color(0xFFE2E2E2)
        AuralisPreset.MIDNIGHT -> Color(0xFF7EB8F7)
        AuralisPreset.AMBER   -> Color(0xFFFFB74D)
        AuralisPreset.ROSE    -> Color(0xFFF48FB1)
        AuralisPreset.JADE    -> Color(0xFF80CBC4)
        AuralisPreset.AURORA  -> Color(0xFF69F0AE)
        AuralisPreset.VIOLET  -> Color(0xFFCE93D8)
        AuralisPreset.SOLAR   -> Color(0xFFFFF176)
    }

    private fun hueToColor(hue: Float): Color = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.85f)))

    // ── 专辑色 ─────────────────────────────────────────────────────────────
    private fun dynamicDark(rawPrimary: Color, palette: AlbumPalette? = null): ColorScheme {
        if (palette?.isMonochrome == true) {
            // 黑白/纯灰封面使用高级铂金石墨配色，绝不瞎编彩虹色也不泄漏 M3 粉色
            val isBrightMono = rawPrimary.luminance() > 0.52f
            val monoPrimary = if (isBrightMono) Color(0xFFEAEFF7) else Color(0xFFD2DBE8)
            val monoSecondary = if (isBrightMono) Color(0xFFB7C2D2) else Color(0xFF9AA6B8)
            val monoTertiary = Color(0xFF8C9BB0)
            return darkColorScheme(
                primary = monoPrimary,
                onPrimary = Color(0xFF0A0C10),
                primaryContainer = Color(0xFF1F242E),
                onPrimaryContainer = Color(0xFFEAF0FA),
                secondary = monoSecondary,
                onSecondary = Color(0xFF0A0C10),
                secondaryContainer = Color(0xFF181C24),
                onSecondaryContainer = Color(0xFFD8E0EC),
                tertiary = monoTertiary,
                onTertiary = Color(0xFF0A0C10),
                tertiaryContainer = Color(0xFF1A202B),
                onTertiaryContainer = Color(0xFFD0D9E6),
                background = Color(0xFF090B0F),
                onBackground = Color(0xFFF2F5FA),
                surface = Color(0xFF0E1117),
                onSurface = Color(0xFFF2F5FA),
                surfaceVariant = Color(0xFF171B24),
                onSurfaceVariant = Color(0xFFA6B0C2),
                outline = Color(0xFF3A4252),
                outlineVariant = Color(0xFF262C38)
            )
        }

        val hsv = rawPrimary.toHsv()
        val rawSecondary = palette?.secondary ?: Color(android.graphics.Color.HSVToColor(floatArrayOf((hsv[0] + 28f) % 360f, hsv[1] * 0.72f, hsv[2] * 0.80f)))
        val rawAccent = palette?.tertiary ?: palette?.accent ?: Color(android.graphics.Color.HSVToColor(floatArrayOf((hsv[0] + 54f) % 360f, hsv[1] * 0.62f, hsv[2] * 0.84f)))

        val bg = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.18f).coerceIn(0.05f, 0.14f), 0.055f)))
        val surfaceBg = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.15f).coerceIn(0.04f, 0.12f), 0.085f)))
        val surfaceVar = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.14f).coerceIn(0.04f, 0.11f), 0.135f)))
        val primary   = rawPrimary.ensureContrastOn(surfaceBg, 5.2f)
        val secondary = rawSecondary.ensureContrastOn(surfaceBg, 4.5f)
        val accent    = rawAccent.ensureContrastOn(surfaceBg, 4.5f)
        val tintOnSurfaceVar = lerp(Color(0xFFA8B0BE), primary, 0.12f)
        val tintOutlineVar = lerp(Color(0xFF2A303C), primary, 0.10f)

        return darkColorScheme(
            primary              = primary,
            onPrimary            = Color(0xFF0A0C10),
            primaryContainer     = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.48f).coerceIn(0.15f, 0.45f), 0.19f))),
            onPrimaryContainer   = lerp(primary, Color.White, 0.25f),
            secondary            = secondary,
            onSecondary          = Color(0xFF0A0C10),
            secondaryContainer   = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.38f).coerceIn(0.12f, 0.36f), 0.14f))),
            onSecondaryContainer = lerp(secondary, Color.White, 0.20f),
            tertiary             = accent,
            onTertiary           = Color(0xFF0A0C10),
            tertiaryContainer    = Color(android.graphics.Color.HSVToColor(floatArrayOf((hsv[0] + 24f) % 360f, (hsv[1] * 0.36f).coerceIn(0.10f, 0.34f), 0.15f))),
            onTertiaryContainer  = lerp(accent, Color.White, 0.22f),
            background           = bg,
            onBackground         = Color(0xFFF3F5F9),
            surface              = surfaceBg,
            onSurface            = Color(0xFFF3F5F9),
            surfaceVariant       = surfaceVar,
            onSurfaceVariant     = tintOnSurfaceVar,
            outline              = lerp(Color(0xFF424A58), primary, 0.16f),
            outlineVariant       = tintOutlineVar
        )
    }

    private fun hueToSchemeDark(hue: Float): ColorScheme = dynamicDark(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.65f, 0.82f))))

    /** 构造全字段完整、零 M3 默粉泄漏的深色主题预设。 */
    private fun presetScheme(
        primary: Color,
        secondary: Color,
        tertiary: Color,
        primaryContainer: Color,
        background: Color,
        surface: Color,
        surfaceVariant: Color
    ) = darkColorScheme(
        primary = primary,
        onPrimary = Color(0xFF0A0C10),
        primaryContainer = primaryContainer,
        onPrimaryContainer = lerp(primary, Color.White, 0.28f),
        secondary = secondary,
        onSecondary = Color(0xFF0A0C10),
        secondaryContainer = lerp(surfaceVariant, secondary, 0.14f),
        onSecondaryContainer = lerp(secondary, Color.White, 0.22f),
        tertiary = tertiary,
        onTertiary = Color(0xFF0A0C10),
        tertiaryContainer = lerp(surfaceVariant, tertiary, 0.16f),
        onTertiaryContainer = lerp(tertiary, Color.White, 0.24f),
        background = background,
        onBackground = Color(0xFFF2F4F8),
        surface = surface,
        onSurface = Color(0xFFF2F4F8),
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = lerp(Color(0xFFA7B0BE), primary, 0.10f),
        outline = lerp(Color(0xFF424A58), primary, 0.14f),
        outlineVariant = lerp(Color(0xFF282E3A), primary, 0.08f)
    )

    private fun obsidianDark() = presetScheme(
        primary = Color(0xFFE6EAF2), secondary = Color(0xFFB4BCC9), tertiary = Color(0xFF8E9BB0),
        primaryContainer = Color(0xFF1E222B), background = Color(0xFF08090C), surface = Color(0xFF0F1116), surfaceVariant = Color(0xFF171A22)
    )
    private fun midnightDark() = presetScheme(
        primary = Color(0xFF7EB8F7), secondary = Color(0xFF5698DC), tertiary = Color(0xFF58D1E8),
        primaryContainer = Color(0xFF0E2342), background = Color(0xFF060B14), surface = Color(0xFF0A1220), surfaceVariant = Color(0xFF101C30)
    )
    private fun amberDark() = presetScheme(
        primary = Color(0xFFFFB74D), secondary = Color(0xFFE29B34), tertiary = Color(0xFFF47D4A),
        primaryContainer = Color(0xFF2B1A06), background = Color(0xFF0C0905), surface = Color(0xFF140F09), surfaceVariant = Color(0xFF1D160D)
    )
    private fun roseDark() = presetScheme(
        primary = Color(0xFFF48FB1), secondary = Color(0xFFD86B92), tertiary = Color(0xFFE6A2C4),
        primaryContainer = Color(0xFF2B0D1D), background = Color(0xFF0C060A), surface = Color(0xFF140A11), surfaceVariant = Color(0xFF1E0F19)
    )
    private fun jadeDark() = presetScheme(
        primary = Color(0xFF66D1C2), secondary = Color(0xFF3FB3A4), tertiary = Color(0xFF8BE2C0),
        primaryContainer = Color(0xFF072924), background = Color(0xFF050D0C), surface = Color(0xFF091514), surfaceVariant = Color(0xFF0E1F1D)
    )
    private fun auroraDark() = presetScheme(
        primary = Color(0xFF5CE8A5), secondary = Color(0xFF3BC49E), tertiary = Color(0xFF6AD4F5),
        primaryContainer = Color(0xFF06291A), background = Color(0xFF050F0A), surface = Color(0xFF091711), surfaceVariant = Color(0xFF0F221A)
    )
    private fun violetDark() = presetScheme(
        primary = Color(0xFFD09AE8), secondary = Color(0xFFA870CC), tertiary = Color(0xFF8CA8F5),
        primaryContainer = Color(0xFF200E2E), background = Color(0xFF0A070E), surface = Color(0xFF120C18), surfaceVariant = Color(0xFF1B1324)
    )
    private fun solarDark() = presetScheme(
        primary = Color(0xFFFFE57F), secondary = Color(0xFFE0C252), tertiary = Color(0xFFFFB057),
        primaryContainer = Color(0xFF261E06), background = Color(0xFF0C0B05), surface = Color(0xFF141209), surfaceVariant = Color(0xFF1E1B0E)
    )

    private fun Color.toHsv(): FloatArray {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(this.toArgb(), hsv)
        return hsv
    }
}