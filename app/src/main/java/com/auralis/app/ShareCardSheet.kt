package com.auralis.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder

/** 分享卡片模式：封面海报 vs 歌词金句。 */
private enum class ShareCardMode { COVER, LYRICS }

/** 分享卡片底色风格：专辑流光渐变 vs 黑曜石极简暗底。 */
private enum class ShareCardBgStyle { COVER_GLOW, OBSIDIAN }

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

    LaunchedEffect(showQrCode, qrPlatform, title, artist, audioPath) {
        if (!showQrCode) {
            resolvedDirectUrl = null
            isResolvingQrLink = false
            return@LaunchedEffect
        }
        isResolvingQrLink = true
        resolvedDirectUrl = CoverFetcher.resolveShareLinkForPlatform(context, qrPlatform, title, artist)
        isResolvingQrLink = false
    }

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

    LaunchedEffect(
        audioPath, title, artist, album, specLabel,
        coverBitmap, mode, bgStyle, showSpecBadge, showTranslation,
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
                specLabel = if (showSpecBadge) specLabel else null,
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.share_card_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.action_close))
            }
        }

        Spacer(Modifier.height(6.dp))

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

        // 底部操作栏：复制文本 + 系统图片分享
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val infoText = buildShareCopyText(
                        title = title,
                        artist = artist,
                        specLabel = if (showSpecBadge) specLabel else null,
                        selectedLyrics = if (mode == ShareCardMode.LYRICS) selectedLines else emptyList(),
                        includeTranslation = showTranslation,
                        searchUrl = qrSearchUrl
                    )
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("AURALIS Song", infoText))
                    Toast.makeText(context, context.getString(R.string.share_copied_toast), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.share_action_copy), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
                                specLabel = if (showSpecBadge) specLabel else null,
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
                Text(stringResource(R.string.share_action_image), maxLines = 1)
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

private fun buildShareCopyText(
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

private fun saveShareCardAndGetUri(context: Context, bmp: Bitmap): Uri? = try {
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
private fun renderShareCardBitmap(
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
        val fallback = generateElegantColors(seedPath)
        val grad = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                left, top, left + size, top + size,
                intArrayOf(fallback[0].toArgb(), fallback[1].toArgb(), fallback[2].toArgb()),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, grad)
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
