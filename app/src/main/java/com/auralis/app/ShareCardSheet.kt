package com.auralis.app

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.net.Uri
import android.nfc.NfcAdapter
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder

/** 分享卡片模式：封面海报 vs 歌词金句。 */
internal enum class ShareCardMode { COVER, LYRICS }

/** 分享卡片底色风格：专辑流光渐变 vs 黑曜石极简暗底。 */
internal enum class ShareCardBgStyle { COVER_GLOW, OBSIDIAN }

/** 分享卡片二维码可选平台（优先直达单曲页，未命中时优雅回退精确搜歌）。 */
enum class ShareQrPlatform(val labelRes: Int) {
    SONG_LINK(R.string.share_qr_songlink),
    NETEASE(R.string.share_qr_netease),
    QQ(R.string.share_qr_qq),
    SPOTIFY(R.string.share_qr_spotify),
    APPLE(R.string.share_qr_apple),
    YOUTUBE(R.string.share_qr_youtube)
}

internal object ShareCardQrHelper {
    private val noiseTagRegex = Regex(
        """\s*[\[\(（](flac|mp3|wav|dsd|dsf|dff|alac|ape|hi-?res|lossless|24-?bit|16-?bit|mq[a]?|master)[^\]\)）]*[\]\)）]""",
        RegexOption.IGNORE_CASE
    )

    /** 清洗本地歌名/多歌手标签噪音，返回 (干净歌名, 主歌手)。 */
    fun cleanQueryParts(title: String, artist: String): Pair<String, String> {
        val cleanTitle = title.replace(noiseTagRegex, "").trim().ifEmpty { title.trim() }
        val primaryArtist = ArtistSplitter.split(artist)
            .firstOrNull { a ->
                a.isNotBlank() &&
                    !a.equals("未知歌手", ignoreCase = true) &&
                    !a.equals("Unknown Artist", ignoreCase = true) &&
                    !a.equals("<unknown>", ignoreCase = true)
            }
            ?: ""
        return cleanTitle to primaryArtist.trim()
    }

    fun buildCleanQuery(title: String, artist: String): String {
        val (t, a) = cleanQueryParts(title, artist)
        return listOf(t, a).filter { it.isNotBlank() }.joinToString(" ").ifEmpty { "AURALIS" }
    }

    /** 严格使用 %20 替代 +，避免网易云 Hash 路由与 Spotify Path 路由把 + 当成字面量导致搜不到。 */
    fun encodePercentQuery(raw: String): String =
        URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    fun buildSearchUrl(platform: ShareQrPlatform, title: String, artist: String): String {
        val encoded = encodePercentQuery(buildCleanQuery(title, artist))
        return when (platform) {
            ShareQrPlatform.SONG_LINK -> "https://music.apple.com/search?term=$encoded"
            ShareQrPlatform.NETEASE -> "https://music.163.com/#/search/m/?s=$encoded"
            ShareQrPlatform.QQ -> "https://y.qq.com/n/ryqq/search?w=$encoded"
            ShareQrPlatform.SPOTIFY -> "https://open.spotify.com/search/${encoded.replace("/", "%2F")}"
            ShareQrPlatform.APPLE -> "https://music.apple.com/search?term=$encoded"
            ShareQrPlatform.YOUTUBE -> "https://music.youtube.com/search?q=$encoded"
        }
    }

    fun renderQrBitmap(content: String, sizePx: Int = 220): Bitmap? = try {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 1
        )
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        val dark = 0xFF0A0D14.toInt()
        val light = 0xFFF5F7FA.toInt()
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                pixels[rowOffset + x] = if (matrix.get(x, y)) dark else light
            }
        }
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    } catch (_: Exception) {
        null
    }
}

