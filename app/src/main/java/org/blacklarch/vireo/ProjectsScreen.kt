// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ProjectsScreen(
    workspace: TerminalWorkspace,
    onTerminal: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val projects by workspace.projects.collectAsState()
    val active by workspace.activeProject.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var openError by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = projects.firstOrNull { it.id == editingId }
    val visible = projects.filter {
        val term = query.trim()
        it.name.contains(term, ignoreCase = true) || workspace.displayFolder(it.folder).contains(term, ignoreCase = true)
    }

    fun open(id: String?) {
        openError = workspace.openProject(id)
        if (openError == null) onTerminal()
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolbarIcon(R.drawable.ic_back, "Back", onBack)
                Text("Workspaces", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (active != null) ToolbarIcon(R.drawable.ic_terminal, "Open scratch terminal") { open(null) }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                placeholder = { Text("Search workspaces") },
                singleLine = true,
                leadingIcon = { Glyph(R.drawable.ic_search, null, 20) },
                trailingIcon = if (query.isEmpty()) null else {
                    { ToolbarIcon(R.drawable.ic_close, "Clear search") { query = "" } }
                },
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = MaterialTheme.colorScheme.surface,
                ),
            )
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = 10.dp, bottom = 88.dp),
            ) {
                if (visible.isEmpty()) item {
                    Text(
                        if (projects.isEmpty()) "Create a workspace to save its folder, tabs, and layout."
                        else "No matching workspaces",
                        Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
                items(visible, key = { it.id }) { project ->
                    ProjectCard(
                        project, workspaceAccent(projects.indexOf(project)),
                        workspace.displayFolder(project.folder), active == project.id,
                        onOpen = { open(project.id) }, onEdit = { editingId = project.id },
                    )
                }
            }
        }
        FloatingActionButton(
            onClick = { creating = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) { Glyph(R.drawable.ic_add, "New workspace", 24) }
    }

    if (creating || editing != null) {
        ProjectEditor(
            project = editing,
            folder = editing?.let { workspace.displayFolder(it.folder) } ?: "~",
            onDismiss = { creating = false; editingId = null },
            onSave = { name, path, create ->
                workspace.saveProject(editing?.id, name, path, create).also { error ->
                    if (error == null) {
                        creating = false
                        editingId = null
                        if (editing == null) onTerminal()
                    }
                }
            },
        )
    }
    openError?.let { error ->
        AlertDialog(
            onDismissRequest = { openError = null },
            title = { Text("Could not open workspace") },
            text = { Text(error) },
            confirmButton = { TextButton(onClick = { openError = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun ProjectCard(
    project: SavedProject,
    accent: Color,
    folder: String,
    selected: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth(), RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Open workspace", onClick = onOpen)
                    .heightIn(min = 72.dp).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp), color = accent.copy(alpha = 0.18f),
                    contentColor = accent,
                ) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        Glyph(R.drawable.ic_workspaces, null, 22)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(project.name, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(folder, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val tabs = project.layout.titles.size
                    Text(
                        if (project.layout.secondary != -1) "$tabs tabs · Split"
                        else if (tabs == 1) "1 tab" else "$tabs tabs",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Glyph(R.drawable.ic_forward, null, 20)
            }
            ToolbarIcon(R.drawable.ic_edit, "Edit ${project.name}", onEdit)
        }
    }
}

// Each workspace keeps one accent so it is easy to spot in the list, matching the design.
private val workspaceAccents = listOf(
    Color(0xFFB89CFF), Color(0xFF7DDBA4), Color(0xFFF2B76B), Color(0xFF8CC8FF), Color(0xFFF59AC4),
)

// Accents follow the saved order, so neighbouring workspaces never share a colour.
internal fun workspaceAccent(index: Int): Color = workspaceAccents[Math.floorMod(index, workspaceAccents.size)]

@Composable
private fun ProjectEditor(
    project: SavedProject?,
    folder: String,
    onDismiss: () -> Unit,
    onSave: (String, String, Boolean) -> String?,
) {
    var name by rememberSaveable(project?.id) { mutableStateOf(project?.name.orEmpty()) }
    var path by rememberSaveable(project?.id) { mutableStateOf(folder) }
    var create by rememberSaveable(project?.id) { mutableStateOf(false) }
    var error by rememberSaveable(project?.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (project == null) "New workspace" else "Edit workspace") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(48); error = null }, Modifier.fillMaxWidth(),
                    label = { Text("Workspace name") }, singleLine = true)
                OutlinedTextField(path, { path = it; error = null }, Modifier.fillMaxWidth(),
                    label = { Text("Starting folder") }, singleLine = true,
                    supportingText = { Text("Use ~/ for Vireo home or enter an absolute path.") })
                Row(
                    Modifier.fillMaxWidth().toggleable(create, role = Role.Checkbox, onValueChange = { create = it })
                        .heightIn(min = 48.dp).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(create, onCheckedChange = null)
                    Text("Create folder inside Vireo home if needed", style = MaterialTheme.typography.bodyMedium)
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && path.isNotBlank(), onClick = { error = onSave(name, path, create) }) {
                Text(if (project == null) "Create" else "Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
