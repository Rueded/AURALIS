package com.auralis.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * AURALIS 旗舰三层纯粹暗色设计系统（对标 Apple Music / Tidal / Roon ARC / Salt Player）：
 *  - Layer 0 (Content Matte): 纯粹哑光暗色分组卡，用于设置页、二级页与内容区（零玻璃折射、零白雾渐变、零冷蓝串色）；
 *  - Layer 1 (Floating Chrome): 均匀通透实时模糊悬浮层，仅用于 MiniPlayer 与全屏悬浮胶囊；
 *  - Layer 2 (Transient Modal): 全应用统一的模态底板/浮窗层，均匀深色磨砂底 + 0.5dp 均匀微光细线。
 *
 * 严格禁止任何“上半白、下半黑”垂直渐变蒙版与对角黑白渐变描边。
 */
@Immutable
data class AuralisDesignTokens(
    /** Layer 0：设置页与二级页纯净哑光暗色分组底（跟随当前主题底色提亮 5.5%，绝不串入冷蓝）。 */
    val matteCard: Color,
    /** Layer 0 内部次级嵌套块 / 弹窗内子分组底（均匀 White 5.5%，无描边）。 */
    val modalSubCard: Color,
    /** 极细 0.5dp 均匀微光分割线与发丝边。 */
    val hairline: Color,
    /** Layer 1 悬浮控制胶囊均匀细边。 */
    val chromeHairline: Color,
    /** Layer 2 模态窗（有实时背景模糊时）均匀深空磨砂底。 */
    val sheetLiveFill: Color,
    /** Layer 2 独立窗口弹窗（配合 OS ApplyDialogBlur 时）均匀深空磨砂底。 */
    val sheetWindowFill: Color,
    /** 高对比度主文字。 */
    val textPrimary: Color,
    /** 柔和次文字。 */
    val textSecondary: Color,
    /** 低调说明文字。 */
    val textMuted: Color
)

/** Vivid Apple Music red for favorited hearts across the entire app. */
val AuralisFavoriteRed = Color(0xFFFF2D55)

@Composable
fun rememberAuralisTokens(): AuralisDesignTokens {
    val cs = MaterialTheme.colorScheme
    val primary = cs.primary
    val bg = cs.background
    val surface = cs.surface
    val onSurface = cs.onSurface
    val onSurfaceVariant = cs.onSurfaceVariant
    return remember(primary, bg, surface, onSurface, onSurfaceVariant) {
        val matteBase = lerp(Color.Black, primary, 0.08f).copy(alpha = 0.24f)
        AuralisDesignTokens(
            matteCard = matteBase,
            modalSubCard = Color.White.copy(alpha = 0.055f),
            hairline = Color.White.copy(alpha = 0.09f),
            chromeHairline = Color.White.copy(alpha = 0.14f),
            sheetLiveFill = lerp(Color(0xFF12131A), primary, 0.12f).copy(alpha = 0.68f),
            sheetWindowFill = lerp(Color(0xFF15161E), primary, 0.12f).copy(alpha = 0.78f),
            textPrimary = onSurface.copy(alpha = 0.94f),
            textSecondary = onSurfaceVariant.copy(alpha = 0.80f),
            textMuted = onSurfaceVariant.copy(alpha = 0.56f)
        )
    }
}

/**
 * Layer 0 纯净哑光暗色分组容器（专用于设置页、Nearby、Network Sources、About、统计页等静态内容区）。
 * 彻底告别肥皂泡透镜折射与上半截白雾渐变。
 */
@Composable
fun AuralisGroupCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(18.dp),
    highlighted: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = rememberAuralisTokens()
    val primary = MaterialTheme.colorScheme.primary
    val fill = if (highlighted) lerp(Color.Black, primary, 0.22f).copy(alpha = 0.34f) else tokens.matteCard
    val border = if (highlighted) primary.copy(alpha = 0.34f) else tokens.hairline
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill)
            .border(0.5.dp, border, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        content = content
    )
}

/**
 * Layer 2 弹窗内部扁平子分组容器（均匀 White 5.5%，16dp 圆角，无冗余厚框，杜绝玻璃套灰框）。
 */
@Composable
fun AuralisModalGroup(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = rememberAuralisTokens()
    val primary = MaterialTheme.colorScheme.primary
    val bg by animateColorAsState(
        targetValue = if (selected) primary.copy(alpha = 0.14f) else tokens.modalSubCard,
        animationSpec = tween(180),
        label = "modalGroupBg"
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .then(
                if (selected) Modifier.border(0.75.dp, primary.copy(alpha = 0.36f), shape)
                else Modifier
            )
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        content = content
    )
}

/**
 * 统一旗舰芯片（替代全应用所有 8dp 方角原生 M3 FilterChip 与手写胶囊）：
 * 纯净圆角胶囊、无打勾跳宽、无黑白渐变描边。
 */
@Composable
fun AuralisChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingDotColor: Color? = null,
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> Color.White.copy(alpha = 0.03f)
            selected -> primary.copy(alpha = 0.20f)
            else -> Color.White.copy(alpha = 0.07f)
        },
        animationSpec = tween(180),
        label = "chipBg"
    )
    val fg by animateColorAsState(
        targetValue = when {
            !enabled -> Color.White.copy(alpha = 0.34f)
            selected -> primary
            else -> Color.White.copy(alpha = 0.84f)
        },
        animationSpec = tween(180),
        label = "chipFg"
    )
    val borderColor = if (selected && enabled) primary.copy(alpha = 0.42f) else Color.Transparent

    Box(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(CircleShape)
            .background(bg)
            .then(if (borderColor.alpha > 0f) Modifier.border(0.75.dp, borderColor, CircleShape) else Modifier)
            .semantics {
                this.role = Role.Tab
                this.selected = selected
            }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(6.5.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor)
                )
            }
            if (leadingIcon != null) {
                leadingIcon()
            }
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 统一弹簧滑块分段控制器（用于 EQ/Crossfeed、封面/歌词、最近播放/统计等切换）。
 */
