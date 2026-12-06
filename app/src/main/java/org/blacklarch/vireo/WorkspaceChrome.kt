// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun WorkspaceToolbar(
    state: WorkspaceState,
    wide: Boolean,
    splitAxes: Set<PaneAxis>,
    currentAxis: PaneAxis?,
    activeStatus: SessionStatus?,
    projectName: String?,
    workspace: TerminalWorkspace,
    onSessions: () -> Unit,
    onWorkspaces: () -> Unit,
    onFiles: () -> Unit,
    onConnections: () -> Unit,
    onKeyboard: () -> Unit,
    onChooseKeyboard: (KeyboardKind) -> Unit,
    onPaste: () -> Unit,
    onSettings: () -> Unit,
    onConfigureKeys: () -> Unit,
    onExit: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var navigationOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (wide) {
            WorkspaceChip(projectName, onWorkspaces)
            val tabsScroll = rememberLazyListState()
            val focusedTab = state.tabs.indexOfFirst { it.id == state.focused }
            LaunchedEffect(focusedTab) {
                if (focusedTab >= 0 && tabsScroll.layoutInfo.visibleItemsInfo.none { it.index == focusedTab }) {
                    tabsScroll.scrollToItem(focusedTab)
                }
            }
            LazyRow(
                Modifier.weight(1f), state = tabsScroll,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(state.tabs, key = { it.id }) { tab ->
                    SessionTab(tab, state.focused == tab.id, workspace)
                }
            }
        } else {
            Box {
                ToolbarIcon(R.drawable.ic_menu, "Open navigation", onClick = { navigationOpen = true })
                DropdownMenu(navigationOpen, onDismissRequest = { navigationOpen = false }) {
                    DropdownMenuItem(text = { Text("Terminal") }, onClick = { navigationOpen = false })
                    DropdownMenuItem(text = { Text("Workspaces") }, onClick = {
                        navigationOpen = false
                        onWorkspaces()
                    })
                    DropdownMenuItem(text = { Text("Files") }, onClick = {
                        navigationOpen = false
                        onFiles()
                    })
                    DropdownMenuItem(text = { Text("Connections") }, onClick = {
                        navigationOpen = false
                        onConnections()
                    })
                    DropdownMenuItem(text = { Text("Sessions") }, onClick = {
                        navigationOpen = false
                        onSessions()
                    })
                    DropdownMenuItem(text = { Text("Settings") }, onClick = {
                        navigationOpen = false
                        onSettings()
                    })
                }
            }
            Box(Modifier.weight(1f)) {
                val tab = state.tabs.firstOrNull { it.id == state.focused }
                if (tab != null) {
                    Surface(
                        onClick = onSessions,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Glyph(R.drawable.ic_terminal, null, 17)
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(tab.title, style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (projectName != null) Text(projectName, style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            StatusDot(activeStatus)
                            Glyph(R.drawable.ic_down, "Choose session", 16)
                        }
                    }
                } else {
                    Text(
                        projectName ?: "Vireo", Modifier.padding(start = 8.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
        ToolbarIcon(R.drawable.ic_add, "New session", onClick = workspace::newSession)
        if (currentAxis != null && state.focused != null) {
            val split = state.secondary != null
            ToolbarIcon(
                if (split) R.drawable.ic_terminal else R.drawable.ic_split,
                if (split) "Single pane" else "Split pane",
                onClick = if (split) workspace::showSinglePane else ({ workspace.split(currentAxis) }),
            )
            if (split && wide) {
                ToolbarIcon(
                    if (state.maximized) R.drawable.ic_restore else R.drawable.ic_maximize,
                    if (state.maximized) "Restore split" else "Maximize pane",
                    onClick = workspace::toggleMaximized,
                )
            }
        }
        Box {
            ToolbarIcon(R.drawable.ic_more, "Terminal options", onClick = { menuOpen = true })
            DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("Paste") }, enabled = activeStatus == SessionStatus.Active, onClick = {
                    menuOpen = false
                    onPaste()
                })
                DropdownMenuItem(text = { Text("Keyboard") }, enabled = activeStatus == SessionStatus.Active, onClick = {
                    menuOpen = false
                    onKeyboard()
                })
                DropdownMenuItem(text = { Text("Manage sessions") }, onClick = {
                    menuOpen = false
                    onSessions()
                })
                DropdownMenuItem(text = { Text("Use Vireo keyboard") }, enabled = activeStatus == SessionStatus.Active,
                    onClick = { menuOpen = false; onChooseKeyboard(KeyboardKind.Vireo) })
                DropdownMenuItem(text = { Text("Use system keyboard") }, enabled = activeStatus == SessionStatus.Active,
                    onClick = { menuOpen = false; onChooseKeyboard(KeyboardKind.System) })
                DropdownMenuItem(text = { Text("Accessory keys") }, onClick = {
                    menuOpen = false
                    onConfigureKeys()
                })
                if (state.secondary != null) {
                    splitAxes.filterNot { it == currentAxis }.forEach { axis ->
                        DropdownMenuItem(
                            text = { Text(if (axis == PaneAxis.Stacked) "Stack panes" else "Place panes side by side") },
                            onClick = { menuOpen = false; workspace.changeAxis(axis) },
                        )
                    }
                }
                if (currentAxis == null && state.secondary != null) {
                    DropdownMenuItem(text = { Text("Single pane") }, onClick = {
                        menuOpen = false
                        workspace.showSinglePane()
                    })
                }
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Exit Vireo") }, onClick = {
                    menuOpen = false
                    onExit()
                })
            }
        }
    }
}

