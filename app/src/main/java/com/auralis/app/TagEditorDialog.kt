package com.auralis.app

import android.content.Context
import android.media.MediaScannerConnection
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

/**
 * In-app metadata tag editor backed by jaudiotagger; writes tags cleanly and updates Room + MediaStore.
 */
@Composable
fun TagEditorDialog(
    audioPath: String,
    initialTitle: String,
    initialArtist: String,
    initialAlbum: String,
    initialGenre: String,
    initialYear: String,
    context: Context,
    onDismiss: () -> Unit,
    onSaved: (newTitle: String, newArtist: String, newAlbum: String, newGenre: String, newYear: String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val realPath = remember(audioPath) { CueSheetParser.sourcePath(audioPath) }
    val mustUseLibraryOnly = remember(audioPath, realPath) {
        DsdParser.isDsdPath(realPath) || realPath != audioPath || !runCatching { File(realPath).canWrite() }.getOrDefault(false)
    }
    var libraryOnly by remember(audioPath) { mutableStateOf(mustUseLibraryOnly) }
    var title by remember(audioPath) { mutableStateOf(initialTitle) }
    var artist by remember(audioPath) { mutableStateOf(initialArtist) }
    var album by remember(audioPath) { mutableStateOf(initialAlbum) }
    var genre by remember(audioPath) { mutableStateOf(initialGenre) }
    var year by remember(audioPath) { mutableStateOf(initialYear) }
    var trackStr by remember(audioPath) { mutableStateOf("") }
    var discStr by remember(audioPath) { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(realPath) {
        withContext(Dispatchers.IO) {
            try {
                java.util.logging.Logger.getLogger("org.jaudiotagger").level = java.util.logging.Level.OFF
                val af = AudioFileIO.read(File(realPath))
                val tag = af.tagOrCreateAndSetDefault
                val t = tag.getFirst(FieldKey.TRACK).orEmpty().substringBefore("/").trim()
                val d = tag.getFirst(FieldKey.DISC_NO).orEmpty().substringBefore("/").trim()
                val g = tag.getFirst(FieldKey.GENRE).orEmpty().trim()
                val y = tag.getFirst(FieldKey.YEAR).orEmpty().trim()
                withContext(Dispatchers.Main) {
                    if (t.isNotBlank()) trackStr = t
                    if (d.isNotBlank()) discStr = d
                    if (g.isNotBlank()) genre = g
                    if (y.isNotBlank()) year = y
                }
            } catch (_: Exception) {}
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        containerColor = rememberGlassSurfaceStyle(strong = true).fill,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.tag_editor_title), fontWeight = FontWeight.Bold) },
        text = {
            ApplyDialogBlur()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.detail_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = { Text(stringResource(R.string.detail_artist)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    label = { Text(stringResource(R.string.detail_album)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = trackStr,
                        onValueChange = { trackStr = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.tag_track_number)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = discStr,
                        onValueChange = { discStr = it.filter(Char::isDigit) },
                        label = { Text(stringResource(R.string.tag_disc_number)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = genre,
                        onValueChange = { genre = it },
                        label = { Text(stringResource(R.string.tag_genre)) },
                        singleLine = true,
                        modifier = Modifier.weight(1.3f)
                    )
                    OutlinedTextField(
                        value = year,
                        onValueChange = { year = it.filter(Char::isDigit).take(4) },
                        label = { Text(stringResource(R.string.tag_year)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.tag_library_only_label),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                stringResource(R.string.tag_library_only_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = libraryOnly,
                            enabled = !mustUseLibraryOnly,
                            onCheckedChange = { libraryOnly = it }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSaving && title.isNotBlank(),
                onClick = {
                    isSaving = true
                    scope.launch {
                        val err = withContext(Dispatchers.IO) {
                            try {
                                val tNum = trackStr.toIntOrNull() ?: 0
                                val dNum = discStr.toIntOrNull() ?: 1
                                if (!libraryOnly) {
                                    java.util.logging.Logger.getLogger("org.jaudiotagger").level = java.util.logging.Level.OFF
                                    val file = File(realPath)
                                    val af = AudioFileIO.read(file)
                                    val tag = af.tagOrCreateAndSetDefault
                                    tag.setField(FieldKey.TITLE, title.trim())
                                    tag.setField(FieldKey.ARTIST, artist.trim())
                                    tag.setField(FieldKey.ALBUM, album.trim())
                                    if (genre.isNotBlank()) tag.setField(FieldKey.GENRE, genre.trim())
                                    if (year.isNotBlank()) tag.setField(FieldKey.YEAR, year.trim())
                                    if (tNum > 0) tag.setField(FieldKey.TRACK, tNum.toString())
                                    if (discStr.isNotBlank() && dNum > 0) tag.setField(FieldKey.DISC_NO, dNum.toString())
                                    af.commit()
                                    MediaScannerConnection.scanFile(context, arrayOf(realPath), null, null)
                                }

                                val dao = AppDatabase.getDatabase(context).songDao()
                                dao.updateSongTags(
                                    audioPath = audioPath,
                                    title = title.trim(),
                                    artist = artist.trim(),
                                    album = album.trim(),
                                    trackNumber = tNum,
                                    discNumber = dNum.coerceAtLeast(1)
                                )
                                AudioCache.removeFromMemory(audioPath)
                                CoverArtCache.invalidate(context, audioPath)
                                null
                            } catch (e: Exception) {
                                e.message ?: e.javaClass.simpleName
                            }
                        }
                        isSaving = false
                        if (err == null) {
                            Toast.makeText(context, context.getString(R.string.tag_saved_toast), Toast.LENGTH_SHORT).show()
                            onSaved(title.trim(), artist.trim(), album.trim(), genre.trim(), year.trim())
                            onDismiss()
                        } else {
                            Toast.makeText(context, context.getString(R.string.tag_save_failed, err), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            ) {
                Text(stringResource(R.string.action_save), maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(enabled = !isSaving, onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
            }
        }
    )
}
