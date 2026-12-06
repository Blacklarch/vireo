// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun FilesScreen(
    workspace: TerminalWorkspace,
    root: File,
    rootLabel: String,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var directory by rememberSaveable(root.path) { mutableStateOf("") }
    var query by rememberSaveable(root.path) { mutableStateOf("") }
    var searchOpen by rememberSaveable(root.path) { mutableStateOf(false) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var openError by remember { mutableStateOf<String?>(null) }
    var openingTerminal by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val listedDirectory = directory
    val result = key(root, listedDirectory, revision) {
        val current by produceState<Result<List<WorkspaceFile>>?>(null) {
            value = withContext(Dispatchers.IO) { runCatching { listWorkspaceFiles(root, listedDirectory) } }
        }
        current
    }

    fun navigate(path: String) {
        focus.clearFocus()
        query = ""
        searchOpen = false
        directory = path
    }

    fun goBack() {
        when {
            searchOpen -> navigate(directory)
            directory.isNotEmpty() -> navigate(directory.substringBeforeLast('/', ""))
            else -> onExit()
        }
    }

    fun openTerminal(path: String) {
        if (openingTerminal) return
        focus.clearFocus()
        openingTerminal = true
        scope.launch {
            openError = workspace.openFolderSession(root, path)
            openingTerminal = false
            if (openError == null) onExit()
        }
    }

    BackHandler { goBack() }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolbarIcon(R.drawable.ic_back, "Back", ::goBack)
                Text("Files", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                ToolbarIcon(R.drawable.ic_search, "Search files") {
                    if (searchOpen) navigate(directory) else searchOpen = true
                }
                FilesOptions(hidden, onToggleHidden = { hidden = !hidden }, onRefresh = { revision++ })
            }
            FileBreadcrumbs(rootLabel, directory, ::navigate)
            if (searchOpen) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text("Search this folder") },
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    singleLine = true, shape = CircleShape,
                    leadingIcon = { Glyph(R.drawable.ic_search, null, 20) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            }

            val entries = result?.getOrNull()
            val shown = entries.orEmpty().filter {
                (hidden || !it.name.startsWith('.')) && it.name.contains(query.trim(), ignoreCase = true)
            }
            val folderMotion = Modifier.reveal(directory, travel = 6.dp)
            key(directory, query) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).then(folderMotion).padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (shown.isEmpty()) item {
                        val message = when {
                            result == null -> "Loading folder…"
                            result.isFailure -> result.exceptionOrNull()?.message ?: "Could not list this folder."
                            query.isNotBlank() -> "No matching files or folders"
                            entries.orEmpty().isNotEmpty() -> "Only hidden files and folders"
                            else -> "This folder is empty"
                        }
                        Text(message, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    items(shown, key = { it.name }) { entry ->
                        val path = if (directory.isEmpty()) entry.name else "$directory/${entry.name}"
                        FileRow(entry, onOpen = { navigate(path) }, onTerminal = { openTerminal(path) })
                    }
                }
            }
        }
        if (result?.isSuccess == true && !openingTerminal) {
            ExtendedFloatingActionButton(
                onClick = { openTerminal(directory) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    .semantics { contentDescription = "Open terminal here" },
                icon = { Glyph(R.drawable.ic_terminal, null, 21) },
                text = { Text("Open terminal here") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
    openError?.let { message ->
        AlertDialog(
            onDismissRequest = { openError = null },
            title = { Text("Could not open terminal") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { openError = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun FileBreadcrumbs(rootLabel: String, directory: String, onNavigate: (String) -> Unit) {
    val scroll = rememberScrollState()
    val folders = if (directory.isEmpty()) emptyList() else directory.split('/')
    LaunchedEffect(directory, scroll.maxValue) {
        if (scroll.maxValue != Int.MAX_VALUE) scroll.scrollTo(scroll.maxValue)
    }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { onNavigate("") }) { Text(rootLabel, maxLines = 1) }
            folders.forEachIndexed { index, name ->
                Glyph(R.drawable.ic_forward, null, 16)
                TextButton(onClick = { onNavigate(folders.take(index + 1).joinToString("/")) }) {
                    Text(name, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun FilesOptions(hidden: Boolean, onToggleHidden: () -> Unit, onRefresh: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        ToolbarIcon(R.drawable.ic_more, "File options") { menu = true }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(if (hidden) "Hide hidden files" else "Show hidden files") },
                onClick = { menu = false; onToggleHidden() },
            )
            DropdownMenuItem(text = { Text("Refresh") }, onClick = { menu = false; onRefresh() })
        }
    }
}

private fun fileDetails(entry: WorkspaceFile, context: android.content.Context): String {
    val size = if (entry.folder) {
        when (val items = entry.items) {
            null -> "Folder"
            1 -> "1 item"
            else -> "$items items"
        }
    } else Formatter.formatShortFileSize(context, entry.bytes)
    if (entry.modified <= 0) return size
    val age = DateUtils.getRelativeTimeSpanString(
        entry.modified, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
    )
    return "$size · $age"
}

@Composable
private fun FileRow(entry: WorkspaceFile, onOpen: () -> Unit, onTerminal: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val shape = RoundedCornerShape(14.dp)
    Surface(Modifier.fillMaxWidth(), shape, MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val action = if (entry.folder) {
                Modifier.clickable(role = Role.Button, onClickLabel = "Open folder", onClick = onOpen)
            } else Modifier
            Row(
                Modifier.weight(1f).then(action).heightIn(min = 62.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (entry.folder) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (entry.folder) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                        Glyph(if (entry.folder) R.drawable.ic_folder else R.drawable.ic_file, null, 22)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(fileDetails(entry, context),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (entry.folder) Glyph(R.drawable.ic_forward, null, 19)
            }
            if (entry.folder) Box {
                ToolbarIcon(R.drawable.ic_more, "Options for ${entry.name}") { menu = true }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Open terminal in ${entry.name}") },
                        onClick = { menu = false; onTerminal() },
                    )
                }
            }
        }
    }
}
