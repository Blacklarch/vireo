// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.window.layout.FoldingFeature

@Composable
internal fun WorkspaceScreen(workspace: TerminalWorkspace, fold: FoldingFeature?) {
    val state by workspace.state.collectAsState()
    var showSessions by rememberSaveable { mutableStateOf(false) }
    var showLabels by rememberSaveable { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val views = remember { mutableStateMapOf<Int, TerminalView>() }
    val activeTab = state.tabs.firstOrNull { it.id == state.focused }
    val activeStatus = activeTab?.session?.state?.collectAsState()?.value?.status
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Ltr,
        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(terminalBackground)
                .windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
                .onGloballyPositioned { origin = it.positionInWindow() },
        ) {
            val density = LocalDensity.current
            val width = maxWidth
            val vertical = fold?.takeIf { it.orientation == FoldingFeature.Orientation.VERTICAL }
            val gap = vertical?.let {
                with(density) { HingeGap((it.bounds.left - origin.x).toDp(), (it.bounds.right - origin.x).toDp()) }
            }
            val horizontal = fold?.takeIf { it.orientation == FoldingFeature.Orientation.HORIZONTAL }
            val top = horizontal?.let { with(density) { (it.bounds.top - origin.y).toDp() } }
            val bottom = horizontal?.let { with(density) { (it.bounds.bottom - origin.y).toDp() } }
            val avoidHorizontal = top != null && bottom != null && top > 0.dp && bottom < maxHeight
            val useUpperPanel = avoidHorizontal && checkNotNull(top) >= maxHeight - checkNotNull(bottom)
            val topInset = if (avoidHorizontal && !useUpperPanel) checkNotNull(bottom) else 0.dp
            val bottomInset = if (useUpperPanel) maxHeight - checkNotNull(top) else 0.dp
            val layout = TerminalLayout.measure(width, maxHeight - topInset - bottomInset, showLabels, gap)
            val splitVisible = state.secondary != null && layout.canSplit
            val avoidVertical = vertical?.occlusionType == FoldingFeature.OcclusionType.FULL
            val chrome = if (avoidVertical) Modifier.absolutePadding(
                left = layout.chromeLeft, right = layout.chromeRight,
            ) else Modifier

            Row(Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset)) {
                if (layout.wide) {
                    WorkspaceRail(
                        modifier = Modifier.width(layout.railWidth).fillMaxHeight(),
                        expanded = layout.railWidth > 64.dp,
                        onToggle = if (layout.canExpandRail) {
                            { showLabels = !showLabels }
                        } else null,
                        onTerminal = {
                            showSessions = false
                            state.focused?.let { views[it]?.requestFocus() }
                        },
                        onSessions = { showSessions = true },
                    )
                }

                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).then(chrome)) {
                        WorkspaceToolbar(
                            state = state,
                            wide = layout.wide,
                            canSplit = layout.canSplit,
                            activeStatus = activeStatus,
                            workspace = workspace,
                            onSessions = { showSessions = true },
                            onKeyboard = {
                                state.focused?.let { id -> views[id]?.post { views[id]?.showKeyboard() } }
                            },
                        )
                    }
                    if (state.focused == null) {
                        Box(Modifier.weight(1f).fillMaxWidth().then(chrome), contentAlignment = Alignment.Center) {
                            FilledTonalButton(onClick = workspace::newSession) { Text("New session") }
                        }
                    } else {
                        Row(
                            Modifier.weight(1f).fillMaxWidth().then(if (splitVisible) Modifier else chrome)
                                .padding(
                                    horizontal = if (layout.wide) 8.dp else 0.dp,
                                    vertical = if (layout.wide) 8.dp else 0.dp,
                                ),
                        ) {
                            val ids = if (splitVisible) listOfNotNull(state.primary, state.secondary)
                                else listOfNotNull(state.focused)
                            val divider = layout.hinge?.width?.coerceAtLeast(8.dp) ?: 8.dp
                            val hingeInset = 8.dp + (divider - (layout.hinge?.width ?: divider)) / 2
                            ids.forEachIndexed { index, id ->
                                if (index > 0) Spacer(Modifier.width(divider))
                                val weight = when {
                                    !splitVisible || layout.hinge == null -> 1f
                                    index == 0 -> (layout.leftOfHinge - hingeInset).value
                                    else -> (layout.rightOfHinge - hingeInset).value
                                }
                                val session = checkNotNull(state.session(id))
                                val title = state.tabs.first { it.id == id }.title
                                key(id) {
                                    TerminalPane(
                                        session, title, state.focused == id, layout.wide,
                                        Modifier.weight(weight).fillMaxHeight(), workspace,
                                        onAttach = { views[id] = it },
                                        onDetach = { if (views[id] === it) views.remove(id) },
                                    )
                                }
                            }
                        }
                    }
                    if (activeTab != null && (!layout.wide || keyboardVisible)) {
                        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).then(chrome)) {
                            Column {
                                AccessoryRow(activeStatus == SessionStatus.Active) { input ->
                                    workspace.send(activeTab.id, input)
                                }
                            }
                        }
                    }
                }
            }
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
    modifier: Modifier,
    workspace: TerminalWorkspace,
    onAttach: (TerminalView) -> Unit,
    onDetach: (TerminalView) -> Unit,
) {
    val state by session.state.collectAsState()
    val inputWarning by session.inputWarning.collectAsState()
    val insets = with(LocalDensity.current) { 12.dp.roundToPx() }
    var view by remember { mutableStateOf<TerminalView?>(null) }
    val shape = RoundedCornerShape(12.dp)
    val frame = if (framed) {
        modifier.clip(shape).border(
            1.dp, if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            shape,
        )
    } else modifier

    LaunchedEffect(focused, view) {
        if (focused) view?.requestFocus()
    }

    Box(frame.background(terminalBackground)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                TerminalView(context).apply {
                    setPadding(insets, insets, insets, insets)
                    onGrid = session::resize
                    onPaneFocus = { workspace.select(session.id) }
                    onInput = { workspace.send(session.id, it) }
                    view = this
                    onAttach(this)
                }
            },
            onRelease = {
                it.active = false
                onDetach(it)
            },
            update = {
                it.contentDescription = "Terminal screen, $title"
                it.active = state.status == SessionStatus.Active
                it.selectedPane = focused
                it.frame = state.frame
            },
        )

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
                FilledTonalButton(onClick = { workspace.select(session.id); session.restart() }) {
                    Text("Restart")
                }
            }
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