/**
 * 全屏播放器内的分享卡片工作室：
 * 实时生成 1080×1440 高清 PNG 预览图，支持切换「封面海报 / 歌词金句」、
 * 歌词字号调节、背景风格、音质规格徽章、多平台搜歌二维码与双语译文。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareCardSheetContent(
    audioPath: String,
    title: String,
    artist: String,
    album: String,
    spec: AudioSpec?,
    lrcLines: List<LrcLine>,
    currentLyricIndex: Int,
    albumPalette: AlbumPalette?,
    onClose: () -> Unit,
    initialLyricIndex: Int? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("MusicSyncPrefs", Context.MODE_PRIVATE) }

    val nonBlankLyrics = remember(lrcLines) {
        lrcLines.mapIndexedNotNull { idx, line ->
            if (line.text.isNotBlank()) idx to line else null
        }
    }
    val hasLyrics = nonBlankLyrics.isNotEmpty()
    val hasAnyTranslation = remember(nonBlankLyrics) {
        nonBlankLyrics.any { !it.second.translation.isNullOrBlank() }
    }

    var mode by remember(audioPath, initialLyricIndex) {
        mutableStateOf(if (initialLyricIndex != null && hasLyrics) ShareCardMode.LYRICS else ShareCardMode.COVER)
    }
    var bgStyle by remember(audioPath) { mutableStateOf(ShareCardBgStyle.COVER_GLOW) }
    var showSpecBadge by remember(audioPath) { mutableStateOf(true) }
    var showTranslation by remember(audioPath) { mutableStateOf(true) }
    var lyricFontScale by remember(audioPath) { mutableFloatStateOf(1.0f) }

    var showQrCode by remember { mutableStateOf(prefs.getBoolean("share_qr_enabled", true)) }
    var qrPlatform by remember {
        val saved = prefs.getString("share_qr_platform", ShareQrPlatform.SONG_LINK.name)
        mutableStateOf(ShareQrPlatform.entries.firstOrNull { it.name == saved } ?: ShareQrPlatform.SONG_LINK)
    }
    var resolvedDirectUrl by remember(audioPath, qrPlatform) { mutableStateOf<String?>(null) }
    var isResolvingQrLink by remember(audioPath, qrPlatform) { mutableStateOf(false) }

    // 默认选中当前播放行（或长按指定的歌词行）及紧随其后的一句非空歌词，方便用户点一下即可直接出图
    var selectedIndices by remember(audioPath, hasLyrics, initialLyricIndex) {
        mutableStateOf<List<Int>>(
            if (!hasLyrics) emptyList()
            else if (initialLyricIndex != null && lrcLines.getOrNull(initialLyricIndex)?.text?.isNotBlank() == true) {
                listOf(initialLyricIndex)
            } else {
                val anchorPos = nonBlankLyrics.indexOfFirst { it.first >= currentLyricIndex }.coerceAtLeast(0)
                nonBlankLyrics.drop(anchorPos).take(2).map { it.first }
            }
        )
    }

    var coverBitmap by remember(audioPath) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(audioPath) {
        coverBitmap = CoverArtCache.loadAnyLocal(context, audioPath)
    }

    val selectedLines = remember(selectedIndices, lrcLines) {
        selectedIndices.sorted().mapNotNull { lrcLines.getOrNull(it) }
    }

    val specLabel = remember(spec, audioPath) { buildShareSpecLabel(spec, audioPath) }
    val bitPerfectActive by PlaybackService.bitPerfectState.collectAsState()
    var showBitPerfectSeal by remember(audioPath, bitPerfectActive) { mutableStateOf(bitPerfectActive) }
    val effectiveSpecLabel = remember(showSpecBadge, specLabel, showBitPerfectSeal, bitPerfectActive) {
        when {
            showSpecBadge && specLabel != null && showBitPerfectSeal && bitPerfectActive -> "$specLabel · BIT-PERFECT"
            showSpecBadge && specLabel != null -> specLabel
            showBitPerfectSeal && bitPerfectActive -> "BIT-PERFECT · DIRECT"
            else -> null
        }
    }
    val fallbackSearchUrl = remember(qrPlatform, title, artist) {
        ShareCardQrHelper.buildSearchUrl(qrPlatform, title, artist)
    }
    val qrSearchUrl = if (showQrCode) (resolvedDirectUrl ?: fallbackSearchUrl) else null
    val isDirectMatched = resolvedDirectUrl != null
    val qrPlatformName = stringResource(qrPlatform.labelRes)
    val qrCaptionText = stringResource(
        if (isDirectMatched) R.string.share_qr_direct_caption else R.string.share_qr_scan_caption,
        qrPlatformName
    )

    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var showNfcStudio by remember { mutableStateOf(false) }
    val nfcSupported = remember { NfcSongShareManager.isNfcSupported(context) }

    LaunchedEffect(showQrCode, showNfcStudio, qrPlatform, title, artist, audioPath) {
        if (!showQrCode && !showNfcStudio) {
            resolvedDirectUrl = null
            isResolvingQrLink = false
            return@LaunchedEffect
        }
        isResolvingQrLink = true
        resolvedDirectUrl = CoverFetcher.resolveShareLinkForPlatform(context, qrPlatform, title, artist)
        isResolvingQrLink = false
    }

    LaunchedEffect(
        audioPath, title, artist, album, effectiveSpecLabel,
        coverBitmap, mode, bgStyle, showTranslation,
        lyricFontScale, qrSearchUrl, qrCaptionText, selectedLines, albumPalette
    ) {
        val rendered = withContext(Dispatchers.Default) {
            val qrBmp = qrSearchUrl?.let { ShareCardQrHelper.renderQrBitmap(it, 220) }
            renderShareCardBitmap(
                context = context,
                title = title,
                artist = artist,
                album = album,
                cover = coverBitmap,
                palette = albumPalette,
                seedPath = audioPath,
                mode = mode,
                bgStyle = bgStyle,
                specLabel = effectiveSpecLabel,
                selectedLyrics = selectedLines,
                includeTranslation = showTranslation,
                lyricFontScale = lyricFontScale,
                qrBitmap = qrBmp,
                qrCaption = if (qrBmp != null) qrCaptionText else null
            )
        }
        previewBitmap = rendered
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        AuralisSheetHeader(
            title = stringResource(R.string.share_card_sheet_title),
            onClose = onClose
        )

        Spacer(Modifier.height(10.dp))

        // 实时 PNG 预览（所见即所得）
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val previewImg: ImageBitmap? = remember(previewBitmap) { previewBitmap?.asImageBitmap() }
            Surface(
                modifier = Modifier
                    .heightIn(max = 272.dp)
                    .aspectRatio(3f / 4f),
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF0A0D14),
                border = BorderStroke(0.9.dp, Color.White.copy(alpha = 0.14f)),
                shadowElevation = 10.dp
            ) {
                if (previewImg != null) {
                    androidx.compose.foundation.Image(
                        bitmap = previewImg,
                        contentDescription = stringResource(R.string.a11y_share_card_preview),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 模式、背景、附加徽章与二维码开关
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = mode == ShareCardMode.COVER,
                onClick = { mode = ShareCardMode.COVER },
                label = { Text(stringResource(R.string.share_mode_cover), fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Outlined.Album, null, Modifier.size(15.dp)) }
            )
            if (hasLyrics) {
                FilterChip(
                    selected = mode == ShareCardMode.LYRICS,
                    onClick = { mode = ShareCardMode.LYRICS },
                    label = { Text(stringResource(R.string.share_mode_lyrics), fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Outlined.FormatQuote, null, Modifier.size(15.dp)) }
                )
            }
            FilterChip(
                selected = bgStyle == ShareCardBgStyle.COVER_GLOW,
                onClick = {
                    bgStyle = if (bgStyle == ShareCardBgStyle.COVER_GLOW) ShareCardBgStyle.OBSIDIAN
                    else ShareCardBgStyle.COVER_GLOW
                },
                label = {
                    Text(
                        stringResource(
                            if (bgStyle == ShareCardBgStyle.COVER_GLOW) R.string.share_bg_glow
                            else R.string.share_bg_obsidian
                        ),
                        fontSize = 12.sp
                    )
                },
                leadingIcon = { Icon(Icons.Outlined.Palette, null, Modifier.size(15.dp)) }
            )
            if (specLabel != null) {
                FilterChip(
                    selected = showSpecBadge,
                    onClick = { showSpecBadge = !showSpecBadge },
                    label = { Text(stringResource(R.string.share_toggle_spec), fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Outlined.HighQuality, null, Modifier.size(15.dp)) }
                )
            }
            if (bitPerfectActive) {
                FilterChip(
                    selected = showBitPerfectSeal,
                    onClick = { showBitPerfectSeal = !showBitPerfectSeal },
                    label = { Text(stringResource(R.string.share_toggle_bp_seal), fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Filled.Verified, null, Modifier.size(15.dp)) }
                )
            }
            FilterChip(
                selected = showQrCode,
                onClick = {
                    showQrCode = !showQrCode
                    prefs.edit().putBoolean("share_qr_enabled", showQrCode).apply()
                },
                label = { Text(stringResource(R.string.share_toggle_qr), fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Outlined.QrCode2, null, Modifier.size(15.dp)) }
            )
            if (mode == ShareCardMode.LYRICS && hasAnyTranslation) {
                FilterChip(
                    selected = showTranslation,
                    onClick = { showTranslation = !showTranslation },
                    label = { Text(stringResource(R.string.share_toggle_translation), fontSize = 12.sp) }
                )
            }
        }

        // 二维码目标平台选择条与直链解析状态
        if (showQrCode) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.share_qr_platform_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(
                        when {
                            isResolvingQrLink -> R.string.share_qr_status_resolving
                            isDirectMatched -> R.string.share_qr_status_direct
                            else -> R.string.share_qr_status_fallback
                        }
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isDirectMatched) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ShareQrPlatform.entries.forEach { platform ->
                    val selected = qrPlatform == platform
                    FilterChip(
                        selected = selected,
                        onClick = {
                            qrPlatform = platform
                            prefs.edit().putString("share_qr_platform", platform.name).apply()
                        },
                        label = { Text(stringResource(platform.labelRes), fontSize = 11.sp) }
                    )
                }
            }
        }

        // 歌词挑选与字号调节（仅在「歌词金句」模式下显示）
        if (mode == ShareCardMode.LYRICS && hasLyrics) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.share_lyric_font_size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${(lyricFontScale * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Slider(
                    value = lyricFontScale,
                    onValueChange = { lyricFontScale = it },
                    valueRange = 0.75f..1.35f,
                    modifier = Modifier.weight(1f).height(28.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.share_pick_lyrics_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            val lyricListState = rememberLazyListState()
            LaunchedEffect(mode) {
                val target = nonBlankLyrics.indexOfFirst { it.first >= currentLyricIndex }.coerceAtLeast(0)
                lyricListState.scrollToItem((target - 1).coerceAtLeast(0))
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.White.copy(alpha = 0.05f),
                border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.10f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 120.dp)
            ) {
                LazyColumn(
                    state = lyricListState,
                    contentPadding = PaddingValues(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(nonBlankLyrics) { _, (origIndex, line) ->
                        val isPicked = origIndex in selectedIndices
                        Surface(
                            onClick = {
                                selectedIndices = when {
                                    isPicked && selectedIndices.size > 1 -> selectedIndices - origIndex
                                    !isPicked && selectedIndices.size < 4 -> selectedIndices + origIndex
                                    !isPicked -> selectedIndices.drop(1) + origIndex
                                    else -> selectedIndices
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isPicked) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                            else Color.Transparent
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (isPicked) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (isPicked) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    line.text,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isPicked) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // 底部操作栏：复制文本 + NFC 碰一碰 + 系统图片分享
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val infoText = buildShareCopyText(
                        title = title,
                        artist = artist,
                        specLabel = effectiveSpecLabel,
                        selectedLyrics = if (mode == ShareCardMode.LYRICS) selectedLines else emptyList(),
                        includeTranslation = showTranslation,
                        searchUrl = qrSearchUrl
                    )
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("AURALIS Song", infoText))
                    Toast.makeText(context, context.getString(R.string.share_copied_toast), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.share_action_copy), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }

            if (nfcSupported) {
                FilledTonalButton(
                    onClick = { showNfcStudio = true },
                    modifier = Modifier.weight(1.05f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Filled.Nfc, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.nfc_share_btn), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }

            Button(
                enabled = previewBitmap != null && !isExporting,
                onClick = {
                    val bmp = previewBitmap ?: return@Button
                    isExporting = true
                    scope.launch {
                        val sharedUri = withContext(Dispatchers.IO) {
                            saveShareCardAndGetUri(context, bmp)
                        }
                        isExporting = false
                        if (sharedUri != null) {
                            val captionText = buildShareCopyText(
                                title = title,
                                artist = artist,
                                specLabel = effectiveSpecLabel,
                                selectedLyrics = if (mode == ShareCardMode.LYRICS) selectedLines else emptyList(),
                                includeTranslation = showTranslation,
                                searchUrl = qrSearchUrl
                            )
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "image/png"
                                putExtra(Intent.EXTRA_STREAM, sharedUri)
                                putExtra(Intent.EXTRA_TITLE, "《$title》- $artist")
                                putExtra(Intent.EXTRA_SUBJECT, "《$title》- $artist")
                                putExtra(Intent.EXTRA_TEXT, captionText)
                                clipData = ClipData.newRawUri("AURALIS Share Card", sharedUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(
                                Intent.createChooser(sendIntent, context.getString(R.string.action_share_song))
                            )
                            onClose()
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.share_generate_failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                modifier = Modifier.weight(1.25f)
            ) {
                if (isExporting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Share, null, Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.share_action_image), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    if (showNfcStudio) {
        val activeShareLyrics = if (mode == ShareCardMode.LYRICS) selectedLines.take(2) else emptyList()
        NfcShareStudioDialog(
            title = title,
            artist = artist,
            album = album,
            coverBitmap = coverBitmap,
            albumPalette = albumPalette,
            specLabel = effectiveSpecLabel,
            cardMode = mode,
            bgStyle = bgStyle,
            sharedLyrics = activeShareLyrics.map { it.text },
            sharedTranslations = if (showTranslation) {
                activeShareLyrics.map { it.translation.orEmpty() }
            } else {
                emptyList()
            },
            selectedPlatform = qrPlatform,
            directMatchedUrl = resolvedDirectUrl,
            onSelectPlatform = { platform ->
                qrPlatform = platform
                prefs.edit().putString("share_qr_platform", platform.name).apply()
            },
            onDismiss = { showNfcStudio = false }
        )
    }
}

/**
 * Precision dark charcoal vinyl artwork placeholder with metallic micro-grooves
 * and titanium spindle—replaces random rainbow hash tiles whenever cover art is unavailable.
 */
