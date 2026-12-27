package com.auralis.app

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 旗舰双层悬浮磨砂玻璃分级（严格仅用于悬浮控制层与模态浮窗层，严禁用于静态设置/表单列表）：
 *  - [CLEAR]：悬浮于滚动曲库或全屏极光之上的控制/导航胶囊（MiniPlayer、全屏顶底控制键）。
 *  - [REGULAR]：悬浮于播放器之上的高可读性模态底板与侧栏（全部 11 个浮窗、播放队列）。
 */
enum class AuralisGlassTier {
    CLEAR,
    REGULAR
}

/**
 * 实时背景采样容器：由根页面（全屏播放器 / 主页）把底层背景或滚动曲库录制进 [GraphicsLayer]，
 * 上层悬浮控件通过 [Modifier.auralisLiquidGlass] 在独立子层上持久持有 RenderEffect 实现 120fps 真模糊。
 */
@Immutable
class AuralisBackdropState(
    val layer: GraphicsLayer
) {
    var rootOrigin by mutableStateOf(Offset.Zero)
    internal var isRecording: Boolean = false
}

val LocalAuralisBackdrop = compositionLocalOf<AuralisBackdropState?> { null }

/**
 * Android 13+ (API 33+) 极简 Apple Vibrancy 着色器：
 * 在高斯模糊后轻度提振底层色彩饱和度（避免模糊发灰），彻底移除会制造“塑料黑白渐变/肥皂泡白边”的假高光与强色散。
 */
private const val AGSL_FROSTED_VIBRANCY_SRC = """
uniform shader content;
uniform float uVibrancy;

half4 main(float2 fragCoord) {
    half4 c = content.eval(fragCoord);
    float3 rgb = float3(c.rgb);
    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    rgb = mix(float3(luma), rgb, uVibrancy);
    return half4(half3(clamp(rgb, 0.0, 1.0)), c.a);
}
"""

/**
 * 纯净均匀磨砂玻璃 Token（零顶部白雾渐变、零对角黑白渐变框，全表面色温均匀克制）。
 */
@Immutable
data class LiquidGlassTokens(
    val fill: Color,
    val liveBackdropFill: Color,
    val selectedFill: Color,
    val borderBrush: Brush,
    val borderColor: Color,
    val selectedBorderColor: Color,
    val highlightTop: Color,
    val content: Color,
    val blurRadiusDp: Dp
)

@Composable
fun rememberLiquidGlassTokens(
    tier: AuralisGlassTier = AuralisGlassTier.CLEAR,
    vividBackdrop: Boolean = LocalVividBackground.current
): LiquidGlassTokens {
    val primary = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    return remember(tier, vividBackdrop, primary, surface) {
        // 全表面 100% 均匀的通透主题融合磨砂（零黑白渐变，随封面/主题色自然通透）
        val neutralObsidian = Color(0xFF12141C)
        val tintedDark = lerp(neutralObsidian, primary, 0.14f)

        val clearFallback = tintedDark.copy(alpha = if (vividBackdrop) 0.28f else 0.42f)
        val clearLive = tintedDark.copy(alpha = if (vividBackdrop) 0.20f else 0.34f)

        val regularDialog = lerp(Color(0xFF15161E), primary, 0.12f).copy(alpha = 0.78f)
        val regularLive = lerp(Color(0xFF12141C), primary, 0.15f).copy(alpha = if (vividBackdrop) 0.34f else 0.48f)

        val fill = if (tier == AuralisGlassTier.CLEAR) clearFallback else regularDialog
        val liveBackdropFill = if (tier == AuralisGlassTier.CLEAR) clearLive else regularLive
        val selectedFill = if (tier == AuralisGlassTier.CLEAR) {
            primary.copy(alpha = 0.24f)
        } else {
            lerp(Color(0xFF1B1E28), primary, 0.22f).copy(alpha = 0.74f)
        }

        val uniformBorder = Color.White.copy(alpha = if (tier == AuralisGlassTier.CLEAR) 0.14f else 0.12f)
        LiquidGlassTokens(
            fill = fill,
            liveBackdropFill = liveBackdropFill,
            selectedFill = selectedFill,
            borderBrush = SolidColor(uniformBorder),
            borderColor = uniformBorder,
            selectedBorderColor = primary.copy(alpha = 0.48f),
            // 彻底清零顶部白雾渐变（Transparent），拒绝黑白渐变按钮/窗口
            highlightTop = Color.Transparent,
            content = Color.White.copy(alpha = 0.94f),
            blurRadiusDp = if (tier == AuralisGlassTier.CLEAR) 24.dp else 34.dp
        )
    }
}

