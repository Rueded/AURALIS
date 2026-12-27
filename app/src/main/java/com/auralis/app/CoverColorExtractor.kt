package com.auralis.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 封面取色引擎 v2（宽色域 + 真实黑白/单色感知）：
 *  - 固定 96×96 ARGB_8888 采样，确保列表与全屏得到完全一致的色板；
 *  - 真实彩色面积占比 < 6% 时判定为无彩色/黑白封面：
 *      · 暗黑/炭灰封面 → 曜石石墨 + 铂金冷光（Obsidian Graphite）
 *      · 纯白/浅灰封面 → 珍珠银灰 + 优雅深烟灰压底（Pearl Silver）
 *      绝不再用 hashCode 瞎编彩虹色，也不会被 2% 的小角标劫持整屏变霓虹！
 *  - 彩色封面保留真实的色相深度（午夜深蓝、波尔多酒红、森林墨绿、琥珀焦糖、靛紫、奶油粉），
 *    不再粗暴压成同质化霓虹环；纯单色封面使用同色系明暗纵深（Monochromatic Depth）而非强加 ±30° 杂色。
 */
object CoverColorExtractor {

    private const val SIZE = 96
    private const val BINS = 36

    fun extract(src: Bitmap, @Suppress("UNUSED_PARAMETER") seed: Int = 0): AlbumPalette {
        val bmp = prepare(src)
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        val binW = DoubleArray(BINS)
        val binS = DoubleArray(BINS)
        val binV = DoubleArray(BINS)
        val binSin = DoubleArray(BINS)
        val binCos = DoubleArray(BINS)
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var lumaSum = 0.0
        var n = 0
        var colorfulPixels = 0
        val hsv = FloatArray(3)

        for (y in 0 until h) for (x in 0 until w) {
            val p = px[y * w + x]
            if ((p ushr 24) < 128) continue
            val r = android.graphics.Color.red(p)
            val g = android.graphics.Color.green(p)
            val b = android.graphics.Color.blue(p)
            rSum += r; gSum += g; bSum += b
            lumaSum += (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            n++
            android.graphics.Color.colorToHSV(p, hsv)
            val s = hsv[1]
            val v = hsv[2]
            if (v < 0.12f) continue            // 近乎纯黑
            if (s < 0.16f) continue            // 灰 / 白
            colorfulPixels++
            val cx = (x - w / 2f) / w
            val cy = (y - h / 2f) / h
            val centre = 1.0 - 0.55 * min(1.0, hypot(cx.toDouble(), cy.toDouble()) * 1.35)
            // 平衡面积与鲜艳度，保留柔和莫兰迪色和深沉色相，不再只偏向高饱和霓虹像素
            val wgt = centre * (0.45 + s * 0.85) * (0.45 + v * 0.55)
            val bin = (hsv[0] / (360f / BINS)).toInt().coerceIn(0, BINS - 1)
            val rad = Math.toRadians(hsv[0].toDouble())
            binW[bin] += wgt
            binS[bin] += s * wgt
            binV[bin] += v * wgt
            binSin[bin] += sin(rad) * wgt
            binCos[bin] += cos(rad) * wgt
        }

        // 平滑后的桶得分，选出互相错开 ≥ 35° 的最多 3 个峰
        val score = DoubleArray(BINS) { b ->
            binW[(b + BINS - 1) % BINS] * 0.5 + binW[b] + binW[(b + 1) % BINS] * 0.5
        }
        data class Peak(val hue: Float, val sat: Float, val value: Float, val score: Double)
        val peaks = ArrayList<Peak>(3)
        val taken = BooleanArray(BINS)
        val topScore = score.maxOrNull() ?: 0.0
        repeat(3) {
            var best = -1; var bestScore = 0.0
            for (b in 0 until BINS) if (!taken[b] && score[b] > bestScore) { bestScore = score[b]; best = b }
            if (best < 0 || bestScore < topScore * 0.14) return@repeat
            var sinS = 0.0; var cosS = 0.0; var ws = 0.0; var ss = 0.0; var vs = 0.0
            for (d in -1..1) {
                val b = (best + d + BINS) % BINS
                sinS += binSin[b]; cosS += binCos[b]; ws += binW[b]; ss += binS[b]; vs += binV[b]
            }
            if (ws <= 0.0) return@repeat
            val hue = ((Math.toDegrees(atan2(sinS, cosS)) + 360.0) % 360.0).toFloat()
            peaks.add(Peak(hue, (ss / ws).toFloat(), (vs / ws).toFloat(), bestScore))
            for (d in -3..3) taken[(best + d + BINS) % BINS] = true
        }

        val colorfulRatio = if (n > 0) colorfulPixels.toDouble() / n else 0.0
        val avgLuma = if (n > 0) (lumaSum / n).toFloat() else 0.25f
        val avgR = if (n > 0) (rSum / n).toFloat() else 40f
        val avgG = if (n > 0) (gSum / n).toFloat() else 42f
        val avgB = if (n > 0) (bSum / n).toFloat() else 48f
        val avgWarmth = (avgR - avgB) / 255f // >0 偏暖象牙，<0 偏冷铂金

        // 严格判定无彩色封面：真实彩色像素占比 < 6% 视为黑白/纯灰，杜绝小角标劫持整屏
        val mono = peaks.isEmpty() || colorfulRatio < 0.06
        fun hsvColor(hh: Float, ss: Float, vv: Float) =
            Color(android.graphics.Color.HSVToColor(floatArrayOf(((hh % 360f) + 360f) % 360f, ss.coerceIn(0f, 1f), vv.coerceIn(0f, 1f))))

        val primary: Color
        val secondary: Color
        val tertiary: Color
        val background: Color
        val accent: Color
        val swatches: List<Color>

        if (mono) {
            // 黑白/灰调封面：保留真实明暗与细微冷暖倾向，构建高级曜石石墨或珍珠银灰质感
            val subtleHue = if (avgWarmth > 0.02f) 34f else 218f
            val subtleSat = if (abs(avgWarmth) > 0.02f) 0.08f else 0.07f
            if (avgLuma >= 0.48f) {
                // 明亮白/浅灰封面 -> Pearl Silver（柔和深银灰压底，确保全屏白色歌词/控件清晰高级）
                primary = hsvColor(subtleHue, subtleSat, 0.72f)
                secondary = hsvColor(subtleHue + 8f, subtleSat * 1.15f, 0.56f)
                tertiary = hsvColor(subtleHue - 10f, subtleSat * 0.9f, 0.84f)
                background = hsvColor(subtleHue, subtleSat * 1.2f, 0.22f)
                accent = hsvColor(subtleHue, subtleSat * 0.6f, 0.92f)
                swatches = listOf(
                    primary, secondary, tertiary, accent,
                    hsvColor(subtleHue, subtleSat, 0.44f),
                    hsvColor(subtleHue, subtleSat, 0.30f),
                    background,
                    hsvColor(subtleHue, subtleSat, 0.16f)
                )
            } else {
                // 暗黑/炭灰封面 -> Obsidian Graphite（深邃曜石炭黑 + 银灰冷光层次）
                primary = hsvColor(subtleHue, subtleSat * 1.1f, 0.38f)
                secondary = hsvColor(subtleHue + 10f, subtleSat * 1.3f, 0.26f)
                tertiary = hsvColor(subtleHue - 8f, subtleSat * 0.85f, 0.54f)
                background = hsvColor(subtleHue, subtleSat * 1.2f, 0.10f)
                accent = hsvColor(subtleHue, subtleSat * 0.7f, 0.78f)
                swatches = listOf(
                    primary, secondary, tertiary, accent,
                    hsvColor(subtleHue, subtleSat, 0.30f),
                    hsvColor(subtleHue, subtleSat, 0.18f),
                    background,
                    hsvColor(subtleHue, subtleSat, 0.12f)
                )
            }
        } else {
            val p0 = peaks[0]
            val p1 = peaks.getOrNull(1)
            val p2 = peaks.getOrNull(2)

            // 宽色域保真映射：保留封面原本的深沉/浓郁/清透性格，不强行压成同一圈高亮霓虹色
            fun richColorOf(p: Peak, isPrimary: Boolean = false): Color {
                val isBlueViolet = p.hue in 205f..280f
                val targetS = p.sat.coerceIn(0.28f, 0.92f)
                val minV = when {
                    isPrimary && isBlueViolet -> 0.46f
                    isPrimary -> 0.38f
                    isBlueViolet -> 0.36f
                    else -> 0.30f
                }
                val targetV = p.value.coerceIn(minV, 0.88f)
                return hsvColor(p.hue, targetS, targetV)
            }

            primary = richColorOf(p0, isPrimary = true)
            if (p1 != null) {
                secondary = richColorOf(p1)
                tertiary = if (p2 != null) richColorOf(p2)
                else hsvColor(p0.hue + 14f, (p0.sat * 0.82f).coerceIn(0.24f, 0.86f), (p0.value * 1.12f).coerceIn(0.45f, 0.88f))
            } else {
                // 纯单色封面：用同色系深浅纵深 + 极微色温偏移，绝不瞎加 ±30° 杂色
                secondary = hsvColor(p0.hue + 8f, (p0.sat * 0.92f).coerceIn(0.26f, 0.90f), (p0.value * 0.68f).coerceIn(0.24f, 0.72f))
                tertiary = hsvColor(p0.hue - 8f, (p0.sat * 0.75f).coerceIn(0.22f, 0.82f), (p0.value * 1.18f).coerceIn(0.52f, 0.90f))
            }
            background = hsvColor(p0.hue, (p0.sat * 0.78f).coerceIn(0.22f, 0.78f), (p0.value * 0.32f).coerceIn(0.11f, 0.24f))
            // 保持带色相的饱满 accent，使 HORIZON / STARDUST 也能呈现丰富唱片色彩而非近乎纯白
            accent = hsvColor(
                p1?.hue ?: p0.hue,
                (max(p0.sat, 0.48f) * 0.88f).coerceIn(0.42f, 0.82f),
                0.90f
            )
            swatches = listOf(
                primary,
                secondary,
                tertiary,
                accent,
                hsvColor(p0.hue, (p0.sat * 0.95f).coerceIn(0.28f, 0.90f), (p0.value * 0.82f).coerceIn(0.32f, 0.78f)),
                hsvColor(p0.hue, (p0.sat * 0.85f).coerceIn(0.25f, 0.85f), (p0.value * 0.46f).coerceIn(0.18f, 0.46f)),
                background,
                hsvColor(p1?.hue ?: (p0.hue + 10f), ((p1?.sat ?: p0.sat) * 0.82f).coerceIn(0.24f, 0.80f), 0.36f)
            )
        }
        return AlbumPalette(
            primary = primary, secondary = secondary, background = background, accent = accent,
            tertiary = tertiary, swatches = swatches, isMonochrome = mono
        )
    }

    /**
     * 没有封面时的"兜底渐变封面"也要驱动主题色：由它的 3 个颜色（深 / 浅 / 深）生成同样结构的色板，
     * 这样没有封面的歌切歌时，背景和各种强调色照样跟着变。
     */
    fun fromColors(colors: List<Color>): AlbumPalette {
        fun boost(c: Color, v: Float): Color {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(c.toArgb(), hsv)
            hsv[1] = hsv[1].coerceIn(0.55f, 0.92f); hsv[2] = v
            return Color(android.graphics.Color.HSVToColor(hsv))
        }
        val c0 = colors.getOrElse(0) { Color(0xFF3A3F6B) }
        val c1 = colors.getOrElse(1) { Color(0xFFB6A6E0) }
        val c2 = colors.getOrElse(2) { Color(0xFF3F6B5E) }
        val primary = boost(c1, 0.84f)
        val secondary = boost(c2, 0.80f)
        val tertiary = boost(c0, 0.82f)
        val bg = boost(c0, 0.22f)
        val accent = Color(android.graphics.Color.HSVToColor(FloatArray(3).also {
            android.graphics.Color.colorToHSV(primary.toArgb(), it); it[1] = 0.30f; it[2] = 0.97f
        }))
        return AlbumPalette(
            primary = primary, secondary = secondary, background = bg, accent = accent, tertiary = tertiary,
            swatches = listOf(primary, secondary, tertiary, accent, boost(c1, 0.72f), boost(c1, 0.46f), bg, boost(c2, 0.40f)),
            isMonochrome = false
        )
    }

    private fun prepare(src: Bitmap): Bitmap {
        val base = if (src.config == Bitmap.Config.ARGB_8888 || src.config == null) src
                   else src.copy(Bitmap.Config.ARGB_8888, false) ?: src
        return if (base.width == SIZE && base.height == SIZE) base
               else Bitmap.createScaledBitmap(base, SIZE, SIZE, true)
    }
}
