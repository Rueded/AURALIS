package com.auralis.app

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

object AuralisWidgetState {
    var coverBitmap: Bitmap? = null
}

private val KEY_TITLE = stringPreferencesKey("title")
private val KEY_ARTIST = stringPreferencesKey("artist")
private val KEY_IS_PLAYING = booleanPreferencesKey("is_playing")
private val KEY_HAS_SESSION = booleanPreferencesKey("has_active_session")
private val KEY_IS_FAVORITE = booleanPreferencesKey("is_favorite")
private val KEY_IS_SHUFFLE = booleanPreferencesKey("is_shuffle")
private val KEY_QUALITY_LABEL = stringPreferencesKey("quality_label")
private val KEY_COVER_PATH = stringPreferencesKey("cover_path")
private val KEY_COVER_VERSION = longPreferencesKey("cover_version")
private val KEY_BG_COLOR = intPreferencesKey("bg_color")
private val KEY_ACCENT_COLOR = intPreferencesKey("accent_color")

object AuralisWidgetUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun requestUpdate(
        context: Context,
        title: String,
        artist: String,
        isPlaying: Boolean,
        hasActiveSession: Boolean,
        isFavorite: Boolean = false,
        isShuffle: Boolean = false,
        qualityLabel: String = "",
        coverPath: String = "",
        coverVersion: Long = 0L,
        bgColorArgb: Int = 0,
        accentColorArgb: Int = 0
    ) {
        scope.launch {
            try {
                val manager = GlanceAppWidgetManager(context)
                val ids = manager.getGlanceIds(AuralisWidget::class.java)
                ids.forEach { id ->
                    updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
                        prefs.toMutablePreferences().apply {
                            this[KEY_TITLE] = title
                            this[KEY_ARTIST] = artist
                            this[KEY_IS_PLAYING] = isPlaying
                            this[KEY_HAS_SESSION] = hasActiveSession
                            this[KEY_IS_FAVORITE] = isFavorite
                            this[KEY_IS_SHUFFLE] = isShuffle
                            this[KEY_QUALITY_LABEL] = qualityLabel
                            this[KEY_COVER_PATH] = coverPath
                            this[KEY_COVER_VERSION] = coverVersion
                            this[KEY_BG_COLOR] = bgColorArgb
                            this[KEY_ACCENT_COLOR] = accentColorArgb
                        }
                    }
                    AuralisWidget().update(context, id)
                }
            } catch (e: Exception) {
                android.util.Log.w("AuralisWidget", "小组件刷新失败: ${e.message}")
            }
        }
    }
}

class AuralisWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AuralisWidget()
}

private val WIDGET_SIZE_TINY = DpSize(180.dp, 40.dp)
private val WIDGET_SIZE_SMALL = DpSize(250.dp, 60.dp)
private val WIDGET_SIZE_MEDIUM = DpSize(280.dp, 90.dp)
private val WIDGET_SIZE_LARGE = DpSize(350.dp, 130.dp)
private val WIDGET_SIZE_XL = DpSize(500.dp, 180.dp)
private val WIDGET_SIZE_XXL = DpSize(700.dp, 260.dp)
private val WIDGET_SIZE_HUGE = DpSize(950.dp, 340.dp)

private data class WidgetDimens(
    val coverSize: Dp,
    val buttonSize: Dp,
    val iconSize: Dp,
    val titleFontSize: TextUnit,
    val artistFontSize: TextUnit,
    val outerPadding: Dp,
    val contentSpacing: Dp,
    val buttonSpacing: Dp,
    val showExtraActions: Boolean,
    val showQualityBadge: Boolean
)

