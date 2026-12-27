package com.auralis.app

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkSourcesScreen(
    onBack: () -> Unit,
    onPlayRemoteQueue: (tracks: List<Song>, startIndex: Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var profiles by remember { mutableStateOf(NetworkSourceStore.getAll(context)) }
    var activeProfile by remember { mutableStateOf<NetworkSourceProfile?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingDeleteProfile by remember { mutableStateOf<NetworkSourceProfile?>(null) }

    var remoteEntries by remember { mutableStateOf<List<RemoteAudioEntry>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var webDavStack by remember { mutableStateOf<List<String>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }

    fun loadActive(profile: NetworkSourceProfile, query: String = searchQuery, subPath: String = webDavStack.lastOrNull().orEmpty()) {
        scope.launch {
            isLoading = true
            loadError = null
            NetworkMediaClient.browseTracks(context, profile, query = query, webDavSubPath = subPath)
                .onSuccess { list -> remoteEntries = list }
                .onFailure { err -> loadError = err.message ?: "Error" }
            isLoading = false
        }
    }

    fun handleBackStep() {
        if (activeProfile != null) {
            if (activeProfile?.type == NetworkSourceType.WEBDAV && webDavStack.isNotEmpty()) {
                val next = webDavStack.dropLast(1)
                webDavStack = next
                activeProfile?.let { loadActive(it, subPath = next.lastOrNull().orEmpty()) }
            } else {
                activeProfile = null
                remoteEntries = emptyList()
                searchQuery = ""
                webDavStack = emptyList()
            }
        } else {
            onBack()
        }
    }

    BackHandler(enabled = activeProfile != null) { handleBackStep() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            SettingsHeroTopBar(
                onBack = { handleBackStep() },
                title = activeProfile?.name ?: stringResource(R.string.network_sources_title),
                subtitle = activeProfile?.type?.displayName ?: "",
                actions = {
                    if (activeProfile == null) {
                        AuralisMinimalIconButton(
                            onClick = { showAddDialog = true },
                            contentDescription = stringResource(R.string.network_add_server)
                        ) {
                            Icon(Icons.Filled.Add, stringResource(R.string.network_add_server), modifier = Modifier.size(22.dp))
                        }
                    } else {
                        AuralisMinimalIconButton(
                            onClick = { activeProfile?.let { loadActive(it) } },
                            contentDescription = stringResource(R.string.audio_diag_refresh)
                        ) {
                            Icon(Icons.Filled.Refresh, stringResource(R.string.audio_diag_refresh), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            )
        }
    ) { padding ->
        val sel = activeProfile
        if (sel == null) {
            if (profiles.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Icon(Icons.Outlined.CloudQueue, null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.network_empty_servers), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AuralisActionButton(
                            text = stringResource(R.string.network_add_server),
                            style = AuralisButtonStyle.PRIMARY,
                            pill = true,
                            leadingIcon = { Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp)) },
                            onClick = { showAddDialog = true }
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.TopCenter
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).fillMaxHeight(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(profiles, key = { it.id }) { p ->
                            AuralisGroupCard(
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    activeProfile = p
                                    webDavStack = emptyList()
                                    searchQuery = ""
                                    loadActive(p, query = "", subPath = "")
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Filled.Dns, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(p.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                                        Text("${p.type.displayName} · ${p.baseUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { pendingDeleteProfile = p }) {
                                        Icon(Icons.Outlined.Delete, stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val audioOnly = remember(remoteEntries) { remoteEntries.filter { !it.isDirectory } }
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.TopCenter
            ) {
            Column(modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).fillMaxHeight()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AuralisTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = stringResource(R.string.network_search_hint),
                        modifier = Modifier.weight(1f),
                        trailingIcon = {
                            IconButton(onClick = { loadActive(sel, query = searchQuery) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Search, stringResource(R.string.action_search), modifier = Modifier.size(18.dp))
                            }
                        }
                    )
                    if (audioOnly.isNotEmpty()) {
                        AuralisActionButton(
                            text = stringResource(R.string.action_play_all),
                            style = AuralisButtonStyle.PRIMARY,
                            pill = true,
                            leadingIcon = { Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp)) },
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            onClick = {
                                audioOnly.forEach { e ->
                                    if (e.authHeaders.isNotEmpty()) NetworkAuthRegistry.register(e.streamUrl, e.authHeaders)
                                }
                                onPlayRemoteQueue(audioOnly.map { it.toPlayableSong() }, 0)
                            }
                        )
                    }
                }

                if (sel.type == NetworkSourceType.WEBDAV && webDavStack.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AuralisChip(
                            label = sel.name,
                            selected = false,
                            onClick = {
                                webDavStack = emptyList()
                                loadActive(sel, subPath = "")
                            }
                        )
                        webDavStack.forEachIndexed { idx, segmentPath ->
                            val segLabel = segmentPath.trimEnd('/').substringAfterLast('/').ifBlank { "/" }
                            Icon(
                                Icons.Filled.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.size(16.dp)
                            )
                            AuralisChip(
                                label = segLabel,
                                selected = idx == webDavStack.lastIndex,
                                onClick = {
                                    if (idx < webDavStack.lastIndex) {
                                        val next = webDavStack.take(idx + 1)
                                        webDavStack = next
                                        loadActive(sel, subPath = next.last())
                                    }
                                }
                            )
                        }
                    }
                }

                when {
                    isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    loadError != null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.network_connection_fail, loadError ?: ""), color = MaterialTheme.colorScheme.error)
                    }
                    else -> {
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                            itemsIndexed(remoteEntries, key = { _, e -> e.id }) { idx, entry ->
                                val primary = MaterialTheme.colorScheme.primary
                                if (entry.isDirectory) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                val next = webDavStack + entry.directorySubPath
                                                webDavStack = next
                                                loadActive(sel, subPath = entry.directorySubPath)
                                            }
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(primary.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Outlined.Folder, null, tint = primary, modifier = Modifier.size(19.dp))
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            entry.title,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(
                                            Icons.Filled.ChevronRight,
                                            null,
                                            tint = Color.White.copy(alpha = 0.34f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else {
                                    val metaParts = buildList {
                                        add(entry.artist)
                                        if (entry.extension.isNotBlank()) add(entry.extension.uppercase())
                                        if (entry.sampleRate > 0) add("${entry.sampleRate / 1000.0}kHz")
                                    }.joinToString(" · ")
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                audioOnly.forEach { e ->
                                                    if (e.authHeaders.isNotEmpty()) NetworkAuthRegistry.register(e.streamUrl, e.authHeaders)
                                                }
                                                val playIdx = audioOnly.indexOfFirst { it.id == entry.id }.coerceAtLeast(0)
                                                onPlayRemoteQueue(audioOnly.map { it.toPlayableSong() }, playIdx)
                                            }
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(Color.White.copy(alpha = 0.06f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Filled.MusicNote, null, tint = primary, modifier = Modifier.size(18.dp))
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                entry.title,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (metaParts.isNotBlank()) {
                                                Text(
                                                    metaParts,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                                if (idx < remoteEntries.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 64.dp, end = 16.dp),
                                        thickness = 0.5.dp,
                                        color = Color.White.copy(alpha = 0.08f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    pendingDeleteProfile?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteProfile = null },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.action_delete), fontWeight = FontWeight.Bold) },
            text = { Text("${toDelete.name}\n${toDelete.baseUrl}", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                ApplyDialogBlur()
                Button(
                    onClick = {
                        NetworkSourceStore.remove(context, toDelete.id)
                        profiles = NetworkSourceStore.getAll(context)
                        pendingDeleteProfile = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProfile = null }) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
                }
            }
        )
    }

    if (showAddDialog) {
        var selectedType by remember { mutableStateOf(NetworkSourceType.SUBSONIC) }
        var name by remember { mutableStateOf("") }
        var baseUrl by remember { mutableStateOf("http://") }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var showPassword by remember { mutableStateOf(false) }
        var testing by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            modifier = Modifier.auralisGlassDialogBorder(),
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            tonalElevation = 0.dp,
            title = { Text(stringResource(R.string.network_add_server), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NetworkSourceType.entries.forEach { t ->
                            AuralisChip(
                                label = t.displayName.substringBefore(' '),
                                selected = selectedType == t,
                                onClick = { selectedType = t }
                            )
                        }
                    }
                    AuralisTextField(value = name, onValueChange = { name = it }, placeholder = stringResource(R.string.network_server_name), modifier = Modifier.fillMaxWidth())
                    AuralisTextField(value = baseUrl, onValueChange = { baseUrl = it }, placeholder = stringResource(R.string.network_server_url), modifier = Modifier.fillMaxWidth())
                    AuralisTextField(value = username, onValueChange = { username = it }, placeholder = stringResource(R.string.network_username), modifier = Modifier.fillMaxWidth())
                    AuralisTextField(
                        value = password,
                        onValueChange = { password = it },
                        placeholder = stringResource(R.string.network_password),
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                ApplyDialogBlur()
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        enabled = !testing && baseUrl.length > 7,
                        onClick = {
                            val candidate = NetworkSourceProfile(
                                type = selectedType,
                                name = name.ifBlank { selectedType.displayName },
                                baseUrl = baseUrl,
                                username = username,
                                password = password
                            )
                            scope.launch {
                                testing = true
                                NetworkMediaClient.testConnection(context, candidate)
                                    .onSuccess { info -> Toast.makeText(context, context.getString(R.string.network_connection_ok, info), Toast.LENGTH_SHORT).show() }
                                    .onFailure { err -> Toast.makeText(context, context.getString(R.string.network_connection_fail, err.message ?: ""), Toast.LENGTH_LONG).show() }
                                testing = false
                            }
                        }
                    ) { Text(stringResource(R.string.network_test_connection)) }
                    Button(
                        enabled = baseUrl.length > 7,
                        onClick = {
                            val profile = NetworkSourceProfile(
                                type = selectedType,
                                name = name.ifBlank { selectedType.displayName },
                                baseUrl = baseUrl,
                                username = username,
                                password = password
                            )
                            NetworkSourceStore.upsert(context, profile)
                            profiles = NetworkSourceStore.getAll(context)
                            showAddDialog = false
                        }
                    ) { Text(stringResource(R.string.action_save)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1, softWrap = false)
                }
            }
        )
    }
}
