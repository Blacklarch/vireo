// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal const val DefaultTerminalFontSize = 14
internal val TerminalFontSizes = 10..26

internal data class ShellTab(val session: TerminalSession, val title: String) {
    val id get() = session.id
}

internal data class WorkspaceState(
    val tabs: List<ShellTab>,
    val primary: Int? = null,
    val secondary: Int? = null,
    val focused: Int? = primary,
    val maximized: Boolean = false,
    val splitAxis: PaneAxis = PaneAxis.SideBySide,
    val sideBySideFraction: Float = DefaultSplitFraction,
    val stackedFraction: Float = DefaultSplitFraction,
) {
    fun fraction(axis: PaneAxis): Float = if (axis == PaneAxis.SideBySide) sideBySideFraction else stackedFraction

    fun session(id: Int?): TerminalSession? = tabs.firstOrNull { it.id == id }?.session
}

internal class TerminalWorkspace(application: Application) : AndroidViewModel(application) {
    private val home = (application.filesDir.absolutePath + '\u0000').encodeToByteArray()
    private val preferences = application.getSharedPreferences("keyboard", Context.MODE_PRIVATE)
    private val defaultKeyboardKind = MutableStateFlow(
        if (preferences.getBoolean("system", false)) KeyboardKind.System else KeyboardKind.Vireo,
    )
    val defaultKeyboard = defaultKeyboardKind.asStateFlow()
    private val keyboardKind = MutableStateFlow(defaultKeyboardKind.value)
    val keyboard = keyboardKind.asStateFlow()
    private val fontSize = MutableStateFlow(
        preferences.getInt("fontSize", DefaultTerminalFontSize).coerceIn(TerminalFontSizes),
    )
    val terminalFontSize = fontSize.asStateFlow()
    private val accessoryPreferences = MutableStateFlow(
        AccessoryKey.entries.filter { preferences.getBoolean(it.name, it in defaultAccessories) },
    )
    val accessories = accessoryPreferences.asStateFlow()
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

    fun split(axis: PaneAxis) {
        val current = workspace.value
        if (current.primary == null || current.secondary != null) return
        val tab = newTab()
        workspace.value = current.copy(
            tabs = current.tabs + tab, secondary = tab.id, focused = tab.id, splitAxis = axis,
        )
    }

    fun showSinglePane() {
        val current = workspace.value
        workspace.value = WorkspaceState(current.tabs, primary = current.focused)
    }

    fun toggleMaximized() {
        val current = workspace.value
        if (current.secondary != null) workspace.value = current.copy(maximized = !current.maximized)
    }

    fun changeAxis(axis: PaneAxis) {
        val current = workspace.value
        if (current.secondary != null) workspace.value = current.copy(splitAxis = axis)
    }

    fun resizeSplit(axis: PaneAxis, adjust: (Float) -> Float) {
        val current = workspace.value
        if (current.secondary == null) return
        workspace.value = when (axis) {
            PaneAxis.SideBySide -> current.copy(sideBySideFraction = adjust(current.sideBySideFraction))
            PaneAxis.Stacked -> current.copy(stackedFraction = adjust(current.stackedFraction))
        }
    }

    fun chooseKeyboard(kind: KeyboardKind) {
        keyboardKind.value = kind
    }

    fun setDefaultKeyboard(kind: KeyboardKind) {
        defaultKeyboardKind.value = kind
        chooseKeyboard(kind)
        preferences.edit().putBoolean("system", kind == KeyboardKind.System).apply()
    }

    fun setTerminalFontSize(size: Int) {
        val bounded = size.coerceIn(TerminalFontSizes)
        if (fontSize.value == bounded) return
        fontSize.value = bounded
        preferences.edit().putInt("fontSize", bounded).apply()
    }

    fun setAccessory(key: AccessoryKey, enabled: Boolean) {
        val current = accessoryPreferences.value
        accessoryPreferences.value = AccessoryKey.entries.filter { if (it == key) enabled else it in current }
        preferences.edit().putBoolean(key.name, enabled).apply()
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

    private companion object {
        val defaultAccessories = setOf(
            AccessoryKey.Escape, AccessoryKey.Tab, AccessoryKey.Interrupt, AccessoryKey.Up,
            AccessoryKey.Down, AccessoryKey.Left, AccessoryKey.Right, AccessoryKey.Control, AccessoryKey.Alt,
        )
    }

    fun send(id: Int, input: TerminalInput) {
        val current = workspace.value
        if (current.focused == id) current.session(id)?.send(input)
    }
}
