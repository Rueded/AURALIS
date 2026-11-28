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
        val hsv = rawPrimary.toHsv()
        val rawSecondary = palette?.secondary ?: Color(android.graphics.Color.HSVToColor(floatArrayOf((hsv[0] + 30f) % 360f, hsv[1] * 0.65f, hsv[2] * 0.75f)))
        val rawAccent = palette?.accent ?: Color(android.graphics.Color.HSVToColor(floatArrayOf((hsv[0] + 60f) % 360f, hsv[1] * 0.5f, hsv[2] * 0.8f)))

        // 深色模式下，主色/辅色大量用来画文字和图标（歌名、MB、搜索键、标题……），
        // 必须在深色背景上看得清；深蓝色这类感知亮度低的封面色在这里会被提亮。
        // 背景/容器仍然用原始色相生成，不受影响。
        val surfaceBg = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], 0.07f, 0.08f)))
        val primary   = rawPrimary.ensureContrastOn(surfaceBg, 6.0f)   // MB 文字还会再叠 75% 透明度，所以要求高一点
        val secondary = rawSecondary.ensureContrastOn(surfaceBg, 4.5f)
        val accent    = rawAccent.ensureContrastOn(surfaceBg, 4.5f)

        return darkColorScheme(
            primary             = primary,
            onPrimary           = Color(0xFF0D0D0D),
            primaryContainer    = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], hsv[1] * 0.4f, (hsv[2] * 0.20f).coerceAtMost(0.18f)))),
            onPrimaryContainer  = primary.copy(alpha = 0.9f),
            secondary           = secondary,
            onSecondary         = Color(0xFF0D0D0D),
            secondaryContainer  = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], hsv[1] * 0.35f, 0.12f))),
            onSecondaryContainer = secondary.copy(alpha = 0.85f),
            tertiary            = accent,
            background          = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], 0.08f, 0.05f))),
            surface             = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], 0.07f, 0.08f))),
            surfaceVariant      = Color(android.graphics.Color.HSVToColor(floatArrayOf(hsv[0], 0.06f, 0.12f))),
        )
    }

    private fun hueToSchemeDark(hue: Float): ColorScheme = dynamicDark(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.65f, 0.82f))))

    private fun obsidianDark() = darkColorScheme(primary = Color(0xFFE2E2E2), primaryContainer = Color(0xFF1E1E1E), secondary = Color(0xFFAAAAAA), background = Color(0xFF080808), surface = Color(0xFF0F0F0F), surfaceVariant = Color(0xFF161616))
    private fun midnightDark() = darkColorScheme(primary = Color(0xFF7EB8F7), primaryContainer = Color(0xFF0D2040), secondary = Color(0xFF5B9BD5), background = Color(0xFF060C14), surface = Color(0xFF0A1220), surfaceVariant = Color(0xFF0E1A2C))
    private fun amberDark() = darkColorScheme(primary = Color(0xFFFFB74D), primaryContainer = Color(0xFF2A1800), secondary = Color(0xFFDD9930), background = Color(0xFF0C0804), surface = Color(0xFF121008), surfaceVariant = Color(0xFF1A150A))
    private fun roseDark() = darkColorScheme(primary = Color(0xFFF48FB1), primaryContainer = Color(0xFF280018), secondary = Color(0xFFCC6688), background = Color(0xFF0C0508), surface = Color(0xFF130810), surfaceVariant = Color(0xFF1A0C16))
    private fun jadeDark() = darkColorScheme(primary = Color(0xFF80CBC4), primaryContainer = Color(0xFF062820), secondary = Color(0xFF4DB6AC), background = Color(0xFF040D0C), surface = Color(0xFF081412), surfaceVariant = Color(0xFF0C1C1A))
    private fun auroraDark() = darkColorScheme(primary = Color(0xFF69F0AE), primaryContainer = Color(0xFF052818), secondary = Color(0xFF40C4AA), background = Color(0xFF04100A), surface = Color(0xFF081810), surfaceVariant = Color(0xFF0C2018))
    private fun violetDark() = darkColorScheme(primary = Color(0xFFCE93D8), primaryContainer = Color(0xFF1E0028), secondary = Color(0xFFAB67B8), background = Color(0xFF0A060C), surface = Color(0xFF110A14), surfaceVariant = Color(0xFF18101C))
    private fun solarDark() = darkColorScheme(primary = Color(0xFFFFF176), primaryContainer = Color(0xFF201800), secondary = Color(0xFFDDCC44), background = Color(0xFF0C0C04), surface = Color(0xFF141408), surfaceVariant = Color(0xFF1C1C0C))

    private fun Color.toHsv(): FloatArray {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(this.toArgb(), hsv)
        return hsv
    }
}