@Composable
private fun WorkspaceChip(projectName: String?, onWorkspaces: () -> Unit) {
    Surface(
        onClick = onWorkspaces,
        modifier = Modifier.padding(start = 4.dp, end = 8.dp)
            .semantics { contentDescription = "Workspace ${projectName ?: "Scratch"}, choose workspace" },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            Modifier.heightIn(min = 40.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Glyph(R.drawable.ic_terminal, null, 18)
            Text(projectName ?: "Scratch", Modifier.widthIn(max = 140.dp), maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            Glyph(R.drawable.ic_down, null, 16)
        }
    }
}

@Composable
private fun SessionTab(tab: ShellTab, selected: Boolean, workspace: TerminalWorkspace) {
    val status by tab.session.state.collectAsState()
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.semantics {
                    this.selected = selected
                    contentDescription = "Select ${tab.title}"
                }.clickable(role = Role.Tab) {
                    workspace.select(tab.id)
                }.heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_terminal), null, Modifier.size(16.dp),
                    tint = if (status.status == SessionStatus.Active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline,
                )
                Text(
                    tab.title, Modifier.widthIn(max = 132.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            ToolbarIcon(R.drawable.ic_close, "Close ${tab.title}", onClick = { workspace.close(tab.id) })
        }
    }
}

@Composable
internal fun WorkspaceRail(
    modifier: Modifier,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    settingsSelected: Boolean,
    workspacesSelected: Boolean,
    filesSelected: Boolean,
    connectionsSelected: Boolean,
    onTerminal: () -> Unit,
    onSessions: () -> Unit,
    onWorkspaces: () -> Unit,
    onFiles: () -> Unit,
    onConnections: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(
        modifier.background(MaterialTheme.colorScheme.surfaceDim).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // The Vireo mark always sits at the top of the rail, so every wide layout shares one brand position.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VireoMark()
                if (expanded) {
                    Text("Vireo", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    if (onToggle != null) ToolbarIcon(R.drawable.ic_collapse, "Collapse sidebar", onToggle)
                }
            }
            if (!expanded && onToggle != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ToolbarIcon(R.drawable.ic_expand, "Expand sidebar", onToggle)
                }
            }
            if (expanded) HorizontalDivider(Modifier.padding(vertical = 2.dp),
                color = MaterialTheme.colorScheme.outlineVariant)
            RailItem(R.drawable.ic_terminal, "Terminal", expanded,
                selected = !settingsSelected && !workspacesSelected && !filesSelected && !connectionsSelected, onTerminal)
            RailItem(R.drawable.ic_workspaces, "Workspaces", expanded, selected = workspacesSelected, onWorkspaces)
            RailItem(R.drawable.ic_folder, "Files", expanded, selected = filesSelected, onFiles)
            RailItem(R.drawable.ic_connection, "Connections", expanded, selected = connectionsSelected, onConnections)
            RailItem(R.drawable.ic_sessions, "Sessions", expanded, selected = false, onSessions)
        }
        RailItem(R.drawable.ic_settings, "Settings", expanded, selected = settingsSelected, onSettings)
    }
}

@Composable
internal fun VireoMark(size: Int = 48) {
    // A plain mark, not a filled tile, so it never reads as a pressed or selected button.
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.vireo_mark), "Vireo", Modifier.size((size * 1.05f).dp),
            tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun RailItem(icon: Int, title: String, expanded: Boolean, selected: Boolean, onClick: () -> Unit) {
    val background by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        animationSpec = tween(170),
        label = "Sidebar selection",
    )
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = background,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Glyph(icon, if (expanded) null else title, 22)
            }
            if (expanded) Text(title, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun SessionDialog(state: WorkspaceState, workspace: TerminalWorkspace, dismiss: () -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }
    var title by remember { mutableStateOf("") }
    val editingTab = state.tabs.firstOrNull { it.id == editing }
    if (editingTab != null) {
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Rename session") },
            text = {
                OutlinedTextField(title, { title = it.take(32) }, label = { Text("Session name") }, singleLine = true)
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    workspace.rename(editingTab.id, title)
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Sessions") },
        text = {
            if (state.tabs.isEmpty()) {
                Text("No open sessions")
            } else {
                LazyColumn(Modifier.heightIn(max = 352.dp)) {
                    items(state.tabs, key = { it.id }) { tab ->
                        val status by tab.session.state.collectAsState()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                                    .semantics {
                                        selected = state.focused == tab.id
                                        contentDescription = "Select ${tab.title}"
                                    }.clickable {
                                        workspace.select(tab.id)
                                        dismiss()
                                    }.heightIn(min = 48.dp).padding(horizontal = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusDot(status.status)
                                Column {
                                    Text(tab.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        when (status.status) {
                                            SessionStatus.Starting -> "Starting"
                                            SessionStatus.Active -> "Local shell"
                                            SessionStatus.Ended -> "Shell ended"
                                            SessionStatus.Error -> "Shell unavailable"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            ToolbarIcon(R.drawable.ic_more, "Rename ${tab.title}", onClick = {
                                title = tab.title
                                editing = tab.id
                            })
                            ToolbarIcon(R.drawable.ic_close, "Close ${tab.title}", onClick = { workspace.close(tab.id) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { workspace.newSession(); dismiss() }) { Text("New session") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Done") } },
    )
}

@Composable
private fun StatusDot(status: SessionStatus?) {
    Box(Modifier.size(6.dp).clip(CircleShape).background(
        if (status == SessionStatus.Active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
    ))
}

@Composable
internal fun ToolbarIcon(icon: Int, label: String, onClick: () -> Unit) {
    IconButton(onClick) { Glyph(icon, label, 22) }
}

@Composable
internal fun Glyph(icon: Int, label: String?, size: Int, modifier: Modifier = Modifier) {
    Icon(painterResource(icon), label, modifier.size(size.dp))
}