private fun dimensFor(size: DpSize): WidgetDimens = when {
    size.height >= WIDGET_SIZE_HUGE.height - 20.dp ->
        WidgetDimens(160.dp, 92.dp, 50.dp, 30.sp, 22.sp, 24.dp, 26.dp, 14.dp, true, true)
    size.height >= WIDGET_SIZE_XXL.height - 20.dp ->
        WidgetDimens(130.dp, 74.dp, 40.dp, 25.sp, 18.sp, 20.dp, 22.dp, 12.dp, true, true)
    size.height >= WIDGET_SIZE_XL.height - 20.dp ->
        WidgetDimens(96.dp, 56.dp, 30.dp, 20.sp, 15.sp, 16.dp, 18.dp, 10.dp, true, true)
    size.height >= WIDGET_SIZE_LARGE.height - 20.dp ->
        WidgetDimens(72.dp, 44.dp, 24.dp, 17.sp, 13.sp, 12.dp, 14.dp, 8.dp, true, true)
    size.height >= WIDGET_SIZE_MEDIUM.height - 20.dp ->
        WidgetDimens(56.dp, 38.dp, 21.dp, 16.sp, 13.sp, 10.dp, 12.dp, 6.dp, false, true)
    size.height >= WIDGET_SIZE_SMALL.height - 10.dp ->
        WidgetDimens(48.dp, 36.dp, 20.dp, 14.sp, 12.sp, 8.dp, 10.dp, 4.dp, false, false)
    else ->
        WidgetDimens(32.dp, 28.dp, 16.dp, 13.sp, 11.sp, 6.dp, 8.dp, 4.dp, false, false)
}

class AuralisWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            WIDGET_SIZE_TINY, WIDGET_SIZE_SMALL, WIDGET_SIZE_MEDIUM, WIDGET_SIZE_LARGE,
            WIDGET_SIZE_XL, WIDGET_SIZE_XXL, WIDGET_SIZE_HUGE
        )
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val prefs = currentState<Preferences>()
            GlanceTheme {
                WidgetContent(context, prefs)
            }
        }
    }

    @Composable
    private fun WidgetContent(context: Context, prefs: Preferences) {
        val title = prefs[KEY_TITLE] ?: ""
        val artist = prefs[KEY_ARTIST] ?: ""
        val isPlaying = prefs[KEY_IS_PLAYING] ?: false
        val hasActiveSession = prefs[KEY_HAS_SESSION] ?: false
        val isFavorite = prefs[KEY_IS_FAVORITE] ?: false
        val isShuffle = prefs[KEY_IS_SHUFFLE] ?: false
        val qualityLabel = prefs[KEY_QUALITY_LABEL] ?: ""
        val coverPath = prefs[KEY_COVER_PATH] ?: ""
        val bgArgb = prefs[KEY_BG_COLOR] ?: 0
        val accentArgb = prefs[KEY_ACCENT_COLOR] ?: 0

        // 进程被回收重绘时，若内存封面已丢失则自动从磁盘缓存还原，杜绝“有字无图”
        val cover = AuralisWidgetState.coverBitmap ?: run {
            if (coverPath.isNotEmpty()) {
                val f = File(coverPath)
                if (f.exists()) BitmapFactory.decodeFile(coverPath)?.also { AuralisWidgetState.coverBitmap = it }
                else null
            } else null
        }

        val dimens = dimensFor(LocalSize.current)
        val hasCustomTheme = bgArgb != 0
        val cardBgColor: ColorProvider = if (hasCustomTheme) {
            ColorProvider(Color(bgArgb))
        } else {
            GlanceTheme.colors.surfaceVariant
        }
        val titleColor: ColorProvider = if (hasCustomTheme) ColorProvider(Color.White) else GlanceTheme.colors.onSurface
        val subtitleColor: ColorProvider = if (hasCustomTheme) {
            ColorProvider(Color.White.copy(alpha = 0.72f))
        } else {
            GlanceTheme.colors.onSurfaceVariant
        }
        val buttonBgColor: ColorProvider = if (hasCustomTheme) {
            ColorProvider(Color.White.copy(alpha = 0.14f))
        } else {
            GlanceTheme.colors.secondaryContainer
        }
        val primaryButtonBgColor: ColorProvider = if (hasCustomTheme && accentArgb != 0) {
            ColorProvider(Color(accentArgb).copy(alpha = 0.85f))
        } else if (hasCustomTheme) {
            ColorProvider(Color.White.copy(alpha = 0.24f))
        } else {
            GlanceTheme.colors.primaryContainer
        }

        Row(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(cardBgColor)
                .cornerRadius(22.dp)
                .padding(dimens.outerPadding),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(actionStartActivity(
                        android.content.Intent(context, MainActivity::class.java).apply {
                            action = "OPEN_PLAYER_FULLSCREEN"
                            flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        }
                    )),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(dimens.coverSize)
                        .cornerRadius(14.dp)
                        .background(Color(0xFF262B38)),
                    contentAlignment = Alignment.Center
                ) {
                    if (cover != null) {
                        Image(
                            provider = ImageProvider(cover),
                            contentDescription = context.getString(R.string.a11y_album_cover),
                            modifier = GlanceModifier.fillMaxSize().cornerRadius(14.dp)
                        )
                    } else {
                        Image(
                            provider = ImageProvider(R.drawable.ic_notification_logo),
                            contentDescription = context.getString(R.string.app_name),
                            modifier = GlanceModifier.size(dimens.coverSize * 0.45f)
                        )
                    }
                }

                Spacer(modifier = GlanceModifier.width(dimens.contentSpacing))

                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = title.ifBlank { context.getString(R.string.widget_no_song) },
                        maxLines = 1,
                        style = TextStyle(
                            fontSize = dimens.titleFontSize,
                            fontWeight = FontWeight.Bold,
                            color = titleColor
                        )
                    )
                    if (hasActiveSession && artist.isNotBlank()) {
                        Spacer(modifier = GlanceModifier.height(2.dp))
                        Text(
                            text = artist,
                            maxLines = 1,
                            style = TextStyle(
                                fontSize = dimens.artistFontSize,
                                color = subtitleColor
                            )
                        )
                    }
                    if (dimens.showQualityBadge && hasActiveSession && qualityLabel.isNotBlank()) {
                        Spacer(modifier = GlanceModifier.height(4.dp))
                        Text(
                            text = qualityLabel,
                            maxLines = 1,
                            style = TextStyle(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (accentArgb != 0) ColorProvider(Color(accentArgb)) else subtitleColor
                            )
                        )
                    }
                }
            }

            Spacer(modifier = GlanceModifier.width(dimens.contentSpacing * 0.6f))

            if (dimens.showExtraActions && hasActiveSession) {
                WidgetIconButton(
                    iconRes = if (isFavorite) R.drawable.ic_widget_fav_filled else R.drawable.ic_widget_fav_border,
                    contentDescription = context.getString(R.string.widget_action_favorite),
                    onClick = actionRunCallback<ToggleFavoriteAction>(),
                    buttonSize = dimens.buttonSize * 0.86f,
                    iconSize = dimens.iconSize * 0.82f,
                    bgColor = buttonBgColor
                )
                Spacer(modifier = GlanceModifier.width(dimens.buttonSpacing * 0.7f))
                WidgetIconButton(
                    iconRes = if (isShuffle) R.drawable.ic_widget_shuffle_on else R.drawable.ic_widget_shuffle_off,
                    contentDescription = context.getString(R.string.widget_action_shuffle),
                    onClick = actionRunCallback<ToggleShuffleAction>(),
                    buttonSize = dimens.buttonSize * 0.86f,
                    iconSize = dimens.iconSize * 0.82f,
                    bgColor = buttonBgColor
                )
                Spacer(modifier = GlanceModifier.width(dimens.buttonSpacing * 0.7f))
            }

            WidgetIconButton(
                iconRes = R.drawable.ic_widget_skip_previous,
                contentDescription = context.getString(R.string.widget_action_previous),
                onClick = actionRunCallback<SkipPreviousAction>(),
                buttonSize = dimens.buttonSize,
                iconSize = dimens.iconSize,
                bgColor = buttonBgColor
            )
            Spacer(modifier = GlanceModifier.width(dimens.buttonSpacing))
            WidgetIconButton(
                iconRes = if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                contentDescription = context.getString(if (isPlaying) R.string.widget_action_pause else R.string.widget_action_play),
                onClick = actionRunCallback<PlayPauseAction>(),
                buttonSize = dimens.buttonSize,
                iconSize = dimens.iconSize,
                bgColor = primaryButtonBgColor
            )
            Spacer(modifier = GlanceModifier.width(dimens.buttonSpacing))
            WidgetIconButton(
                iconRes = R.drawable.ic_widget_skip_next,
                contentDescription = context.getString(R.string.widget_action_next),
                onClick = actionRunCallback<SkipNextAction>(),
                buttonSize = dimens.buttonSize,
                iconSize = dimens.iconSize,
                bgColor = buttonBgColor
            )
        }
    }

    @Composable
    private fun WidgetIconButton(
        iconRes: Int,
        contentDescription: String,
        onClick: Action,
        buttonSize: Dp,
        iconSize: Dp,
        bgColor: ColorProvider
    ) {
        Box(
            modifier = GlanceModifier
                .size(buttonSize)
                .cornerRadius(buttonSize / 2)
                .background(bgColor)
                .clickable(onClick),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(iconRes),
                contentDescription = contentDescription,
                modifier = GlanceModifier.size(iconSize)
            )
        }
    }
}

