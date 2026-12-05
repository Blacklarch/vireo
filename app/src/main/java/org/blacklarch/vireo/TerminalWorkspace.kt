// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ShellTab(val session: TerminalSession, val title: String) {
    val id get() = session.id
}

internal data class WorkspaceState(
    val tabs: List<ShellTab>,
    val primary: Int? = null,
    val secondary: Int? = null,
    val focused: Int? = primary,
) {
    fun session(id: Int?): TerminalSession? = tabs.firstOrNull { it.id == id }?.session
}

internal class TerminalWorkspace(application: Application) : AndroidViewModel(application) {
    private val home = (application.filesDir.absolutePath + '\u0000').encodeToByteArray()
    private var nextId = 1
    private val workspace = MutableStateFlow(WorkspaceState(emptyList()))
    val state = workspace.asStateFlow()

    init { newSession() }

    private fun newTab(): ShellTab {
        val id = nextId++
        return ShellTab(TerminalSession(id, home, viewModelScope), "Shell $id")
    }

    fun newSession() {
        val tab = newTab()
        val current = workspace.value
        workspace.value = placeInFocusedPane(current.copy(tabs = current.tabs + tab), tab.id)
    }

    fun select(id: Int) {
        val current = workspace.value
        if (current.session(id) == null || id == current.focused) return
        workspace.value = if (id == current.primary || id == current.secondary) {
            current.copy(focused = id)
        } else {
            placeInFocusedPane(current, id)
        }
    }

    private fun placeInFocusedPane(current: WorkspaceState, id: Int): WorkspaceState =
        if (current.secondary != null && current.focused == current.secondary) {
            current.copy(secondary = id, focused = id)
        } else {
            current.copy(primary = id, focused = id)
        }

    fun split() {
        val current = workspace.value
        if (current.primary == null || current.secondary != null) return
        val tab = newTab()
        workspace.value = current.copy(tabs = current.tabs + tab, secondary = tab.id, focused = tab.id)
    }

    fun showSinglePane() {
        val current = workspace.value
        workspace.value = current.copy(primary = current.focused, secondary = null)
    }

    fun rename(id: Int, title: String) {
        val name = title.trim().take(32)
        if (name.isEmpty()) return
        val current = workspace.value
        workspace.value = current.copy(tabs = current.tabs.map {
            if (it.id == id) it.copy(title = name) else it
        })
    }

    fun close(id: Int) {
        val current = workspace.value
        val session = current.session(id) ?: return
        val index = current.tabs.indexOfFirst { it.id == id }
        val tabs = current.tabs.filterNot { it.id == id }
        workspace.value = when (id) {
            current.primary, current.secondary -> {
                val remainingPane = if (id == current.primary) current.secondary else current.primary
                WorkspaceState(tabs, primary = remainingPane ?: tabs.getOrNull(
                    index.coerceAtMost(tabs.lastIndex),
                )?.id)
            }
            else -> current.copy(tabs = tabs)
        }
        session.close()
    }

    fun send(id: Int, input: TerminalInput) {
        val current = workspace.value
        if (current.focused == id) current.session(id)?.send(input)
    }
}
