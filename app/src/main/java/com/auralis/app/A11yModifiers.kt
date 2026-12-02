package com.auralis.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription

/**
 * 自绘 Canvas 控件与自定义按钮的 TalkBack / 无障碍语义扩展，确保进度条、滑块与开关均可被屏幕阅读器识别与调节。
 */
fun Modifier.adjustableProgressSemantics(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    stateText: (Float) -> String,
    onValueChange: (Float) -> Unit
): Modifier = semantics {
    contentDescription = label
    val clamped = value.coerceIn(range.start, range.endInclusive)
    progressBarRangeInfo = ProgressBarRangeInfo(clamped, range)
    stateDescription = stateText(clamped)
    setProgress { target ->
        onValueChange(target.coerceIn(range.start, range.endInclusive))
        true
    }
}

fun Modifier.buttonSemantics(
    label: String,
    state: String? = null
): Modifier = semantics {
    contentDescription = label
    role = Role.Button
    if (state != null) stateDescription = state
}

@Composable
fun Modifier.toggleSemantics(
    label: String,
    checked: Boolean
): Modifier {
    val state = stringResource(if (checked) R.string.a11y_state_on else R.string.a11y_state_off)
    return semantics {
        contentDescription = label
        role = Role.Switch
        stateDescription = state
    }
}