@Composable
internal fun ObsidianVinylFallbackArt(
    modifier: Modifier = Modifier,
    discFraction: Float = 0.74f
) {
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(Color(0xFF1E232D), Color(0xFF0D0F14))
            )
        ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = (size.minDimension * 0.5f) * discFraction
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF1F2430), Color(0xFF0C0E13)),
                    center = c,
                    radius = r
                ),
                radius = r,
                center = c
            )
            drawCircle(
                color = Color(0xFFD6DFEE).copy(alpha = 0.22f),
                radius = r,
                center = c,
                style = Stroke(width = 1.dp.toPx())
            )
            // Subtle vinyl micro-grooves
            for (step in listOf(0.82f, 0.68f, 0.54f)) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.08f),
                    radius = r * step,
                    center = c,
                    style = Stroke(width = 0.7.dp.toPx())
                )
            }
            // Diagonal silver light sheen arc
            drawArc(
                color = Color(0xFFD6DFEE).copy(alpha = 0.20f),
                startAngle = 210f,
                sweepAngle = 52f,
                useCenter = false,
                topLeft = Offset(c.x - r * 0.74f, c.y - r * 0.74f),
                size = androidx.compose.ui.geometry.Size(r * 1.48f, r * 1.48f),
                style = Stroke(width = 1.4.dp.toPx())
            )
            // Titanium center label & spindle
            drawCircle(
                color = Color(0xFF282E3B),
                radius = r * 0.28f,
                center = c
            )
            drawCircle(
                color = Color(0xFFD6DFEE).copy(alpha = 0.45f),
                radius = r * 0.28f,
                center = c,
                style = Stroke(width = 0.8.dp.toPx())
            )
            drawCircle(
                color = Color(0xFFD6DFEE),
                radius = (r * 0.08f).coerceAtLeast(1.8.dp.toPx()),
                center = c
            )
        }
    }
}