@Composable
fun AuralisSegmentedTabs(
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 38.dp
) {
    if (items.isEmpty()) return
    val safeIdx = selectedIndex.coerceIn(0, items.lastIndex)
    val primary = MaterialTheme.colorScheme.primary
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), CircleShape)
            .padding(3.dp)
    ) {
        val segW = maxWidth / items.size
        val thumbOffset by animateDpAsState(
            targetValue = segW * safeIdx,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
            label = "segThumbOffset"
        )
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(segW)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(primary.copy(alpha = 0.22f))
                .border(0.75.dp, primary.copy(alpha = 0.44f), CircleShape)
        )
        Row(modifier = Modifier.fillMaxSize()) {
            items.forEachIndexed { idx, label ->
                val active = idx == safeIdx
                val fg by animateColorAsState(
                    targetValue = if (active) primary else Color.White.copy(alpha = 0.70f),
                    animationSpec = tween(180),
                    label = "segTextColor"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(idx) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

enum class AuralisButtonStyle {
    PRIMARY,
    TONAL,
    GHOST,
    DESTRUCTIVE
}

/**
 * 统一行动按钮原语（替代混杂的 Button / FilledTonalButton / OutlinedButton / TextButton）。
 */
@Composable
fun AuralisActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: AuralisButtonStyle = AuralisButtonStyle.TONAL,
    enabled: Boolean = true,
    pill: Boolean = false,
    height: Dp = 42.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    leadingIcon: (@Composable () -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = com.auralis.app.ui.theme.AuralisMotion.snappy,
        label = "actionBtnScale"
    )
    val shape = if (pill) CircleShape else RoundedCornerShape(14.dp)
    val bg = when (style) {
        AuralisButtonStyle.PRIMARY -> if (enabled) cs.primary else cs.primary.copy(alpha = 0.30f)
        AuralisButtonStyle.TONAL -> if (enabled) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.04f)
        AuralisButtonStyle.GHOST -> Color.Transparent
        AuralisButtonStyle.DESTRUCTIVE -> if (enabled) cs.error.copy(alpha = 0.16f) else cs.error.copy(alpha = 0.06f)
    }
    val fg = when (style) {
        AuralisButtonStyle.PRIMARY -> if (enabled) cs.onPrimary else cs.onPrimary.copy(alpha = 0.5f)
        AuralisButtonStyle.TONAL -> if (enabled) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.38f)
        AuralisButtonStyle.GHOST -> if (enabled) cs.primary else Color.White.copy(alpha = 0.38f)
        AuralisButtonStyle.DESTRUCTIVE -> if (enabled) cs.error else cs.error.copy(alpha = 0.40f)
    }
    val border = when (style) {
        AuralisButtonStyle.DESTRUCTIVE -> BorderStroke(0.75.dp, cs.error.copy(alpha = 0.36f))
        else -> null
    }

    Box(
        modifier = modifier
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(bg)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = ripple(bounded = true),
                onClick = onClick
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingIcon != null) {
                androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides fg) {
                    leadingIcon()
                }
            }
            Text(
                text = text,
                fontSize = 13.sp,
                fontWeight = if (style == AuralisButtonStyle.PRIMARY) FontWeight.Bold else FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 统一开关样式（消除原生灰框 M3 Switch 与自定义 Switch 混用的割裂感）。
 */
@Composable
fun AuralisSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val cs = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = cs.onPrimary,
            checkedTrackColor = cs.primary,
            checkedBorderColor = cs.primary,
            uncheckedThumbColor = Color.White.copy(alpha = 0.78f),
            uncheckedTrackColor = Color.White.copy(alpha = 0.12f),
            uncheckedBorderColor = Color.Transparent,
            disabledUncheckedThumbColor = Color.White.copy(alpha = 0.30f),
            disabledUncheckedTrackColor = Color.White.copy(alpha = 0.06f),
            disabledUncheckedBorderColor = Color.Transparent
        )
    )
}

/**
 * 统一无刻度点顺滑滑条（告别满屏密集刻度小圆点的原生 M3 Slider）。
 */
@Composable
fun AuralisSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
    enabled: Boolean = true
) {
    val primary = MaterialTheme.colorScheme.primary
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        modifier = modifier,
        colors = SliderDefaults.colors(
            thumbColor = Color.White,
            activeTrackColor = primary,
            inactiveTrackColor = Color.White.copy(alpha = 0.14f),
            activeTickColor = Color.Transparent,
            inactiveTickColor = Color.Transparent
        )
    )
}

/**
 * 统一 14dp 圆角暗底输入框（彻底消灭 4dp 尖角与割裂浮标框线的原生 OutlinedTextField）。
 */
@Composable
fun AuralisTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    label: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    singleLine: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val shape = RoundedCornerShape(14.dp)
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), shape),
        placeholder = placeholder?.let { p ->
            {
                Text(
                    text = p,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.42f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        label = label?.let { l ->
            { Text(text = l, style = MaterialTheme.typography.labelMedium) }
        },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        singleLine = singleLine,
        shape = shape,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.White.copy(alpha = 0.07f),
            unfocusedContainerColor = Color.White.copy(alpha = 0.055f),
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            focusedTextColor = Color.White.copy(alpha = 0.94f),
            unfocusedTextColor = Color.White.copy(alpha = 0.90f)
        )
    )
}
