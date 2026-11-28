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
 * 封面取色（全 App 唯一的一份实现）。
 *
 * 和旧版的区别：
 *  - 取样固定为 96×96 ARGB_8888，不管来源是列表里的 RGB_565 小图还是全屏高清图，同一张封面永远得到同一组颜色；
 *  - 按色相分 36 个桶，桶的权重 = 面积 × 画面中心加权 ×（0.35 + 饱和度）——面积仍是基础，但鲜艳的颜色更容易胜出；
 *  - 取最多 3 个互相错开的色相（主 / 辅 / 第三色），不再只有"几个颜色"，并生成 8 色色板；
 *  - "装饰色"保持鲜艳（饱和度 ≥ 0.6、明度 ≥ 0.66），文字用色不在这里处理——
 *    文字色用同一个色相、另外调明度（见 ensureReadableOnDark），所以既鲜艳又清楚。
 */
object CoverColorExtractor {

    private const val SIZE = 96
    private const val BINS = 36

    /** @param seed 黑白 / 灰调封面没有色相可取时，用它（通常是歌曲路径的 hashCode）决定一个稳定的色相，每首歌各不相同。 */
    fun extract(src: Bitmap, seed: Int = 0): AlbumPalette {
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
        var rSum = 0.0; var gSum = 0.0; var bSum = 0.0; var n = 0
        var colorfulWeight = 0.0
        val hsv = FloatArray(3)

        for (y in 0 until h) for (x in 0 until w) {
            val p = px[y * w + x]
            if ((p ushr 24) < 128) continue
            rSum += android.graphics.Color.red(p); gSum += android.graphics.Color.green(p); bSum += android.graphics.Color.blue(p); n++
            android.graphics.Color.colorToHSV(p, hsv)
            val s = hsv[1]; val v = hsv[2]
            if (v < 0.14f) continue            // 近乎纯黑
            if (s < 0.18f) continue            // 灰 / 白：只参与"无彩色封面"的回退
            val cx = (x - w / 2f) / w
            val cy = (y - h / 2f) / h
            val centre = 1.0 - 0.6 * min(1.0, hypot(cx.toDouble(), cy.toDouble()) * 1.4)
            val wgt = centre * (0.35 + s)
            val bin = (hsv[0] / (360f / BINS)).toInt().coerceIn(0, BINS - 1)
            val rad = Math.toRadians(hsv[0].toDouble())
            binW[bin] += wgt; binS[bin] += s * wgt; binV[bin] += v * wgt
            binSin[bin] += sin(rad) * wgt; binCos[bin] += cos(rad) * wgt
            colorfulWeight += wgt
        }

        // 平滑后的桶得分，选出互相错开 ≥ 40° 的最多 3 个峰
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
            if (best < 0 || bestScore < topScore * 0.10) return@repeat
            var sinS = 0.0; var cosS = 0.0; var ws = 0.0; var ss = 0.0; var vs = 0.0
            for (d in -1..1) {
                val b = (best + d + BINS) % BINS
                sinS += binSin[b]; cosS += binCos[b]; ws += binW[b]; ss += binS[b]; vs += binV[b]
            }
            if (ws <= 0.0) return@repeat
            val hue = ((Math.toDegrees(atan2(sinS, cosS)) + 360.0) % 360.0).toFloat()
            peaks.add(Peak(hue, (ss / ws).toFloat(), (vs / ws).toFloat(), bestScore))
            // 把这个色相两侧各 40° 的桶标记为已占用
            for (d in -4..4) taken[(best + d + BINS) % BINS] = true
        }

        val mono = peaks.isEmpty() || colorfulWeight < w * h * 0.03
        fun hsvColor(hh: Float, ss: Float, vv: Float) =
            Color(android.graphics.Color.HSVToColor(floatArrayOf(((hh % 360f) + 360f) % 360f, ss.coerceIn(0f, 1f), vv.coerceIn(0f, 1f))))

        val primary: Color
        val secondary: Color
        val tertiary: Color
        val background: Color
        val accent: Color
        val swatches: List<Color>

        if (mono) {
            // 黑白 / 灰调封面本身没有色相（灰色的平均色相恒为 0°，旧版因此全部染成红色）。
            // 这里用 seed 生成一个稳定的色相，再配上相隔 55° 的两个邻近色：每首歌有自己的颜色，而且有 3 个色相。
            val hh = (((seed.toLong() and 0x7fffffffL) % 360L).toFloat())
            primary = hsvColor(hh, 0.50f, 0.86f)
            secondary = hsvColor(hh + 55f, 0.46f, 0.80f)
            tertiary = hsvColor(hh - 55f, 0.42f, 0.88f)
            background = hsvColor(hh, 0.35f, 0.20f)
            accent = hsvColor(hh, 0.22f, 0.97f)
            swatches = listOf(primary, secondary, tertiary, accent, hsvColor(hh + 110f, 0.40f, 0.80f), hsvColor(hh, 0.55f, 0.55f), background, hsvColor(hh + 55f, 0.35f, 0.35f))
        } else {
            val p0 = peaks[0]
            val p1 = peaks.getOrNull(1)
            val p2 = peaks.getOrNull(2)
            // 蓝 / 紫在深色背景上"看起来更暗"，明度下限抬高一点，进度条、描边才不会糊进背景
            fun vividOf(p: Peak) = hsvColor(
                p.hue, max(p.sat, 0.60f).coerceAtMost(0.95f),
                p.value.coerceIn(if (p.hue in 200f..285f) 0.78f else 0.66f, 0.95f)
            )
            primary = vividOf(p0)
            secondary = if (p1 != null) vividOf(p1) else hsvColor(p0.hue + 28f, max(p0.sat * 0.85f, 0.55f), 0.80f)
            tertiary = if (p2 != null) vividOf(p2) else hsvColor(p0.hue - 32f, max(p0.sat * 0.8f, 0.5f), 0.86f)
            background = hsvColor(p0.hue, max(p0.sat * 0.7f, 0.45f), 0.20f)
            accent = hsvColor(p0.hue, 0.32f, 0.97f)
            swatches = listOf(
                primary, secondary, tertiary, accent,
                hsvColor(p0.hue, max(p0.sat, 0.70f), 0.76f),
                hsvColor(p0.hue, max(p0.sat, 0.75f), 0.46f),
                background,
                hsvColor((p1?.hue ?: p0.hue + 28f), max((p1?.sat ?: p0.sat) , 0.6f), 0.42f)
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