@androidx.media3.common.util.UnstableApi
private suspend fun withMediaController(context: Context, block: suspend (MediaController) -> Unit) {
    val appContext = context.applicationContext
    withContext(Dispatchers.Main) {
        val sessionToken = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        val controller = withTimeout(5000L) {
            MediaController.Builder(appContext, sessionToken).buildAsync().await()
        }
        try {
            block(controller)
        } finally {
            controller.release()
        }
    }
}

@androidx.media3.common.util.UnstableApi
class PlayPauseAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        try {
            withMediaController(context) { controller ->
                if (controller.mediaItemCount == 0) {
                    controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_ENSURE_PLAY, Bundle.EMPTY), Bundle.EMPTY).await()
                } else if (controller.isPlaying) {
                    controller.pause()
                } else {
                    controller.play()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("AuralisWidget", "播放/暂停按钮执行失败", e)
        }
    }
}

@androidx.media3.common.util.UnstableApi
class SkipNextAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        try {
            withMediaController(context) { controller ->
                if (controller.hasNextMediaItem()) {
                    controller.seekToNext()
                } else if (controller.mediaItemCount > 1) {
                    controller.seekToDefaultPosition(0)
                    controller.play()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("AuralisWidget", "下一首按钮执行失败", e)
        }
    }
}

@androidx.media3.common.util.UnstableApi
class SkipPreviousAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        try {
            withMediaController(context) { controller ->
                controller.seekToPreviousMediaItem()
            }
        } catch (e: Exception) {
            android.util.Log.e("AuralisWidget", "上一首按钮执行失败", e)
        }
    }
}

@androidx.media3.common.util.UnstableApi
class ToggleFavoriteAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        try {
            withMediaController(context) { controller ->
                controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_TOGGLE_FAVORITE, Bundle.EMPTY), Bundle.EMPTY).await()
            }
        } catch (e: Exception) {
            android.util.Log.e("AuralisWidget", "收藏按钮执行失败", e)
        }
    }
}

@androidx.media3.common.util.UnstableApi
class ToggleShuffleAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        try {
            withMediaController(context) { controller ->
                controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_TOGGLE_SHUFFLE, Bundle.EMPTY), Bundle.EMPTY).await()
            }
        } catch (e: Exception) {
            android.util.Log.e("AuralisWidget", "随机模式按钮执行失败", e)
        }
    }
}
