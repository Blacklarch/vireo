// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.window.layout.FoldingFeature
import kotlinx.coroutines.delay

private enum class LibraryPage { Workspaces, Files, Connections }

@Composable
internal fun WorkspaceScreen(workspace: TerminalWorkspace, fold: FoldingFeature?, onExit: () -> Unit = {}) {
    val state by workspace.state.collectAsState()
    val projects by workspace.projects.collectAsState()
    val activeProject by workspace.activeProject.collectAsState()
    val sshProfiles by workspace.sshProfiles.collectAsState()
    var reconnectTab by remember { mutableStateOf<Int?>(null) }
    val projectName = projects.firstOrNull { it.id == activeProject }?.name
    val keyboardKind by workspace.keyboard.collectAsState()
    val accessories by workspace.accessories.collectAsState()
    var keyboardOpen by rememberSaveable { mutableStateOf(false) }
    val fontSize by workspace.terminalFontSize.collectAsState()
    var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var settingsEntry by rememberSaveable { mutableStateOf(SettingsPage.Main) }
    var showSessions by rememberSaveable { mutableStateOf(false) }
    var libraryPage by rememberSaveable { mutableStateOf<LibraryPage?>(null) }
    var showLabels by rememberSaveable { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val views = remember { mutableStateMapOf<Int, TerminalView>() }
    val focusedId = state.focused
    val focusedView = focusedId?.let { views[it] }
    val activeTab = state.tabs.firstOrNull { it.id == focusedId }
    val activeSessionState = activeTab?.session?.state?.collectAsState()
    // Terminal echo can publish a frame on every keypress. Only status changes affect the keyboard.
    val activeStatus by remember(activeSessionState) {
        derivedStateOf { activeSessionState?.value?.status }
    }
    val systemKeyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val wantsVireoKeyboard = keyboardOpen && keyboardKind == KeyboardKind.Vireo &&
        activeStatus == SessionStatus.Active && !showSessions && libraryPage == null && settingsPage == null
    val customKeyboardVisible = wantsVireoKeyboard && !systemKeyboardVisible
    val terminalPage = libraryPage == null && settingsPage == null
    val chromeColor = MaterialTheme.colorScheme.surfaceDim
    val windowColor = if (terminalPage) chromeColor else MaterialTheme.colorScheme.background

    LaunchedEffect(wantsVireoKeyboard, systemKeyboardVisible, focusedView) {
        if (wantsVireoKeyboard && systemKeyboardVisible) {
            focusedView?.hideSystemKeyboard()
        }
    }

    fun showKeyboard(id: Int, kind: KeyboardKind) {
        when (kind) {
            KeyboardKind.Vireo -> {
                keyboardOpen = true
                views[id]?.let {
                    it.systemKeyboardEnabled = false
                    it.hideSystemKeyboard()
                }
            }
            KeyboardKind.System -> {
                keyboardOpen = false
                views[id]?.post {
                    // A queued show request must not reopen Android's keyboard after a mode change.
                    if (workspace.keyboard.value == KeyboardKind.System && workspace.state.value.focused == id) {
                        views[id]?.let {
                            it.systemKeyboardEnabled = true
                            it.showKeyboard()
                        }
                    }
                }
            }
        }
    }

    fun chooseKeyboard(kind: KeyboardKind) {
        workspace.chooseKeyboard(kind)
        state.focused?.let { showKeyboard(it, kind) }
    }

    fun openSettings(page: SettingsPage) {
        keyboardOpen = false
        focusedId?.let { views[it]?.hideSystemKeyboard() }
        libraryPage = null
        settingsEntry = page
        settingsPage = page
    }

    fun openLibrary(page: LibraryPage) {
        keyboardOpen = false
        focusedId?.let { views[it]?.hideSystemKeyboard() }
        settingsPage = null
        libraryPage = page
    }

    fun goBackFromSettings() {
        settingsPage = when (settingsPage) {
            settingsEntry, null -> null
            SettingsPage.Shortcuts -> SettingsPage.Keyboard
            else -> SettingsPage.Main
        }
    }

    BackHandler(enabled = wantsVireoKeyboard) { keyboardOpen = false }
    BackHandler(enabled = settingsPage != null) { goBackFromSettings() }
    BackHandler(enabled = libraryPage == LibraryPage.Workspaces || libraryPage == LibraryPage.Connections) {
        libraryPage = null
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Ltr,
        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(windowColor)
                .windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
                .onGloballyPositioned { origin = it.positionInWindow() },
        ) {
            val density = LocalDensity.current
            val width = maxWidth
            val height = maxHeight
            val keyboardMetrics = KeyboardMetrics.forWindow(width, height)
            val vertical = fold?.takeIf { it.orientation == FoldingFeature.Orientation.VERTICAL }
            val gap = vertical?.let {
                with(density) { HingeGap((it.bounds.left - origin.x).toDp(), (it.bounds.right - origin.x).toDp()) }
            }
            val horizontal = fold?.takeIf { it.orientation == FoldingFeature.Orientation.HORIZONTAL }
            val horizontalGap = horizontal?.let {
                with(density) { HingeGap((it.bounds.top - origin.y).toDp(), (it.bounds.bottom - origin.y).toDp()) }
            }?.takeIf { it.start > 0.dp && it.end < height }
            val keyboardHeight = when {
                customKeyboardVisible -> keyboardMetrics.totalHeight
                systemKeyboardVisible || width < 600.dp -> keyboardMetrics.stripHeight
                else -> 0.dp
            }
            val layout = TerminalLayout.measure(width, height, showLabels, gap, horizontalGap, keyboardHeight)
            val axis = layout.axis(state.splitAxis)
            val visibleAxis = axis.takeIf {
                state.secondary != null && !state.maximized && libraryPage == null && settingsPage == null
            }
            val splitVisible = visibleAxis != null
            val singleAtHorizontalHinge = !splitVisible && horizontalGap != null
            val useUpperPanel = singleAtHorizontalHinge &&
                checkNotNull(horizontalGap).start >= height - horizontalGap.end
            val topInset = if (singleAtHorizontalHinge && !useUpperPanel) checkNotNull(horizontalGap).end else 0.dp
            val bottomInset = if (useUpperPanel) height - checkNotNull(horizontalGap).start else 0.dp
            val avoidVertical = vertical?.occlusionType == FoldingFeature.OcclusionType.FULL
            val chrome = if (avoidVertical) Modifier.absolutePadding(
                left = layout.chromeLeft, right = layout.chromeRight,
            ) else Modifier

            @Composable
            fun Pane(id: Int, modifier: Modifier) {
                val tab = state.tabs.first { it.id == id }
                key(id) {
                    TerminalPane(
                        tab.session, tab.title, state.focused == id, layout.wide, fontSize, modifier, workspace,
                        useSystemKeyboard = keyboardKind == KeyboardKind.System,
                        onKeyboard = { showKeyboard(id, keyboardKind) },
                        onConnections = {
                            val profile = sshProfiles.firstOrNull { it.id == tab.session.sshProfileId }
                            if (profile == null) openLibrary(LibraryPage.Connections) else reconnectTab = id
                        },
                        onAttach = { views[id] = it },
                        onDetach = { if (views[id] === it) views.remove(id) },
                    )
                }
            }

            Row(Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset)) {
                if (layout.wide) {
                    WorkspaceRail(
                        modifier = Modifier.width(layout.railWidth).fillMaxHeight(),
                        expanded = layout.railWidth > 64.dp,
                        onToggle = if (layout.canExpandRail) {
                            { showLabels = !showLabels }
                        } else null,
                        settingsSelected = settingsPage != null,
                        workspacesSelected = libraryPage == LibraryPage.Workspaces,
                        filesSelected = libraryPage == LibraryPage.Files,
                        connectionsSelected = libraryPage == LibraryPage.Connections,
                        onTerminal = {
                            settingsPage = null
                            libraryPage = null
                            showSessions = false
                            state.focused?.let { views[it]?.requestFocus() }
                        },
                        onSessions = { libraryPage = null; showSessions = true },
                        onWorkspaces = { openLibrary(LibraryPage.Workspaces) },
                        onFiles = { openLibrary(LibraryPage.Files) },
                        onConnections = { openLibrary(LibraryPage.Connections) },
                        onSettings = { openSettings(SettingsPage.Main) },
                    )
                }

                val page = settingsPage
                val destination = Modifier.weight(1f).fillMaxHeight()
                if (libraryPage == LibraryPage.Workspaces) {
                    ProjectsScreen(workspace, onTerminal = { libraryPage = null }, onBack = { libraryPage = null },
                        modifier = destination.reveal(LibraryPage.Workspaces).then(chrome))
                } else if (libraryPage == LibraryPage.Files) {
                    FilesScreen(workspace, root = workspace.filesRoot(), rootLabel = projectName ?: "Vireo home",
                        onExit = { libraryPage = null }, modifier = destination.reveal(LibraryPage.Files).then(chrome))
                } else if (libraryPage == LibraryPage.Connections) {
                    ConnectionsScreen(workspace, onExit = { libraryPage = null },
                        modifier = destination.reveal(LibraryPage.Connections).then(chrome))
                } else if (page != null) {
                    SettingsScreen(page, workspace, { settingsPage = it }, ::goBackFromSettings,
                        destination.reveal(SettingsPage.Main).then(chrome))
                } else {
                    Column(destination) {
                        Box(Modifier.fillMaxWidth().then(chrome)) {
                            WorkspaceToolbar(
                                state = state,
                                wide = layout.wide,
                                splitAxes = layout.splitAxes,
                                currentAxis = axis,
                                activeStatus = activeStatus,
                                projectName = projectName,
                                workspace = workspace,
                                onSessions = { showSessions = true },
                                onWorkspaces = { openLibrary(LibraryPage.Workspaces) },
                                onFiles = { openLibrary(LibraryPage.Files) },
                                onConnections = { openLibrary(LibraryPage.Connections) },
                                onKeyboard = { state.focused?.let { showKeyboard(it, keyboardKind) } },
                                onChooseKeyboard = ::chooseKeyboard,
                                onPaste = { focusedId?.let { views[it]?.pasteFromClipboard() } },
                                onSettings = { openSettings(SettingsPage.Main) },
                                onConfigureKeys = { openSettings(SettingsPage.Shortcuts) },
                                onExit = onExit,
                            )
                        }
                        val paneArea = Modifier.weight(1f).fillMaxWidth()
                            .then(if (splitVisible) Modifier else chrome)
                            .padding(PaneMargin)
                            .reveal(visibleAxis ?: focusedId, travel = 3.dp, duration = 160)
                        when {
                            focusedId == null -> Box(paneArea, contentAlignment = Alignment.Center) {
                                FilledTonalButton(onClick = workspace::newSession) { Text("New session") }
                            }
                            visibleAxis != null -> TwoTerminalPanes(
                                axis = visibleAxis,
                                requestedFraction = state.fraction(visibleAxis),
                                fold = if (visibleAxis == PaneAxis.SideBySide) vertical else horizontal,
                                onResize = { adjust -> workspace.resizeSplit(visibleAxis, adjust) },
                                onResizeFinished = workspace::saveActiveLayout,
                                modifier = paneArea,
                                first = { Pane(checkNotNull(state.primary), it) },
                                second = { Pane(checkNotNull(state.secondary), it) },
                            )
                            else -> Box(paneArea) { Pane(focusedId, Modifier.fillMaxSize()) }
                        }
                        if (activeTab != null && (customKeyboardVisible || !layout.wide || systemKeyboardVisible)) {
                            Box(Modifier.fillMaxWidth().then(chrome)) {
                                val send: (TerminalInput) -> Unit = { input ->
                                    views[activeTab.id]?.clearTextSelection()
                                    workspace.send(activeTab.id, input)
                                }
                                if (customKeyboardVisible) {
                                    key(activeTab.id) {
                                        Box(Modifier.reveal(activeTab.id, travel = 18.dp)) {
                                            TerminalKeyboard(
                                                accessories, active = true, keyboardMetrics, send,
                                                onSystemKeyboard = { chooseKeyboard(KeyboardKind.System) },
                                                onHide = { keyboardOpen = false },
                                                onConfigure = { openSettings(SettingsPage.Shortcuts) },
                                            )
                                        }
                                    }
                                } else {
                                    AccessoryRow(accessories, activeStatus == SessionStatus.Active, keyboardMetrics, send)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val reconnecting = state.tabs.firstOrNull { it.id == reconnectTab }
    val reconnectProfile = sshProfiles.firstOrNull { it.id == reconnecting?.session?.sshProfileId }
    if (reconnecting != null && reconnectProfile != null) {
        SshAuthDialog(reconnectProfile, onClose = { reconnectTab = null }) { credential ->
            val opened = workspace.connectSsh(reconnectProfile.id, credential, reconnecting.id)
            if (opened) reconnectTab = null
            opened
        }
    }
    if (showSessions) {
        SessionDialog(state, workspace, dismiss = { showSessions = false })
    }
}

@Composable
private fun TerminalPane(
    session: TerminalSession,
    title: String,
    focused: Boolean,
    framed: Boolean,
    fontSize: Int,
    modifier: Modifier,
    workspace: TerminalWorkspace,
    useSystemKeyboard: Boolean,
    onKeyboard: () -> Unit,
    onConnections: () -> Unit,
    onAttach: (TerminalView) -> Unit,
    onDetach: (TerminalView) -> Unit,
) {
    val state by session.state.collectAsState()
    val inputWarning by session.inputWarning.collectAsState()
    val pendingPaste by session.pendingPaste.collectAsState()
    val insets = with(LocalDensity.current) { 12.dp.roundToPx() }
    var view by remember { mutableStateOf<TerminalView?>(null) }
    val radius = 16.dp
    val radiusPx = with(LocalDensity.current) { radius.toPx() }
    val shape = RoundedCornerShape(radius)
    val border by animateColorAsState(
        if (focused && framed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = tween(160),
        label = "Pane focus",
    )
    val frame = modifier.clip(shape).border(1.dp, border, shape)
    val outline = remember(radiusPx) {
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
    }

    LaunchedEffect(focused, view) {
        if (focused) view?.requestFocus()
    }

    val paste = pendingPaste
    if (focused && paste != null && state.status == SessionStatus.Active) {
        AlertDialog(
            onDismissRequest = session::dismissPaste,
            title = { Text("Paste into $title?") },
            text = { Text("This text could run commands immediately.") },
            confirmButton = {
                TextButton(onClick = {
                    session.dismissPaste()
                    workspace.send(session.id, TerminalInput.Paste(paste, confirmed = true))
                }) { Text("Paste") }
            },
            dismissButton = { TextButton(onClick = session::dismissPaste) { Text("Cancel") } },
        )
    }

    val hostKey = state.hostKey
    val remote = session.ssh?.profile
    if (focused && hostKey != null && remote != null) {
        AlertDialog(
            onDismissRequest = session::cancelHostVerification,
            title = { Text("Verify SSH host") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(remote.address)
                    Text(hostKey, style = MaterialTheme.typography.bodySmall)
                    Text("Compare this fingerprint with your server before you connect.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!workspace.trustSshHost(session, hostKey)) session.cancelHostVerification()
                }) { Text("Trust and connect") }
            },
            dismissButton = {
                TextButton(onClick = session::cancelHostVerification) { Text("Cancel") }
            },
        )
    }

    val terminalColors = LocalTerminalColors.current
    val typeface = LocalTerminalTypeface.current
    // With TalkBack on, new output in the focused pane is read aloud once it settles.
    val speaking = rememberTouchExploration()
    var announcement by remember { mutableStateOf("") }
    if (speaking && focused) {
        val speech = remember(session) { TerminalSpeech() }
        LaunchedEffect(state.frame) {
            delay(400)
            state.frame?.let(speech::update)?.let { announcement = it }
        }
    }
    Box(frame.background(Color(terminalColors.background))) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                TerminalView(context).apply {
                    setPadding(insets, insets, insets, insets)
                    clipToOutline = true
                    systemKeyboardEnabled = useSystemKeyboard
                    onGrid = session::resize
                    onPaneFocus = { workspace.select(session.id) }
                    onInput = { workspace.send(session.id, it) }
                    view = this
                    onAttach(this)
                }
            },
            onRelease = {
                it.active = false
                it.onKeyboardRequest = {}
                onDetach(it)
            },
            update = {
                // Clip the native Canvas view as well as the Compose frame.
                if (it.outlineProvider !== outline) it.outlineProvider = outline
                it.contentDescription = "Terminal screen, $title"
                it.onKeyboardRequest = onKeyboard
                it.systemKeyboardEnabled = useSystemKeyboard
                it.setTerminalTypeface(typeface)
                it.setTerminalFontSize(fontSize)
                it.active = state.status == SessionStatus.Active
                it.selectedPane = focused
                it.frame = state.frame
            },
        )
        // Compose leaves out nodes hidden under a later sibling, so this sits above the terminal.
        // Read the text here, not inside the semantics block, so a change recomposes this node.
        val spoken = announcement
        Box(Modifier.align(Alignment.BottomEnd).size(1.dp).clearAndSetSemantics {
            if (spoken.isNotEmpty()) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = spoken
            }
        })

        if (state.status == SessionStatus.Ended || state.status == SessionStatus.Error) {
            Column(
                Modifier.align(Alignment.Center).clip(shape)
                    .background(MaterialTheme.colorScheme.surface).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    state.error ?: "Shell ended",
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (session.sshProfileId != null) {
                    FilledTonalButton(onClick = onConnections) { Text("Reconnect SSH") }
                } else {
                    FilledTonalButton(onClick = { workspace.select(session.id); session.restart() }) { Text("Restart") }
                }
            }
        } else if (remote != null && state.status == SessionStatus.Starting) {
            Text("Connecting to ${remote.name}…", Modifier.align(Alignment.Center).padding(16.dp))
        } else if (inputWarning) {
            Text(
                "Input is too large or the terminal is busy.",
                Modifier.align(Alignment.BottomCenter).background(MaterialTheme.colorScheme.surface)
                    .padding(8.dp),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun rememberTouchExploration(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var enabled by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}