/**
 * 标记该节点为悬浮磨砂玻璃的实时背景源：把当前容器绘制同步录制到 [backdropState.layer]。
 */
fun Modifier.auralisBackdropSource(backdropState: AuralisBackdropState): Modifier = this
    .onGloballyPositioned { coords ->
        backdropState.rootOrigin = coords.positionInRoot()
    }
    .drawWithContent {
        backdropState.isRecording = true
        try {
            backdropState.layer.record {
                this@drawWithContent.drawContent()
            }
        } finally {
            backdropState.isRecording = false
        }
        drawLayer(backdropState.layer)
    }

private data class CachedGlassEffectKey(
    val recW: Int,
    val recH: Int,
    val blurPx: Int,
    val tier: AuralisGlassTier
)

/**
 * 旗舰均匀实时模糊磨砂材质修饰器（Apple Music / Salt Player 范式）：
 *  - 为每个悬浮控件分配独立 [rememberGraphicsLayer] 子采样层并外扩 `padPx` 边距，消除模糊黑边；
 *  - RenderEffect 持久缓存挂在子层上，120fps 零每帧重分配；
 *  - 纯净均匀的高斯模糊 + 轻度 Apple Vibrancy（1.20× / 1.12×）+ 均匀深色晶釉 + 0.5dp 均匀发丝细边；
 *  - 零顶部白雾渐变、零对角黑白框、零边缘肥皂泡扭曲。
 */