@Composable
private fun NfcShareStudioDialog(
    title: String,
    artist: String,
    album: String,
    coverBitmap: Bitmap?,
    albumPalette: AlbumPalette?,
    specLabel: String?,
    cardMode: ShareCardMode,
    bgStyle: ShareCardBgStyle,
    sharedLyrics: List<String>,
    sharedTranslations: List<String>,
    selectedPlatform: ShareQrPlatform,
    directMatchedUrl: String?,
    onSelectPlatform: (ShareQrPlatform) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val haptics = rememberAuralisHaptics()
    val glass = rememberGlassSurfaceStyle(strong = true)
    var writeStickerMode by remember { mutableStateOf(false) }
    var nfcEnabled by remember { mutableStateOf(NfcSongShareManager.isNfcEnabled(context)) }
    var resumeTick by remember { mutableIntStateOf(0) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val lastTapAt by NfcSongShareManager.lastTapEventAtMs.collectAsState()
    var peerDelivered by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        nfcEnabled = NfcSongShareManager.isNfcEnabled(context)
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                nfcEnabled = NfcSongShareManager.isNfcEnabled(context)
                resumeTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        val nfcReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) {
                    val state = intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, -1)
                    nfcEnabled = state == NfcAdapter.STATE_ON || NfcSongShareManager.isNfcEnabled(context)
                    if (state == NfcAdapter.STATE_ON) {
                        resumeTick += 1
                    }
                }
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                nfcReceiver,
                IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED
            )
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            runCatching { context.unregisterReceiver(nfcReceiver) }
        }
    }

    val themeAccent = MaterialTheme.colorScheme.primary
    val platinumSilver = Color(0xFFD6DFEE)
    val auroraColor = if (coverBitmap != null && albumPalette != null) {
        albumPalette.primary.ensureReadableOnDark(0.65f)
    } else {
        themeAccent
    }
    val coverImg = remember(coverBitmap) { coverBitmap?.asImageBitmap() }

    val outgoingUrl = remember(selectedPlatform, title, artist, directMatchedUrl) {
        directMatchedUrl ?: ShareCardQrHelper.buildSearchUrl(selectedPlatform, title, artist)
    }
    val payload = remember(
        title, artist, album, selectedPlatform, outgoingUrl, specLabel,
        cardMode, bgStyle, sharedLyrics, sharedTranslations
    ) {
        NfcTrackSharePayload(
            title = title,
            artist = artist,
            album = album,
            platform = selectedPlatform,
            url = outgoingUrl,
            specLabel = specLabel,
            cardMode = cardMode.name,
            bgStyle = bgStyle.name,
            lyrics = sharedLyrics,
            lyricTranslations = sharedTranslations
        )
    }

    LaunchedEffect(lastTapAt) {
        if (lastTapAt > 0L && !writeStickerMode) {
            peerDelivered = true
            haptics.confirm()
            statusBanner = true to context.getString(R.string.nfc_peer_read_success)
        }
    }

    DisposableEffect(writeStickerMode, payload, nfcEnabled, resumeTick) {
        nfcEnabled = NfcSongShareManager.isNfcEnabled(context)
        if (nfcEnabled) {
            if (!writeStickerMode) {
                NfcSongShareManager.startHceBroadcast(activity, payload)
            } else {
                activity?.let { act ->
                    NfcSongShareManager.enableWriteStickerMode(act, payload) { ok, msg ->
                        if (ok) haptics.confirm()
                        statusBanner = ok to msg
                    }
                }
            }
        }
        onDispose {
            NfcSongShareManager.endStudioSession(activity)
        }
    }

    val radarTransition = rememberInfiniteTransition(label = "nfcRadar")
    val radarPhase by radarTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radarPhase"
    )

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = glass.fill,
            border = BorderStroke(0.9.dp, glass.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            ApplyDialogBlur()
            Box(modifier = Modifier.fillMaxWidth()) {
                // Subtle top obsidian/aurora glow unified with theme accent (never screaming red/green)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    auroraColor.copy(alpha = 0.22f),
                                    themeAccent.copy(alpha = 0.08f),
                                    Color.Transparent
                                )
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Header row: title + sticker mode toggle + close
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = themeAccent.copy(alpha = 0.16f),
                                border = BorderStroke(0.6.dp, platinumSilver.copy(alpha = 0.28f))
                            ) {
                                Icon(
                                    Icons.Filled.Nfc,
                                    contentDescription = null,
                                    tint = platinumSilver,
                                    modifier = Modifier.padding(6.dp).size(15.dp)
                                )
                            }
                            Text(
                                text = stringResource(
                                    if (writeStickerMode) R.string.nfc_mode_sticker else R.string.nfc_panel_title
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(
                                selected = writeStickerMode,
                                onClick = {
                                    haptics.tap()
                                    statusBanner = null
                                    peerDelivered = false
                                    nfcEnabled = NfcSongShareManager.isNfcEnabled(context)
                                    writeStickerMode = !writeStickerMode
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Style,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        stringResource(R.string.nfc_sticker_pill),
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                            IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // Mini song preview card (cover/vinyl + title/artist + platinum Hi-Res badge + lyric quote)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White.copy(alpha = 0.05f),
                        border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.12f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.16f)),
                                    modifier = Modifier.size(52.dp),
                                    color = Color(0xFF10131B)
                                ) {
                                    if (coverImg != null) {
                                        Image(
                                            bitmap = coverImg,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        ObsidianVinylFallbackArt(modifier = Modifier.fillMaxSize())
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (artist.isNotBlank()) {
                                        Text(
                                            text = artist,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (!specLabel.isNullOrBlank()) {
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = specLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.sp,
                                            color = platinumSilver,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            if (cardMode == ShareCardMode.LYRICS && sharedLyrics.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                Spacer(Modifier.height(7.dp))
                                Text(
                                    text = "“${sharedLyrics.joinToString(" / ")}”",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = platinumSilver.copy(alpha = 0.88f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    // Concentric 3-ring NFC acoustic radar pulse (unified obsidian-platinum / emerald when delivered)
                    val activeRingColor = if (peerDelivered) Color(0xFF4ADE80) else themeAccent
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(126.dp)) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val minR = size.minDimension * 0.26f
                            val maxR = size.minDimension * 0.49f
                            if (nfcEnabled) {
                                for (i in 0..2) {
                                    val phase = (radarPhase + i / 3f) % 1f
                                    val radius = minR + (maxR - minR) * phase
                                    val alpha = (1f - phase) * 0.46f
                                    drawCircle(
                                        color = activeRingColor.copy(alpha = alpha),
                                        radius = radius,
                                        center = center,
                                        style = Stroke(width = 2.dp.toPx())
                                    )
                                }
                            } else {
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.12f),
                                    radius = maxR * 0.78f,
                                    center = center,
                                    style = Stroke(width = 1.5.dp.toPx())
                                )
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = activeRingColor.copy(alpha = 0.22f),
                            border = BorderStroke(1.2.dp, activeRingColor.copy(alpha = 0.65f)),
                            shadowElevation = 10.dp,
                            modifier = Modifier.size(64.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = when {
                                        peerDelivered -> Icons.Filled.CheckCircle
                                        writeStickerMode -> Icons.Outlined.Style
                                        else -> Icons.Filled.Nfc
                                    },
                                    contentDescription = null,
                                    tint = activeRingColor,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    val platformName = stringResource(selectedPlatform.labelRes)
                    Text(
                        text = when {
                            writeStickerMode -> stringResource(R.string.nfc_sticker_hint)
                            else -> stringResource(R.string.nfc_send_hint, platformName)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp
                    )

                    Spacer(Modifier.height(14.dp))
                    Text(
                        stringResource(R.string.nfc_target_app_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ShareQrPlatform.entries.forEach { platform ->
                            val isChosen = selectedPlatform == platform
                            Surface(
                                onClick = {
                                    haptics.tap()
                                    onSelectPlatform(platform)
                                },
                                shape = CircleShape,
                                color = if (isChosen) themeAccent.copy(alpha = 0.18f)
                                else Color.White.copy(alpha = 0.05f),
                                border = BorderStroke(
                                    width = if (isChosen) 1.1.dp else 0.7.dp,
                                    color = if (isChosen) platinumSilver.copy(alpha = 0.72f)
                                    else Color.White.copy(alpha = 0.12f)
                                )
                            ) {
                                Text(
                                    text = stringResource(platform.labelRes),
                                    fontSize = 11.sp,
                                    fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isChosen) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    if (!nfcEnabled) {
                        Spacer(Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    stringResource(R.string.nfc_disabled_warning),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { NfcSongShareManager.openNfcSettings(context) }) {
                                    Text(stringResource(R.string.nfc_open_settings))
                                }
                            }
                        }
                    } else if (statusBanner != null) {
                        val (ok, msg) = statusBanner!!
                        Spacer(Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (ok) Color(0xFF00C853).copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            border = BorderStroke(
                                0.7.dp,
                                if (ok) Color(0xFF00E676).copy(alpha = 0.40f) else Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                msg,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = if (ok) Color(0xFF69F0AE) else MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildShareSpecLabel(spec: AudioSpec?, audioPath: String): String? {
    val ext = File(audioPath).extension.uppercase()
    if (spec == null) return ext.takeIf { it.isNotBlank() }
    val parts = mutableListOf<String>()
    if (ext.isNotBlank()) parts += ext else parts += spec.level.label
    if (spec.sampleRate > 0) {
        val khz = if (spec.sampleRate % 1000 == 0) "${spec.sampleRate / 1000}kHz"
        else String.format(java.util.Locale.US, "%.1fkHz", spec.sampleRate / 1000.0)
        parts += khz
    }
    if (spec.bitDepth > 0) parts += "${spec.bitDepth}-bit"
    else if (spec.bitRate > 0) parts += "${spec.bitRate / 1000}kbps"
    return parts.joinToString(" · ").takeIf { it.isNotBlank() }
}

internal fun buildShareCopyText(
    title: String,
    artist: String,
    specLabel: String?,
    selectedLyrics: List<LrcLine>,
    includeTranslation: Boolean,
    searchUrl: String? = null
): String = buildString {
    append("《").append(title).append("》- ").append(artist)
    if (!specLabel.isNullOrBlank()) {
        append(" · [").append(specLabel).append("]")
    }
    if (selectedLyrics.isNotEmpty()) {
        append("\n\n")
        selectedLyrics.forEachIndexed { idx, line ->
            if (idx > 0) append("\n")
            append(line.text)
            if (includeTranslation && !line.translation.isNullOrBlank()) {
                append("\n").append(line.translation)
            }
        }
    }
    if (!searchUrl.isNullOrBlank()) {
        append("\n\n").append(searchUrl)
    }
}

internal fun saveShareCardAndGetUri(context: Context, bmp: Bitmap): Uri? = try {
    val dir = File(context.cacheDir, "share_cards").apply { mkdirs() }
    dir.listFiles()?.forEach { old -> old.delete() }
    val outFile = File(dir, "auralis_card_${System.currentTimeMillis()}.png")
    FileOutputStream(outFile).use { fos ->
        bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
    }
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
} catch (_: Exception) {
    null
}

/** 离屏渲染 1080×1440 高清分享卡片 PNG。 */
internal fun renderShareCardBitmap(
    context: Context,
    title: String,
    artist: String,
    album: String,
    cover: Bitmap?,
    palette: AlbumPalette?,
    seedPath: String,
    mode: ShareCardMode,
    bgStyle: ShareCardBgStyle,
    specLabel: String?,
    selectedLyrics: List<LrcLine>,
    includeTranslation: Boolean,
    lyricFontScale: Float = 1.0f,
    qrBitmap: Bitmap? = null,
    qrCaption: String? = null
): Bitmap {
    val w = 1080
    val h = 1440
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    val rawAccent = palette?.primary ?: Color(0xFF7EB8F7)
    val readableAccent = rawAccent.ensureReadableOnDark(0.68f).toArgb()
    val secondaryColor = (palette?.secondary ?: Color(0xFF1A2848)).toArgb()

    // 1. 背景层
    if (bgStyle == ShareCardBgStyle.COVER_GLOW) {
        val topTint = darkenColor(rawAccent.toArgb(), 0.24f)
        val midTint = darkenColor(secondaryColor, 0.16f)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(topTint, midTint, 0xFF07090F.toInt()),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.28f, h * 0.24f, w * 0.85f,
                intArrayOf(withAlpha(readableAccent, 0.26f), 0x00000000),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), glowPaint)
    } else {
        canvas.drawColor(0xFF090B11.toInt())
        val subtleGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.5f, h * 0.22f, w * 0.75f,
                intArrayOf(withAlpha(readableAccent, 0.12f), 0x00000000),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), subtleGlow)
    }

    val padX = 92f
    val contentW = w - padX * 2f

    if (mode == ShareCardMode.COVER) {
        val artSize = 700f
        val artLeft = (w - artSize) / 2f
        val artTop = 122f
        drawRoundedCover(canvas, cover, seedPath, artLeft, artTop, artSize, 42f)

        val titleY = artTop + artSize + 60f
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF5F7FA.toInt()
            textSize = 54f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val titleLayout = StaticLayout.Builder.obtain(title, 0, title.length, titlePaint, contentW.toInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(2)
            .build()
        canvas.save()
        canvas.translate(padX, titleY)
        titleLayout.draw(canvas)
        canvas.restore()

        val artistY = titleY + titleLayout.height + 16f
        val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(0xFFE6ECF5.toInt(), 0.78f)
            textSize = 33f
        }
        val artistLine = if (album.isNotBlank() && album != "<unknown>") "$artist · $album" else artist
        val artistLayout = StaticLayout.Builder.obtain(artistLine, 0, artistLine.length, artistPaint, contentW.toInt())
            .setMaxLines(2)
            .build()
        canvas.save()
        canvas.translate(padX, artistY)
        artistLayout.draw(canvas)
        canvas.restore()
    } else {
        val thumbSize = 152f
        val thumbTop = 110f
        drawRoundedCover(canvas, cover, seedPath, padX, thumbTop, thumbSize, 24f)

        val metaLeft = padX + thumbSize + 30f
        val metaW = (w - padX - metaLeft).toInt().coerceAtLeast(100)
        val headerTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF5F7FA.toInt()
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val headerTitle = StaticLayout.Builder.obtain(title, 0, title.length, headerTitlePaint, metaW)
            .setMaxLines(2).build()
        canvas.save()
        canvas.translate(metaLeft, thumbTop + 18f)
        headerTitle.draw(canvas)
        canvas.restore()

        val headerArtistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(0xFFE6ECF5.toInt(), 0.72f)
            textSize = 27f
        }
        val headerArtist = StaticLayout.Builder.obtain(artist, 0, artist.length, headerArtistPaint, metaW)
            .setMaxLines(1).build()
        canvas.save()
        canvas.translate(metaLeft, thumbTop + 26f + headerTitle.height)
        headerArtist.draw(canvas)
        canvas.restore()

        val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(readableAccent, 0.72f)
            textSize = 124f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        canvas.drawText("“", padX - 6f, 420f, quotePaint)

        var cursorY = 462f
        val baseLyricSize = when {
            selectedLyrics.size <= 2 -> 50f
            selectedLyrics.size == 3 -> 43f
            else -> 38f
        }
        val lyricSize = (baseLyricSize * lyricFontScale).coerceIn(26f, 70f)
        val lyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF7F9FC.toInt()
            textSize = lyricSize
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val transPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(0xFFD8E0EE.toInt(), 0.70f)
            textSize = lyricSize * 0.66f
        }
        val maxLyricsBottom = 1145f
        selectedLyrics.forEach { line ->
            if (cursorY > maxLyricsBottom) return@forEach
            val lLayout = StaticLayout.Builder.obtain(line.text, 0, line.text.length, lyricPaint, contentW.toInt())
                .setLineSpacing(6f, 1.15f)
                .setMaxLines(3)
                .build()
            canvas.save()
            canvas.translate(padX, cursorY)
            lLayout.draw(canvas)
            canvas.restore()
            cursorY += lLayout.height + 10f

            if (includeTranslation && !line.translation.isNullOrBlank() && cursorY < maxLyricsBottom) {
                val tText = line.translation
                val tLayout = StaticLayout.Builder.obtain(tText, 0, tText.length, transPaint, contentW.toInt())
                    .setLineSpacing(4f, 1.1f)
                    .setMaxLines(2)
                    .build()
                canvas.save()
                canvas.translate(padX, cursorY)
                tLayout.draw(canvas)
                canvas.restore()
                cursorY += tLayout.height + 24f
            } else {
                cursorY += 20f
            }
        }
    }

    // 底部 Footer：分隔线 + 音质徽章 + AURALIS 品牌 + 可选搜歌二维码
    val footerTop = 1218f
    val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(0xFFFFFFFF.toInt(), 0.14f)
        strokeWidth = 2f
    }
    canvas.drawLine(padX, footerTop, w - padX, footerTop, dividerPaint)

    val logoBmp = try {
        BitmapFactory.decodeResource(context.resources, R.drawable.auralis_logo)
    } catch (_: Exception) {
        null
    }
    val brandTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF2F5FA.toInt()
        textSize = 29f
        letterSpacing = 0.08f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val subBrandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(0xFFDCE4F2.toInt(), 0.56f)
        textSize = 20f
    }
    val brandName = "AURALIS"
    val subText = "Hi-Res Audio"
    val brandTextW = maxOf(brandTextPaint.measureText(brandName), subBrandPaint.measureText(subText))
    val logoSize = 60f

    if (qrBitmap != null) {
        // 左侧：AURALIS 品牌标志 + 下方音质规格徽章
        val brandTop = footerTop + 34f
        var textX = padX
        if (logoBmp != null) {
            val logoRect = RectF(padX, brandTop, padX + logoSize, brandTop + logoSize)
            val save = canvas.save()
            val path = Path().apply { addRoundRect(logoRect, 15f, 15f, Path.Direction.CW) }
            canvas.clipPath(path)
            canvas.drawBitmap(logoBmp, null, logoRect, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restoreToCount(save)
            textX = padX + logoSize + 16f
        }
        canvas.drawText(brandName, textX, brandTop + 29f, brandTextPaint)
        canvas.drawText(subText, textX, brandTop + 54f, subBrandPaint)

        if (!specLabel.isNullOrBlank()) {
            drawSpecPill(canvas, specLabel, readableAccent, padX, footerTop + 114f)
        }

        // 右侧：白底圆角搜歌二维码卡片 + 底部提示文字
        val qrCardSize = 128f
        val qrLeft = w - padX - qrCardSize
        val qrTop = footerTop + 28f
        val qrCardRect = RectF(qrLeft, qrTop, qrLeft + qrCardSize, qrTop + qrCardSize)
        val qrBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF5F7FA.toInt() }
        canvas.drawRoundRect(qrCardRect, 16f, 16f, qrBgPaint)
        val qrInset = 8f
        val qrDst = RectF(qrLeft + qrInset, qrTop + qrInset, qrLeft + qrCardSize - qrInset, qrTop + qrCardSize - qrInset)
        canvas.drawBitmap(qrBitmap, null, qrDst, Paint(Paint.FILTER_BITMAP_FLAG))

        if (!qrCaption.isNullOrBlank()) {
            val captionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(0xFFDCE4F2.toInt(), 0.72f)
                textSize = 18f
            }
            val capW = captionPaint.measureText(qrCaption)
            val capX = (qrLeft + (qrCardSize - capW) / 2f).coerceAtMost(w - padX - capW)
            canvas.drawText(qrCaption, capX, qrTop + qrCardSize + 24f, captionPaint)
        }
    } else {
        // 无二维码：左放音质徽章，右放 AURALIS 品牌水印
        if (!specLabel.isNullOrBlank()) {
            drawSpecPill(canvas, specLabel, readableAccent, padX, footerTop + 48f)
        }
        val logoRight = w - padX
        val logoTop = footerTop + 46f
        if (logoBmp != null) {
            val logoStartX = logoRight - brandTextW - 18f - logoSize
            val logoRect = RectF(logoStartX, logoTop, logoStartX + logoSize, logoTop + logoSize)
            val save = canvas.save()
            val path = Path().apply { addRoundRect(logoRect, 15f, 15f, Path.Direction.CW) }
            canvas.clipPath(path)
            canvas.drawBitmap(logoBmp, null, logoRect, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restoreToCount(save)
            val textX = logoStartX + logoSize + 16f
            canvas.drawText(brandName, textX, logoTop + 29f, brandTextPaint)
            canvas.drawText(subText, textX, logoTop + 54f, subBrandPaint)
        } else {
            canvas.drawText(brandName, logoRight - brandTextPaint.measureText(brandName), logoTop + 38f, brandTextPaint)
        }
    }

    return bmp
}

private fun drawSpecPill(canvas: Canvas, specLabel: String, accentArgb: Int, left: Float, top: Float) {
    val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentArgb
        textSize = 23f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val badgeW = badgePaint.measureText(specLabel) + 36f
    val badgeRect = RectF(left, top, left + badgeW, top + 52f)
    val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(accentArgb, 0.14f) }
    val badgeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        color = withAlpha(accentArgb, 0.42f)
    }
    canvas.drawRoundRect(badgeRect, 26f, 26f, badgeFill)
    canvas.drawRoundRect(badgeRect, 26f, 26f, badgeStroke)
    canvas.drawText(specLabel, left + 18f, top + 34f, badgePaint)
}

private fun drawRoundedCover(
    canvas: Canvas,
    cover: Bitmap?,
    seedPath: String,
    left: Float,
    top: Float,
    size: Float,
    radius: Float
) {
    val rect = RectF(left, top, left + size, top + size)
    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x70000000
        maskFilter = BlurMaskFilter(26f, BlurMaskFilter.Blur.NORMAL)
    }
    canvas.drawRoundRect(
        RectF(left, top + 14f, left + size, top + size + 14f),
        radius, radius, shadowPaint
    )

    val save = canvas.save()
    val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
    canvas.clipPath(clip)
    if (cover != null) {
        val scale = maxOf(size / cover.width.toFloat(), size / cover.height.toFloat())
        val drawW = cover.width * scale
        val drawH = cover.height * scale
        val dx = left + (size - drawW) / 2f
        val dy = top + (size - drawH) / 2f
        val dst = RectF(dx, dy, dx + drawW, dy + drawH)
        canvas.drawBitmap(cover, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    } else {
        val grad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, top, left + size, top + size,
                intArrayOf(0xFF1F2532.toInt(), 0xFF12151C.toInt(), 0xFF0B0D12.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, grad)
        val cx = left + size * 0.5f
        val cy = top + size * 0.5f
        val maxR = size * 0.36f
        val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = withAlpha(0xFFD6DFEE.toInt(), 0.14f)
        }
        for (factor in floatArrayOf(1.0f, 0.80f, 0.62f, 0.44f)) {
            canvas.drawCircle(cx, cy, maxR * factor, groovePaint)
        }
        val spindlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFD6DFEE.toInt()
        }
        canvas.drawCircle(cx, cy, maxR * 0.12f, spindlePaint)
    }
    canvas.restoreToCount(save)

    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        color = withAlpha(0xFFFFFFFF.toInt(), 0.16f)
    }
    canvas.drawRoundRect(rect, radius, radius, borderPaint)
}

private fun withAlpha(argb: Int, alphaFraction: Float): Int {
    val a = (alphaFraction.coerceIn(0f, 1f) * 255f).toInt()
    return (argb and 0x00FFFFFF) or (a shl 24)
}

private fun darkenColor(argb: Int, factor: Float): Int {
    val r = (((argb shr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
    val g = (((argb shr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
    val b = ((argb and 0xFF) * factor).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}

/**
 * Generates a crisp 1080x1440 Obsidian-Platinum Listening Digest poster from the user's
 * listening history summary (plays, hours, unique tracks, top-1 hero cover & top 3 favorite songs).
 */
internal fun renderListeningDigestBitmap(
    context: Context,
    periodTitle: String,
    playsValue: String,
    playsLabel: String,
    durationValue: String,
    durationLabel: String,
    uniqueValue: String,
    uniqueLabel: String,
    topSongs: List<PeriodTopSong>,
    topCover: Bitmap?,
    topPalette: AlbumPalette?
): Bitmap {
    val w = 1080
    val h = 1440
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)

    val rawAccent = topPalette?.primary ?: Color(0xFF8AA8D8)
    val readableAccent = rawAccent.ensureReadableOnDark(0.72f).toArgb()
    val platinum = 0xFFD6DFEE.toInt()
    val emerald = 0xFF4ADE80.toInt()

    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(
                darkenColor(rawAccent.toArgb(), 0.22f),
                0xFF0E121B.toInt(),
                0xFF07090D.toInt()
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

    val cardRect = RectF(56f, 64f, w - 56f, h - 64f)
    val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(0xFF141824.toInt(), 0.72f)
    }
    canvas.drawRoundRect(cardRect, 44f, 44f, cardPaint)
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = withAlpha(platinum, 0.18f)
    }
    canvas.drawRoundRect(cardRect, 44f, 44f, borderPaint)

    val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = platinum
        textSize = 28f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText(context.getString(R.string.history_digest_subtitle), 108f, 146f, subPaint)

    val periodPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 54f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText(periodTitle, 108f, 222f, periodPaint)

    val heroSize = 360f
    val heroLeft = 108f
    val heroTop = 276f
    drawRoundedCover(
        canvas = canvas,
        cover = topCover,
        seedPath = topSongs.firstOrNull()?.song?.data ?: periodTitle,
        left = heroLeft,
        top = heroTop,
        size = heroSize,
        radius = 34f
    )

    // Stats stack alongside Hero cover
    val statX = heroLeft + heroSize + 44f
    val valPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 46f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val lblPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(platinum, 0.72f)
        textSize = 24f
    }
    var statY = heroTop + 62f
    listOf(playsValue to playsLabel, durationValue to durationLabel, uniqueValue to uniqueLabel).forEach { (v, l) ->
        canvas.drawText(v, statX, statY, valPaint)
        canvas.drawText(l, statX, statY + 34f, lblPaint)
        statY += 116f
    }

    // Divider
    val divPaint = Paint().apply {
        strokeWidth = 2f
        color = withAlpha(platinum, 0.14f)
    }
    canvas.drawLine(108f, heroTop + heroSize + 52f, w - 108f, heroTop + heroSize + 52f, divPaint)

    val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = readableAccent
        textSize = 28f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText(context.getString(R.string.history_digest_top_tracks), 108f, heroTop + heroSize + 114f, sectionPaint)

    val rowTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 34f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val rowSubPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(platinum, 0.72f)
        textSize = 25f
    }
    val rankPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = emerald
        textSize = 34f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    var rowY = heroTop + heroSize + 190f
    topSongs.take(3).forEachIndexed { idx, entry ->
        val rowBox = RectF(108f, rowY - 56f, w - 108f, rowY + 62f)
        canvas.drawRoundRect(
            rowBox,
            24f,
            24f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(0xFFFFFFFF.toInt(), 0.05f) }
        )
        canvas.drawText("#${idx + 1}", 138f, rowY + 8f, rankPaint)
        val safeTitle = entry.song.title.take(26) + if (entry.song.title.length > 26) "…" else ""
        val safeSub = "${entry.song.artist} · ${entry.periodPlays}×"
        canvas.drawText(safeTitle, 218f, rowY - 4f, rowTitlePaint)
        canvas.drawText(safeSub.take(42), 218f, rowY + 34f, rowSubPaint)
        rowY += 146f
    }

    val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(platinum, 0.58f)
        textSize = 24f
    }
    canvas.drawText(context.getString(R.string.history_digest_footer), 108f, h - 114f, footerPaint)
    return bmp
}

/**
 * Flagship NFC Receive Card:
 * - Automatically resolves local library copy + album artwork & real audio spec.
 * - Falls back to CoverFetcher remote art or precision ObsidianVinylFallbackArt (no random muddy tinting).
 * - Displays sender's card recipe (lyrics/translations/mode) and exposes Share/Save PNG card export.
 * - Promotes "Play from Library" as primary CTA whenever a local copy exists.
 */
@Composable
internal fun NfcReceivedTrackCardDialog(
    payload: NfcTrackSharePayload,
    localMatch: Song?,
    dialogGlassFill: Color,
    onPlayLocal: (Song) -> Unit,
    onSearchLibrary: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberAuralisHaptics()
    val platformLabel = stringResource(payload.platform.labelRes)
    val cleanQuery = remember(payload.title, payload.artist) {
        ShareCardQrHelper.cleanQueryParts(payload.title, payload.artist)
    }

    var fetchedCover by remember(payload, localMatch?.data) { mutableStateOf<Bitmap?>(null) }
    var localSpecLabel by remember(localMatch?.data) { mutableStateOf<String?>(null) }
    var isExportingCard by remember { mutableStateOf(false) }

    LaunchedEffect(payload, localMatch?.data) {
        fetchedCover = null
        localSpecLabel = null
        if (localMatch != null) {
            localSpecLabel = buildShareSpecLabel(AudioCache.quickSpec(localMatch), localMatch.data)
            val localBmp = CoverArtCache.loadAnyLocal(context, localMatch.data)
            if (localBmp != null) {
                fetchedCover = localBmp
            }
            val diskSpec = withContext(Dispatchers.IO) {
                AudioCache.loadFromDisk(context, localMatch)?.spec
            }
            if (diskSpec != null) {
                localSpecLabel = buildShareSpecLabel(diskSpec, localMatch.data)
            }
        }
        if (fetchedCover == null) {
            val remoteBmp = withTimeoutOrNull(4500L) {
                runCatching {
                    CoverFetcher.fetchHighResCover(
                        context = context,
                        title = cleanQuery.first.ifBlank { payload.title },
                        artist = cleanQuery.second.ifBlank { payload.artist }
                    )
                }.getOrNull()
            }
            if (remoteBmp != null) {
                fetchedCover = remoteBmp
            }
        }
    }

    val coverPalette = remember(fetchedCover, localMatch?.data, payload.title) {
        fetchedCover?.let { bmp ->
            CoverColorExtractor.extract(bmp, (localMatch?.data ?: payload.title).hashCode())
        }
    }
    val coverImageBitmap = remember(fetchedCover) { fetchedCover?.asImageBitmap() }

    val themeAccent = MaterialTheme.colorScheme.primary
    val platinumTint = Color(0xFFD6DFEE)
    val glowAccent = if (coverPalette != null && !coverPalette.isMonochrome) {
        coverPalette.primary.ensureReadableOnDark(0.66f)
    } else {
        themeAccent
    }
    val displaySpec = localSpecLabel ?: payload.specLabel
    val lrcPreviewLines = remember(payload.lyrics, payload.lyricTranslations) {
        payload.lyrics.mapIndexed { idx, line ->
            LrcLine(
                timeMs = 0L,
                text = line,
                translation = payload.lyricTranslations.getOrNull(idx)?.takeIf { it.isNotBlank() }
            )
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = dialogGlassFill,
            border = BorderStroke(0.9.dp, Color.White.copy(alpha = 0.16f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            ApplyDialogBlur()
            Box(modifier = Modifier.fillMaxWidth()) {
                // Unified obsidian-aurora glow derived strictly from real album cover or app theme primary
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    glowAccent.copy(alpha = 0.24f),
                                    themeAccent.copy(alpha = 0.08f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Header row: status capsule + save/share card + close
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.16f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Nfc,
                                    contentDescription = null,
                                    tint = platinumTint,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    stringResource(R.string.nfc_received_dialog_title),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                enabled = !isExportingCard,
                                onClick = {
                                    haptics.tap()
                                    isExportingCard = true
                                    scope.launch {
                                        val shareUrl = payload.resolvedUrl()
                                        val cardUri = withContext(Dispatchers.Default) {
                                            val qrBmp = ShareCardQrHelper.renderQrBitmap(shareUrl, 220)
                                            val cardMode = if (payload.cardMode == ShareCardMode.LYRICS.name && lrcPreviewLines.isNotEmpty()) {
                                                ShareCardMode.LYRICS
                                            } else {
                                                ShareCardMode.COVER
                                            }
                                            val bgMode = if (payload.bgStyle == ShareCardBgStyle.OBSIDIAN.name) {
                                                ShareCardBgStyle.OBSIDIAN
                                            } else {
                                                ShareCardBgStyle.COVER_GLOW
                                            }
                                            val rendered = renderShareCardBitmap(
                                                context = context,
                                                title = payload.title,
                                                artist = payload.artist,
                                                album = payload.album,
                                                cover = fetchedCover,
                                                palette = coverPalette,
                                                seedPath = localMatch?.data ?: payload.title,
                                                mode = cardMode,
                                                bgStyle = bgMode,
                                                specLabel = displaySpec,
                                                selectedLyrics = lrcPreviewLines,
                                                includeTranslation = lrcPreviewLines.any { !it.translation.isNullOrBlank() },
                                                qrBitmap = qrBmp,
                                                qrCaption = context.getString(R.string.share_qr_scan_caption, platformLabel)
                                            )
                                            saveShareCardAndGetUri(context, rendered)
                                        }
                                        isExportingCard = false
                                        if (cardUri != null) {
                                            val caption = buildShareCopyText(
                                                title = payload.title,
                                                artist = payload.artist,
                                                specLabel = displaySpec,
                                                selectedLyrics = lrcPreviewLines,
                                                includeTranslation = true,
                                                searchUrl = shareUrl
                                            )
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "image/png"
                                                putExtra(Intent.EXTRA_STREAM, cardUri)
                                                putExtra(Intent.EXTRA_TITLE, "《${payload.title}》- ${payload.artist}")
                                                putExtra(Intent.EXTRA_TEXT, caption)
                                                clipData = ClipData.newRawUri("AURALIS NFC Card", cardUri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(
                                                Intent.createChooser(intent, context.getString(R.string.nfc_received_save_card))
                                            )
                                        } else {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.share_generate_failed),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                if (isExportingCard) {
                                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        Icons.Filled.Share,
                                        contentDescription = stringResource(R.string.nfc_received_save_card),
                                        tint = platinumTint,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Hero Album Artwork or Precision Dark Charcoal Vinyl Fallback
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = Color(0xFF10131B),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                        shadowElevation = 14.dp,
                        modifier = Modifier.size(116.dp)
                    ) {
                        if (coverImageBitmap != null) {
                            Image(
                                bitmap = coverImageBitmap,
                                contentDescription = payload.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            ObsidianVinylFallbackArt(modifier = Modifier.fillMaxSize())
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text(
                        payload.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (payload.artist.isNotBlank() || payload.album.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            listOf(payload.artist, payload.album).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!displaySpec.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.16f))
                        ) {
                            Text(
                                displaySpec,
                                style = MaterialTheme.typography.labelSmall,
                                color = platinumTint,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // Shared Lyric Recipe Card Section
                    if (lrcPreviewLines.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color.White.copy(alpha = 0.05f),
                            border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.11f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                lrcPreviewLines.forEach { line ->
                                    Text(
                                        text = line.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White.copy(alpha = 0.94f),
                                        textAlign = TextAlign.Center
                                    )
                                    if (!line.translation.isNullOrBlank()) {
                                        Text(
                                            text = line.translation,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = platinumTint.copy(alpha = 0.70f),
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Smart Local Match Confirmation Prompt
                    if (localMatch != null) {
                        Spacer(Modifier.height(12.dp))
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFF4ADE80).copy(alpha = 0.12f),
                            border = BorderStroke(0.7.dp, Color(0xFF4ADE80).copy(alpha = 0.34f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF4ADE80),
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    stringResource(R.string.nfc_received_local_match_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFD7FFE4),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))

                    // Smart CTA Hierarchy: Local Play primary when matched, Open App secondary (and vice versa)
                    if (localMatch != null) {
                        Button(
                            onClick = {
                                haptics.confirm()
                                onDismiss()
                                onPlayLocal(localMatch)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = themeAccent,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(46.dp)
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, Modifier.size(19.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                stringResource(R.string.nfc_received_play_local),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                haptics.tap()
                                onDismiss()
                                NfcSongShareManager.openInTargetApp(context, payload)
                            },
                            border = BorderStroke(0.9.dp, Color.White.copy(alpha = 0.18f)),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(44.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(stringResource(R.string.nfc_received_open_app, platformLabel))
                        }
                    } else {
                        Button(
                            onClick = {
                                haptics.tap()
                                onDismiss()
                                NfcSongShareManager.openInTargetApp(context, payload)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = themeAccent,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(46.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(R.string.nfc_received_open_app, platformLabel),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                haptics.tap()
                                onDismiss()
                                onSearchLibrary(cleanQuery.first.ifBlank { payload.title })
                            },
                            border = BorderStroke(0.9.dp, Color.White.copy(alpha = 0.18f)),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(44.dp)
                        ) {
                            Icon(Icons.Filled.Search, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(stringResource(R.string.nfc_received_search_library))
                        }
                    }
                }
            }
        }
    }
}
