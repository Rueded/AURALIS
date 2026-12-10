package com.auralis.app

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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

    BackHandler(enabled = activeProfile != null) {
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
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = activeProfile?.name ?: stringResource(R.string.network_sources_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (activeProfile != null) {
                            activeProfile = null
                            remoteEntries = emptyList()
                            webDavStack = emptyList()
                            searchQuery = ""
                        } else onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (activeProfile == null) {
                        IconButton(onClick = { showAddDialog = true }) {
                            Icon(Icons.Filled.Add, stringResource(R.string.network_add_server))
                        }
                    } else {
                        IconButton(onClick = { activeProfile?.let { loadActive(it) } }) {
                            Icon(Icons.Filled.Refresh, stringResource(R.string.audio_diag_refresh))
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
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.CloudQueue, null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.network_empty_servers), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FilledTonalButton(onClick = { showAddDialog = true }) {
                            Icon(Icons.Filled.Add, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.network_add_server))
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(profiles, key = { it.id }) { p ->
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().clickable {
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
                                Icon(Icons.Filled.Dns, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(p.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                    Text("${p.type.displayName} · ${p.baseUrl}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = {
                                    NetworkSourceStore.remove(context, p.id)
                                    profiles = NetworkSourceStore.getAll(context)
                                }) {
                                    Icon(Icons.Outlined.Delete, stringResource(R.string.action_delete))
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val audioOnly = remember(remoteEntries) { remoteEntries.filter { !it.isDirectory } }
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(stringResource(R.string.network_search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                        trailingIcon = {
                            IconButton(onClick = { loadActive(sel, query = searchQuery) }) {
                                Icon(Icons.Filled.Search, stringResource(R.string.action_search))
                            }
                        }
                    )
                    if (audioOnly.isNotEmpty()) {
                        FilledTonalButton(onClick = {
                            audioOnly.forEach { e ->
                                if (e.authHeaders.isNotEmpty()) NetworkAuthRegistry.register(e.streamUrl, e.authHeaders)
                            }
                            onPlayRemoteQueue(audioOnly.map { it.toPlayableSong() }, 0)
                        }) {
                            Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (sel.type == NetworkSourceType.WEBDAV && webDavStack.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            val next = webDavStack.dropLast(1)
                            webDavStack = next
                            loadActive(sel, subPath = next.lastOrNull().orEmpty())
                        },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Icon(Icons.Filled.FolderOpen, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.network_parent_dir))
                    }
                }

                when {
                    isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    loadError != null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.network_connection_fail, loadError ?: ""), color = MaterialTheme.colorScheme.error)
                    }
                    else -> {
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                            itemsIndexed(remoteEntries, key = { _, e -> e.id }) { _, entry ->
                                if (entry.isDirectory) {
                                    ListItem(
                                        headlineContent = { Text(entry.title, fontWeight = FontWeight.Medium) },
                                        leadingContent = { Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.primary) },
                                        modifier = Modifier.clickable {
                                            val next = webDavStack + entry.directorySubPath
                                            webDavStack = next
                                            loadActive(sel, subPath = entry.directorySubPath)
                                        }
                                    )
                                } else {
                                    val metaParts = buildList {
                                        add(entry.artist)
                                        if (entry.extension.isNotBlank()) add(entry.extension.uppercase())
                                        if (entry.sampleRate > 0) add("${entry.sampleRate / 1000.0}kHz")
                                    }.joinToString(" · ")
                                    ListItem(
                                        headlineContent = { Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        supportingContent = { Text(metaParts, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        leadingContent = { Icon(Icons.Filled.MusicNote, null, tint = MaterialTheme.colorScheme.primary) },
                                        modifier = Modifier.clickable {
                                            audioOnly.forEach { e ->
                                                if (e.authHeaders.isNotEmpty()) NetworkAuthRegistry.register(e.streamUrl, e.authHeaders)
                                            }
                                            val idx = audioOnly.indexOfFirst { it.id == entry.id }.coerceAtLeast(0)
                                            onPlayRemoteQueue(audioOnly.map { it.toPlayableSong() }, idx)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var selectedType by remember { mutableStateOf(NetworkSourceType.SUBSONIC) }
        var name by remember { mutableStateOf("") }
        var baseUrl by remember { mutableStateOf("http://") }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var testing by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = rememberGlassSurfaceStyle(strong = true).fill,
            title = { Text(stringResource(R.string.network_add_server), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NetworkSourceType.entries.forEach { t ->
                            FilterChip(
                                selected = selectedType == t,
                                onClick = { selectedType = t },
                                label = { Text(t.displayName.substringBefore(' '), maxLines = 1) }
                            )
                        }
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.network_server_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text(stringResource(R.string.network_server_url)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text(stringResource(R.string.network_username)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.network_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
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