fun Modifier.auralisLiquidGlass(
    shape: Shape = RoundedCornerShape(20.dp),
    tier: AuralisGlassTier = AuralisGlassTier.CLEAR,
    selected: Boolean = false,
    tintOverride: Color? = null,
    borderWidth: Dp = 0.5.dp
): Modifier = composed {
    val tokens = rememberLiquidGlassTokens(tier = tier)
    val backdrop = LocalAuralisBackdrop.current
    var myOrigin by remember { mutableStateOf(Offset.Zero) }
    val liveFillColor = tintOverride ?: if (selected) tokens.selectedFill else tokens.liveBackdropFill
    val fallbackFillColor = tintOverride ?: if (selected) tokens.selectedFill else tokens.fill
    val borderBrush = if (selected) SolidColor(tokens.selectedBorderColor) else tokens.borderBrush

    val blurModifier = if (backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val density = LocalDensity.current
        val blurPx = with(density) { tokens.blurRadiusDp.toPx() }
        val sampleLayer = rememberGraphicsLayer()
        val vibrancyShader = remember {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { RuntimeShader(AGSL_FROSTED_VIBRANCY_SRC) }.getOrNull()
            } else null
        }
        val effectCache = remember {
            object {
                var key: CachedGlassEffectKey? = null
            }
        }
        Modifier
            .onGloballyPositioned { coords -> myOrigin = coords.positionInRoot() }
            .drawWithContent {
                val w = size.width.roundToInt().coerceAtLeast(1)
                val h = size.height.roundToInt().coerceAtLeast(1)
                val outline = shape.createOutline(size, layoutDirection, this)
                val path = Path().apply {
                    when (outline) {
                        is Outline.Rectangle -> addRect(outline.rect)
                        is Outline.Rounded -> addRoundRect(outline.roundRect)
                        is Outline.Generic -> addPath(outline.path)
                    }
                }
                clipPath(path) {
                    val canSample = !backdrop.isRecording &&
                        backdrop.layer.size.width > 0 &&
                        backdrop.layer.size.height > 0
                    if (canSample) {
                        val padPx = min(blurPx.roundToInt(), 42).coerceAtLeast(8)
                        val recW = w + padPx * 2
                        val recH = h + padPx * 2
                        val dx = backdrop.rootOrigin.x - myOrigin.x
                        val dy = backdrop.rootOrigin.y - myOrigin.y

                        sampleLayer.record(size = IntSize(recW, recH)) {
                            translate(left = dx + padPx, top = dy + padPx) {
                                drawLayer(backdrop.layer)
                            }
                        }

                        val nextKey = CachedGlassEffectKey(
                            recW = recW,
                            recH = recH,
                            blurPx = blurPx.roundToInt(),
                            tier = tier
                        )
                        if (effectCache.key != nextKey) {
                            effectCache.key = nextKey
                            val blurEffect = RenderEffect.createBlurEffect(
                                blurPx, blurPx, Shader.TileMode.CLAMP
                            )
                            val combinedEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && vibrancyShader != null) {
                                vibrancyShader.setFloatUniform(
                                    "uVibrancy",
                                    if (tier == AuralisGlassTier.CLEAR) 1.20f else 1.12f
                                )
                                RenderEffect.createChainEffect(
                                    RenderEffect.createRuntimeShaderEffect(vibrancyShader, "content"),
                                    blurEffect
                                )
                            } else blurEffect
                            sampleLayer.renderEffect = combinedEffect.asComposeRenderEffect()
                        }

                        translate(left = -padPx.toFloat(), top = -padPx.toFloat()) {
                            drawLayer(sampleLayer)
                        }
                        drawRect(liveFillColor)
                    } else {
                        drawRect(fallbackFillColor)
                    }
                }
                drawContent()
            }
    } else {
        Modifier
            .clip(shape)
            .background(fallbackFillColor)
    }

    this
        .clip(shape)
        .then(blurModifier)
        .border(BorderStroke(borderWidth, borderBrush), shape)
}

/**
 * 旗舰级 48dp 热区圆形悬浮磨砂按键（全屏悬浮控制专用）。
 */
@Composable
fun AuralisGlassIconButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    visualSize: Dp = 42.dp,
    touchSize: Dp = 48.dp,
    selected: Boolean = false,
    tier: AuralisGlassTier = AuralisGlassTier.CLEAR,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = com.auralis.app.ui.theme.AuralisMotion.snappy,
        label = "glassBtnScale"
    )
    Box(
        modifier = modifier
            .size(touchSize)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            }
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = false, radius = touchSize / 2f),
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .auralisLiquidGlass(shape = CircleShape, tier = tier, selected = selected),
            contentAlignment = Alignment.Center
        ) {
            content()
        }
    }
}

/**
 * 顶栏无框极简线性图标按钮（网易云 / 椒盐音乐 / Apple Music 级克制质感）：
 * 视觉为纯净 20dp 无框线性图标，隐形触控热区保持 44dp。
 */
@Composable
fun AuralisMinimalIconButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    touchSize: Dp = 44.dp,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.86f else 1f,
        animationSpec = com.auralis.app.ui.theme.AuralisMotion.snappy,
        label = "minimalBtnScale"
    )
    Box(
        modifier = modifier
            .size(touchSize)
            .semantics {
                this.contentDescription = contentDescription
                this.role = Role.Button
            }
            .clickable(
                interactionSource = interaction,
                indication = ripple(bounded = false, radius = 20.dp),
                onClick = onClick
            )
            .graphicsLayer { scaleX = scale; scaleY = scale },
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
