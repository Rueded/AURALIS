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
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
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
    @Volatile var coverBitmap: Bitmap? = null
    @Volatile var coverKey: String = ""
}

/** Darken overly bright accent fills so white transport glyphs maintain >= 4.5:1 contrast. */
private fun Color.asDarkButtonFill(): Color {
    val lum = 0.2126f * red + 0.7152f * green + 0.0722f * blue
    if (lum <= 0.30f) return copy(alpha = 0.90f)
    val scale = (0.30f / lum).coerceIn(0.32f, 1f)
    return Color(
        red = (red * scale).coerceIn(0f, 1f),
        green = (green * scale).coerceIn(0f, 1f),
        blue = (blue * scale).coerceIn(0f, 1f),
        alpha = 0.92f
    )
}

private val KEY_TITLE = stringPreferencesKey("title")
private val KEY_ARTIST = stringPreferencesKey("artist")
private val KEY_IS_PLAYING = booleanPreferencesKey("is_playing")
private val KEY_HAS_SESSION = booleanPreferencesKey("has_active_session")
private val KEY_IS_FAVORITE = booleanPreferencesKey("is_favorite")
private val KEY_IS_SHUFFLE = booleanPreferencesKey("is_shuffle")
private val KEY_QUALITY_LABEL = stringPreferencesKey("quality_label")
private val KEY_BIT_PERFECT = booleanPreferencesKey("bit_perfect")
private val KEY_ROUTE_LABEL = stringPreferencesKey("route_label")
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
        isBitPerfect: Boolean = false,
        routeLabel: String = "",
        coverPath: String = "",
        coverVersion: Long = 0L,
        bgColorArgb: Int = 0,
        accentColorArgb: Int = 0
    ) {
        scope.launch {
            try {
                AuralisWidgetState.coverKey = if (coverPath.isNotEmpty()) "$coverPath#$coverVersion" else ""
                val manager = GlanceAppWidgetManager(context)
                val targets: List<Pair<Class<out GlanceAppWidget>, () -> GlanceAppWidget>> = listOf(
                    AuralisWidget::class.java to { AuralisWidget() },
                    AuralisSquareWidget::class.java to { AuralisSquareWidget() }
                )
                targets.forEach { (widgetClass, factory) ->
                    val ids = manager.getGlanceIds(widgetClass)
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
                                this[KEY_BIT_PERFECT] = isBitPerfect
                                this[KEY_ROUTE_LABEL] = routeLabel
                                this[KEY_COVER_PATH] = coverPath
                                this[KEY_COVER_VERSION] = coverVersion
                                this[KEY_BG_COLOR] = bgColorArgb
                                this[KEY_ACCENT_COLOR] = accentColorArgb
                            }
                        }
                        factory().update(context, id)
                    }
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

class AuralisSquareWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AuralisSquareWidget()
}

private val WIDGET_SIZE_TINY = DpSize(180.dp, 40.dp)
private val WIDGET_SIZE_SMALL = DpSize(250.dp, 60.dp)
private val WIDGET_SIZE_MEDIUM = DpSize(280.dp, 90.dp)
private val WIDGET_SIZE_LARGE = DpSize(350.dp, 130.dp)
private val WIDGET_SIZE_SQUARE_COMPACT = DpSize(110.dp, 110.dp)
private val WIDGET_SIZE_SQUARE = DpSize(170.dp, 170.dp)
private val WIDGET_SIZE_SQUARE_LARGE = DpSize(240.dp, 240.dp)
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

