// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal const val DefaultTerminalFontSize = 14
internal val TerminalFontSizes = 10..26

internal data class ShellTab(val session: TerminalSession, val title: String, val folder: String? = null) {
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
    private val sshStore = SshStore(application)
    private val sshProfilesFlow = MutableStateFlow(sshStore.read())
    val sshProfiles = sshProfilesFlow.asStateFlow()
    private val home = directoryBytes(application.filesDir.absolutePath)
    private val homeFolder = application.filesDir.canonicalFile
    private val store = ProjectStore(application)
    private val projectsFlow = MutableStateFlow(store.read())
    val projects = projectsFlow.asStateFlow()
    private val activeProjectFlow = MutableStateFlow<String?>(null)
    val activeProject = activeProjectFlow.asStateFlow()
    private val runningProjects = mutableMapOf<String?, WorkspaceState>()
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

    init {
        writeShellRc(application.filesDir)
        newSession()
    }

    fun displayFolder(folder: String) = store.displayFolder(folder)

    fun saveProject(projectId: String?, title: String, path: String, createFolder: Boolean): String? {
        val name = title.trim().take(48)
        if (name.isBlank()) return "Enter a workspace name."
        val folder = store.resolveFolder(path, createFolder).getOrElse {
            return it.message ?: "Could not open the starting folder."
        }.path
        if (projectId == null) {
            val project = SavedProject(UUID.randomUUID().toString(), name, folder)
            updateProjects(projectsFlow.value + project)
            switchProject(project.id, restore(project))
        } else {
            updateProjects(projectsFlow.value.map {
                if (it.id == projectId) it.copy(name = name, folder = folder) else it
            })
            val state = if (projectId == activeProjectFlow.value) workspace.value else runningProjects[projectId]
            state?.tabs?.filter { it.session.ssh == null }?.forEach {
                it.session.startingDirectory = tabDirectory(File(folder), it.folder)
            }
        }
        return null
    }

    fun openProject(id: String?): String? {
        if (activeProjectFlow.value == id) return null
        val project = projectsFlow.value.firstOrNull { it.id == id }
        val next = runningProjects[id] ?: run {
            if (project == null) return "Workspace is unavailable."
            store.resolveFolder(project.folder).getOrElse { return it.message ?: "Could not open the starting folder." }
            restore(project)
        }
        switchProject(id, next)
        return null
    }

    private fun switchProject(id: String?, next: WorkspaceState) {
        saveActiveLayout()
        runningProjects[activeProjectFlow.value] = workspace.value
        runningProjects.remove(id)
        activeProjectFlow.value = id
        workspace.value = next
    }

    private fun restore(project: SavedProject): WorkspaceState {
        val layout = project.layout
        val root = File(project.folder)
        val tabs = layout.titles.mapIndexed { index, title -> newTab(title, root, layout.folders.getOrNull(index)) }
        val primary = tabs.getOrNull(layout.primary)?.id ?: tabs.firstOrNull()?.id
        val secondary = tabs.getOrNull(layout.secondary)?.id?.takeIf { it != primary }
        val focus = tabs.getOrNull(layout.focused)?.id?.takeIf { it == primary || it == secondary } ?: primary
        return WorkspaceState(tabs, primary, secondary, focus, layout.maximized && secondary != null,
            layout.axis, layout.sideBySide, layout.stacked)
    }

    private fun updateProjects(next: List<SavedProject>) {
        if (next == projectsFlow.value) return
        store.write(next)
        projectsFlow.value = next
    }

    fun saveActiveLayout() {
        val id = activeProjectFlow.value ?: return
        val current = workspace.value
        val tabs = current.tabs.filter { it.session.ssh == null }
        val previous = projectsFlow.value.firstOrNull { it.id == id }?.layout ?: return
        fun localPosition(tabId: Int?, previousPosition: Int): Int {
            if (current.session(tabId)?.ssh == null) return tabs.indexOfFirst { it.id == tabId }
            val previousTitle = previous.titles.getOrNull(previousPosition) ?: return -1
            return tabs.indexOfFirst { it.title == previousTitle && it.folder == previous.folders.getOrNull(previousPosition) }
        }
        val primary = localPosition(current.primary, previous.primary)
        val secondary = localPosition(current.secondary, previous.secondary).takeUnless { it == primary } ?: -1
        val focused = localPosition(current.focused, previous.focused)
        val layout = SavedLayout(
            tabs.map { it.title },
            primary.takeIf { it >= 0 } ?: secondary.takeIf { it >= 0 } ?: 0,
            secondary.takeIf { primary >= 0 } ?: -1,
            focused,
            current.splitAxis, current.sideBySideFraction, current.stackedFraction, current.maximized,
            tabs.map { it.folder },
        )
        updateProjects(projectsFlow.value.map { if (it.id == id) it.copy(layout = layout) else it })
    }

    private fun updateState(next: WorkspaceState) {
        workspace.value = next
        saveActiveLayout()
    }

