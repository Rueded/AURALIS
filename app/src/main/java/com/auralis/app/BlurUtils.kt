package com.auralis.app

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/** 追踪当前开启的弹窗数量，让底层 Activity 画面也能配合触发实时 RenderEffect 背景虚化。 */
object GlassBackdropTracker {
    val activeDialogCount = mutableIntStateOf(0)
}

private fun findDialogWindow(view: View): Window? {
    var current: Any? = view
    while (current != null) {
        if (current is DialogWindowProvider) return current.window
        current = (current as? View)?.parent
    }
    return null
}

/**
 * 给任意 AlertDialog / Dialog / BottomSheet 窗口启用背后实时模糊（Android 12+），
 * 同时通知底层界面配合高斯模糊与透明窗口背板，确保半透明毛玻璃弹窗背后有真实景深虚化。
 */
@Composable
fun ApplyDialogBlur(radius: Int = 64) {
    val view = LocalView.current
    DisposableEffect(view) {
        GlassBackdropTracker.activeDialogCount.intValue += 1
        val window = findDialogWindow(view)
        if (window != null) {
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setDimAmount(0.18f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply { blurBehindRadius = radius }
                runCatching { window.setBackgroundBlurRadius((radius * 1.15f).toInt()) }
            }
        }
        onDispose {
            GlassBackdropTracker.activeDialogCount.intValue =
                (GlassBackdropTracker.activeDialogCount.intValue - 1).coerceAtLeast(0)
        }
    }
}