open class AuralisWidget(private val forceSquare: Boolean = false) : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            WIDGET_SIZE_TINY, WIDGET_SIZE_SMALL, WIDGET_SIZE_MEDIUM, WIDGET_SIZE_LARGE,
            WIDGET_SIZE_SQUARE_COMPACT, WIDGET_SIZE_SQUARE, WIDGET_SIZE_SQUARE_LARGE,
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
        val isBitPerfect = prefs[KEY_BIT_PERFECT] ?: false
        val routeLabel = prefs[KEY_ROUTE_LABEL] ?: ""
        val coverPath = prefs[KEY_COVER_PATH] ?: ""
        val coverVersion = prefs[KEY_COVER_VERSION] ?: 0L
        val bgArgb = prefs[KEY_BG_COLOR] ?: 0
        val accentArgb = prefs[KEY_ACCENT_COLOR] ?: 0

        // 按 coverPath + coverVersion 校验内存缓存，杜绝换歌或换封面后残留旧图，同时进程被回收后自动从磁盘还原
        val expectedCoverKey = if (coverPath.isNotEmpty()) "$coverPath#$coverVersion" else ""
        val cover = if (coverPath.isEmpty()) {
            null
        } else if (AuralisWidgetState.coverBitmap != null && AuralisWidgetState.coverKey == expectedCoverKey) {
            AuralisWidgetState.coverBitmap
        } else {
            val f = File(coverPath)
            if (f.exists()) {
                BitmapFactory.decodeFile(coverPath)?.also {
                    AuralisWidgetState.coverBitmap = it
                    AuralisWidgetState.coverKey = expectedCoverKey
                }
            } else AuralisWidgetState.coverBitmap
        }

        val widgetSize = LocalSize.current
        val dimens = dimensFor(widgetSize)
        val isSquareCard = forceSquare || (widgetSize.height >= 145.dp && widgetSize.width < widgetSize.height * 1.45f)
        val compactSquare = isSquareCard && widgetSize.height < 145.dp
        val largeSquare = isSquareCard && widgetSize.height >= 260.dp && widgetSize.width >= 260.dp
        val hasCustomTheme = bgArgb != 0
        val cardBgColor: ColorProvider = if (hasCustomTheme) {
            ColorProvider(Color(bgArgb))
        } else {
            ColorProvider(Color(0xFF131722))
        }
        val frameBorderColor: ColorProvider = when {
            isBitPerfect -> ColorProvider(Color(0xFF4ADE80).copy(alpha = 0.42f))
            hasCustomTheme && accentArgb != 0 -> ColorProvider(Color(accentArgb).copy(alpha = 0.34f))
            else -> ColorProvider(Color.White.copy(alpha = 0.14f))
        }
        val titleColor: ColorProvider = ColorProvider(Color.White)
        val subtitleColor: ColorProvider = ColorProvider(Color(0xFFD6DFEE).copy(alpha = 0.78f))
        val buttonBgColor: ColorProvider = ColorProvider(Color.White.copy(alpha = 0.12f))
        val primaryButtonBgColor: ColorProvider = when {
            isBitPerfect -> ColorProvider(Color(0xFF153B27))
            hasCustomTheme && accentArgb != 0 -> ColorProvider(Color(accentArgb).asDarkButtonFill())
            else -> ColorProvider(Color(0xFF283246))
        }
        val openPlayerAction = actionStartActivity(
            android.content.Intent(context, MainActivity::class.java).apply {
                action = "OPEN_PLAYER_FULLSCREEN"
                flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        )

        // Flagship obsidian / cover-adaptive frame with crisp 1dp border
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(frameBorderColor)
                .cornerRadius(24.dp)
                .padding(1.dp)
        ) {
            if (isSquareCard) {
                // 2x2 / Square Poster Widget: Full-bleed artwork + bottom obsidian scrim transport bar
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(cardBgColor)
                        .cornerRadius(23.dp)
                        .clickable(openPlayerAction)
                ) {
                    if (cover != null) {
                        Image(
                            provider = ImageProvider(cover),
                            contentDescription = context.getString(R.string.a11y_album_cover),
                            contentScale = ContentScale.Crop,
                            modifier = GlanceModifier.fillMaxSize().cornerRadius(23.dp)
                        )
                    } else {
                        Box(
                            modifier = GlanceModifier.fillMaxSize().background(Color(0xFF161B26)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                provider = ImageProvider(R.drawable.ic_notification_logo),
                                contentDescription = context.getString(R.string.app_name),
                                modifier = GlanceModifier.size(48.dp)
                            )
                        }
                    }

                    Column(
                        modifier = GlanceModifier
                            .fillMaxSize()
                            .padding(if (compactSquare) 7.dp else 10.dp),
                        verticalAlignment = Alignment.Vertical.Bottom
                    ) {
                        if (!compactSquare && hasActiveSession && (isBitPerfect || qualityLabel.isNotBlank())) {
                            Row(
                                modifier = GlanceModifier.padding(bottom = 6.dp),
                                verticalAlignment = Alignment.Vertical.CenterVertically
                            ) {
                                if (isBitPerfect) {
                                    Box(
                                        modifier = GlanceModifier
                                            .background(Color(0xE00B2217))
                                            .cornerRadius(6.dp)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = if (routeLabel.isNotBlank()) "DIRECT · $routeLabel" else "DIRECT",
                                            maxLines = 1,
                                            style = TextStyle(
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ColorProvider(Color(0xFF4ADE80))
                                            )
                                        )
                                    }
                                    Spacer(modifier = GlanceModifier.width(4.dp))
                                }
                                if (qualityLabel.isNotBlank()) {
                                    Box(
                                        modifier = GlanceModifier
                                            .background(Color(0xCC111622))
                                            .cornerRadius(6.dp)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = qualityLabel,
                                            maxLines = 1,
                                            style = TextStyle(
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ColorProvider(Color(0xFFD6DFEE))
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        Column(
                            modifier = GlanceModifier
                                .fillMaxWidth()
                                .background(Color(0xA60E121B))
                                .cornerRadius(if (compactSquare) 13.dp else 16.dp)
                                .padding(
                                    horizontal = if (compactSquare) 8.dp else 10.dp,
                                    vertical = if (compactSquare) 6.dp else 8.dp
                                )
                        ) {
                            Text(
                                text = title.ifBlank { context.getString(R.string.widget_no_song) },
                                maxLines = 1,
                                style = TextStyle(
                                    fontSize = when {
                                        largeSquare -> 16.sp
                                        compactSquare -> 12.sp
                                        else -> 13.sp
                                    },
                                    fontWeight = FontWeight.Bold,
                                    color = titleColor
                                )
                            )
                            if (!compactSquare && hasActiveSession && artist.isNotBlank()) {
                                Text(
                                    text = artist,
                                    maxLines = 1,
                                    style = TextStyle(
                                        fontSize = if (largeSquare) 13.sp else 11.sp,
                                        color = subtitleColor
                                    )
                                )
                            }
                            Spacer(modifier = GlanceModifier.height(if (largeSquare) 10.dp else if (compactSquare) 4.dp else 6.dp))
                            val sqBtnSize = when {
                                largeSquare -> 38.dp
                                compactSquare -> 26.dp
                                else -> 30.dp
                            }
                            val sqPlayBtnSize = when {
                                largeSquare -> 44.dp
                                compactSquare -> 30.dp
                                else -> 34.dp
                            }
                            val sqIconSize = when {
                                largeSquare -> 20.dp
                                compactSquare -> 14.dp
                                else -> 16.dp
                            }
                            val sqPlayIconSize = when {
                                largeSquare -> 24.dp
                                compactSquare -> 16.dp
                                else -> 18.dp
                            }
                            Row(
                                modifier = GlanceModifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Vertical.CenterVertically,
                                horizontalAlignment = Alignment.Horizontal.CenterHorizontally
                            ) {
                                WidgetIconButton(
                                    iconRes = R.drawable.ic_widget_skip_previous,
                                    contentDescription = context.getString(R.string.widget_action_previous),
                                    onClick = actionRunCallback<SkipPreviousAction>(),
                                    buttonSize = sqBtnSize,
                                    iconSize = sqIconSize,
                                    bgColor = buttonBgColor
                                )
                                Spacer(modifier = GlanceModifier.width(if (compactSquare) 6.dp else 8.dp))
                                WidgetIconButton(
                                    iconRes = if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                                    contentDescription = context.getString(if (isPlaying) R.string.widget_action_pause else R.string.widget_action_play),
                                    onClick = actionRunCallback<PlayPauseAction>(),
                                    buttonSize = sqPlayBtnSize,
                                    iconSize = sqPlayIconSize,
                                    bgColor = primaryButtonBgColor
                                )
                                Spacer(modifier = GlanceModifier.width(if (compactSquare) 6.dp else 8.dp))
                                WidgetIconButton(
                                    iconRes = R.drawable.ic_widget_skip_next,
                                    contentDescription = context.getString(R.string.widget_action_next),
                                    onClick = actionRunCallback<SkipNextAction>(),
                                    buttonSize = sqBtnSize,
                                    iconSize = sqIconSize,
                                    bgColor = buttonBgColor
                                )
                            }
                        }
                    }
                }
            } else {
        Row(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(cardBgColor)
                .cornerRadius(23.dp)
                .padding(dimens.outerPadding),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(openPlayerAction),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(dimens.coverSize)
                        .cornerRadius(14.dp)
                        .background(Color(0xFF1E2431)),
                    contentAlignment = Alignment.Center
                ) {
                    if (cover != null) {
                        Image(
                            provider = ImageProvider(cover),
                            contentDescription = context.getString(R.string.a11y_album_cover),
                            contentScale = ContentScale.Crop,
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
                    if (dimens.showQualityBadge && hasActiveSession && (isBitPerfect || qualityLabel.isNotBlank())) {
                        Spacer(modifier = GlanceModifier.height(5.dp))
                        Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                            if (isBitPerfect) {
                                Box(
                                    modifier = GlanceModifier
                                        .background(Color(0xFF0E2B1C))
                                        .cornerRadius(6.dp)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    val directText = if (routeLabel.isNotBlank()) {
                                        "DIRECT · $routeLabel"
                                    } else {
                                        "DIRECT"
                                    }
                                    Text(
                                        text = directText,
                                        maxLines = 1,
                                        style = TextStyle(
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = ColorProvider(Color(0xFF4ADE80))
                                        )
                                    )
                                }
                                if (qualityLabel.isNotBlank()) {
                                    Spacer(modifier = GlanceModifier.width(5.dp))
                                }
                            }
                            if (qualityLabel.isNotBlank()) {
                                val readableAccent = if (accentArgb != 0) Color(accentArgb).ensureReadableOnDark() else Color(0xFFD6DFEE)
                                val badgeBg = if (accentArgb != 0) readableAccent.copy(alpha = 0.20f) else Color(0x26D6DFEE)
                                val badgeFg = ColorProvider(readableAccent)
                                Box(
                                    modifier = GlanceModifier
                                        .background(badgeBg)
                                        .cornerRadius(6.dp)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = qualityLabel,
                                        maxLines = 1,
                                        style = TextStyle(
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = badgeFg
                                        )
                                    )
                                }
                            }
                        }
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

class AuralisSquareWidget : AuralisWidget(forceSquare = true) {
    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            WIDGET_SIZE_SQUARE_COMPACT,
            WIDGET_SIZE_SQUARE,
            WIDGET_SIZE_SQUARE_LARGE
        )
    )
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
                controller.seekToPrevious()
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