    fun filesRoot(): File =
        projectsFlow.value.firstOrNull { it.id == activeProjectFlow.value }?.folder?.let(::File) ?: homeFolder

    private fun newTab(root: File = filesRoot(), folder: String? = null): ShellTab {
        val titles = workspace.value.tabs.mapTo(mutableSetOf()) { it.title }
        val title = generateSequence(1) { it + 1 }.map { "Shell $it" }.first { it !in titles }
        return newTab(title, root, folder)
    }

    private fun newTab(title: String, root: File, folder: String?): ShellTab =
        ShellTab(TerminalSession(nextId++, home, tabDirectory(root, folder), viewModelScope), title, folder)

    private fun tabDirectory(root: File, folder: String?): ByteArray? =
        if (folder == null) directoryBytes(root.path)
        else runCatching { directoryBytes(workspacePath(root, folder).path) }.getOrNull()

    fun newSession() {
        appendTab(newTab())
    }

    fun saveSshHost(id: String?, name: String, host: String, port: String, user: String): String? {
        val current = sshProfilesFlow.value
        val previous = current.firstOrNull { it.id == id }
        val profile = sshStore.profile(previous, name, host, port, user).getOrElse {
            return it.message ?: "Could not save this host."
        }
        updateSshHosts(if (previous == null) current + profile else current.map { if (it.id == id) profile else it })
        return null
    }

    fun forgetSshHostKey(id: String) = updateSshHosts(sshProfilesFlow.value.map {
        if (it.id == id) it.copy(fingerprint = null) else it
    })

    private fun updateSshHosts(next: List<SshProfile>) {
        sshStore.write(next)
        sshProfilesFlow.value = next
    }

    fun connectSsh(id: String, password: String) {
        val profile = sshProfilesFlow.value.firstOrNull { it.id == id } ?: return
        val request = SshRequest(profile, password.encodeToByteArray())
        appendTab(ShellTab(TerminalSession(nextId++, home, null, viewModelScope, request), profile.name))
    }

    fun trustSshHost(session: TerminalSession, fingerprint: String): Boolean {
        val original = session.ssh?.profile ?: return false
        val current = sshProfilesFlow.value.firstOrNull { it.id == original.id } ?: return false
        if (!current.sameHost(original) || current.fingerprint?.let { it != fingerprint } == true) return false
        updateSshHosts(sshProfilesFlow.value.map { if (it.id == current.id) it.copy(fingerprint = fingerprint) else it })
        session.trustHostKey(fingerprint)
        return true
    }

    suspend fun openFolderSession(root: File, folder: String): String? {
        val project = activeProjectFlow.value
        val relative = withContext(Dispatchers.IO) {
            runCatching {
                val directory = terminalFolder(root, folder)
                root.canonicalFile.toPath().relativize(directory.toPath()).toString()
            }
        }.getOrElse { return it.message ?: "Could not open this folder." }
        if (project != activeProjectFlow.value || root != filesRoot()) return "The active workspace has changed."
        appendTab(newTab(root, relative.ifEmpty { null }))
        return null
    }

    private fun appendTab(tab: ShellTab) {
        val current = workspace.value
        updateState(placeInFocusedPane(current.copy(tabs = current.tabs + tab), tab.id))
    }

    fun select(id: Int) {
        val current = workspace.value
        if (current.session(id) == null || id == current.focused) return
        updateState(if (id == current.primary || id == current.secondary) {
            current.copy(focused = id)
        } else {
            placeInFocusedPane(current, id)
        })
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
        updateState(current.copy(
            tabs = current.tabs + tab, secondary = tab.id, focused = tab.id, splitAxis = axis,
        ))
    }

    fun showSinglePane() {
        val current = workspace.value
        updateState(current.copy(primary = current.focused, secondary = null, maximized = false))
    }

    fun toggleMaximized() {
        val current = workspace.value
        if (current.secondary != null) updateState(current.copy(maximized = !current.maximized))
    }

    fun changeAxis(axis: PaneAxis) {
        val current = workspace.value
        if (current.secondary != null) updateState(current.copy(splitAxis = axis))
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
        updateState(current.copy(tabs = current.tabs.map {
            if (it.id == id) it.copy(title = name) else it
        }))
    }

    fun close(id: Int) {
        val current = workspace.value
        val session = current.session(id) ?: return
        val index = current.tabs.indexOfFirst { it.id == id }
        val tabs = current.tabs.filterNot { it.id == id }
        updateState(when (id) {
            current.primary, current.secondary -> {
                val remainingPane = if (id == current.primary) current.secondary else current.primary
                val primary = remainingPane ?: tabs.getOrNull(index.coerceAtMost(tabs.lastIndex))?.id
                current.copy(tabs = tabs, primary = primary, secondary = null, focused = primary, maximized = false)
            }
            else -> current.copy(tabs = tabs)
        })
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

    override fun onCleared() {
        (runningProjects.values + workspace.value).flatMap { it.tabs }.forEach { it.session.close() }
        super.onCleared()
    }
}

private fun directoryBytes(path: String) = (path + '\u0000').encodeToByteArray()
