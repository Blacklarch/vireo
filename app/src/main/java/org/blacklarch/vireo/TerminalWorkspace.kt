// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.app.Application
import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

internal class TerminalWorkspace(application: Application, val appearance: Appearance, loamTools: LoamTools) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sshStore = SshStore(application)
    private val sshProfilesFlow = MutableStateFlow(sshStore.read())
    val sshProfiles = sshProfilesFlow.asStateFlow()
    private val shells = LocalShells(application, loamTools)
    private val shellCommand = { shells.command(shellKindFlow.value) }
    private val homeFolder = application.filesDir.canonicalFile
    private val store = ProjectStore(application)
    private val projectsFlow = MutableStateFlow(store.read())
    val projects = projectsFlow.asStateFlow()
    private val activeProjectFlow = MutableStateFlow<String?>(null)
    val activeProject = activeProjectFlow.asStateFlow()
    private val runningProjects = mutableMapOf<String?, WorkspaceState>()
    private val preferences = application.getSharedPreferences("keyboard", Context.MODE_PRIVATE)
    // Android's keyboard with the accessory row is the default; the Vireo keyboard is opt-in.
    private val defaultKeyboardKind = MutableStateFlow(storedKeyboard())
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
    private val sessionStore = SessionStore(application)
    private val restoreTabsFlow = MutableStateFlow(preferences.getBoolean("restoreTabs", true))
    val restoreTabs = restoreTabsFlow.asStateFlow()
    private val keepAliveFlow = MutableStateFlow(preferences.getBoolean("keepAlive", true))
    /** Whether this build includes Bash; without it local sessions use Android's shell. */
    val bashAvailable = shells.bashAvailable
    private val shellKindFlow = MutableStateFlow(storedShell())
    /** The shell new local sessions start. */
    val shellKind = shellKindFlow.asStateFlow()
    val keepAlive = keepAliveFlow.asStateFlow()
    /** Resolved terminal colors; the UI resolves "Match app theme" against the current app colors. */
    val terminalColors = MutableStateFlow(TerminalScheme.VireoDark.resolve(VireoDarkColors))
    private var nextId = 1
    private val workspace = MutableStateFlow(WorkspaceState(emptyList()))
    val state = workspace.asStateFlow()
    private val sessionCountFlow = MutableStateFlow(0)
    /** Open sessions across every workspace, including ones that are not on screen. */
    val sessionCount = sessionCountFlow.asStateFlow()
    private val exitFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Emits when the user exits Vireo, so open windows can close. */
    val exits = exitFlow.asSharedFlow()

    private var started = false

    init {
        writeShellRc(application.filesDir)
        scope.launch {
            workspace.collect { current ->
                sessionCountFlow.value = current.tabs.size + runningProjects.values.sumOf { it.tabs.size }
            }
        }
    }

    private fun storedShell() =
        if (bashAvailable && preferences.getString("shell", null) != ShellKind.Android.name) ShellKind.Bash
        else ShellKind.Android

    /** Applies to sessions started or restarted from now on. */
    fun setShell(kind: ShellKind) {
        val stored = if (kind == ShellKind.Bash && !bashAvailable) ShellKind.Android else kind
        shellKindFlow.value = stored
        preferences.edit().putString("shell", stored.name).apply()
    }

    private fun storedKeyboard() =
        if (preferences.getBoolean("system", true)) KeyboardKind.System else KeyboardKind.Vireo

    /**
     * Opens the first sessions when a window appears: restored tabs if available, otherwise one
     * new shell. Does nothing while sessions are already running. After [exitAll] it re-reads
     * saved settings so the next window starts fresh.
     */
    fun start() {
        if (started) return
        started = true
        defaultKeyboardKind.value = storedKeyboard()
        keyboardKind.value = defaultKeyboardKind.value
        fontSize.value = preferences.getInt("fontSize", DefaultTerminalFontSize).coerceIn(TerminalFontSizes)
        accessoryPreferences.value = AccessoryKey.entries.filter { preferences.getBoolean(it.name, it in defaultAccessories) }
        keepAliveFlow.value = preferences.getBoolean("keepAlive", true)
        shellKindFlow.value = storedShell()
        restoreTabsFlow.value = preferences.getBoolean("restoreTabs", true)
        projectsFlow.value = store.read()
        sshProfilesFlow.value = sshStore.read()
        val snapshot = sessionStore.read()?.takeIf { restoreTabsFlow.value }
        if (snapshot != null) restoreSnapshot(snapshot) else newSession()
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
            state?.tabs?.filter { it.session.sshProfileId == null }?.forEach {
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
        val tabs = layout.titles.mapIndexed { index, title ->
            val profile = layout.sshProfiles.getOrNull(index)
            if (profile != null) sshTab(title, profile) else newTab(title, root, layout.folders.getOrNull(index))
        }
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
        val tabs = current.tabs
        fun position(tabId: Int?) = tabs.indexOfFirst { it.id == tabId }
        val layout = SavedLayout(
            tabs.map { it.title }, position(current.primary), position(current.secondary), position(current.focused),
            current.splitAxis, current.sideBySideFraction, current.stackedFraction, current.maximized,
            tabs.map { it.folder }, tabs.map { it.session.sshProfileId },
        )
        updateProjects(projectsFlow.value.map { if (it.id == id) it.copy(layout = layout) else it })
    }

    private fun updateState(next: WorkspaceState) {
        workspace.value = next
        saveActiveLayout()
        persistSession()
    }

    fun filesRoot(): File =
        projectsFlow.value.firstOrNull { it.id == activeProjectFlow.value }?.folder?.let(::File) ?: homeFolder

    private fun newTab(root: File = filesRoot(), folder: String? = null): ShellTab {
        val titles = workspace.value.tabs.mapTo(mutableSetOf()) { it.title }
        val title = generateSequence(1) { it + 1 }.map { "Shell $it" }.first { it !in titles }
        return newTab(title, root, folder)
    }

    private fun newTab(title: String, root: File, folder: String?): ShellTab =
        ShellTab(TerminalSession(nextId++, shellCommand, tabDirectory(root, folder), scope, terminalColors, appearance.cursor), title, folder)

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

    private fun sshTab(title: String, profileId: String, request: SshRequest? = null): ShellTab =
        ShellTab(TerminalSession(nextId++, shellCommand, null, scope, terminalColors, appearance.cursor, request, profileId), title)

    fun connectSsh(id: String, credential: SshCredential, replaceTabId: Int? = null): Boolean {
        val profile = sshProfilesFlow.value.firstOrNull { it.id == id }
        val current = workspace.value
        val previous = current.tabs.firstOrNull { it.id == replaceTabId && it.session.sshProfileId == id }
        if (profile == null || (replaceTabId != null && previous == null)) {
            credential.clear()
            return false
        }
        val tab = sshTab(previous?.title ?: profile.name, id, SshRequest(profile, credential))
        if (previous == null) {
            appendTab(tab)
        } else {
            fun replace(value: Int?) = if (value == previous.id) tab.id else value
            updateState(current.copy(
                tabs = current.tabs.map { if (it.id == previous.id) tab else it },
                primary = replace(current.primary), secondary = replace(current.secondary), focused = replace(current.focused),
            ))
            previous.session.close()
        }
        return true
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

    fun setRestoreTabs(enabled: Boolean) {
        restoreTabsFlow.value = enabled
        preferences.edit().putBoolean("restoreTabs", enabled).apply()
        if (enabled) persistSession() else sessionStore.clear()
    }

    // A replaced window stops after its successor starts, so visibility is a count, not a flag.
    private var startedWindows = 0

    /** Sessions keep reading output in the background but only build frames while a window is visible. */
    fun windowStarted() {
        startedWindows++
        TerminalSession.appVisible = true
        workspace.value.tabs.forEach { it.session.wake() }
    }

    fun windowStopped() {
        startedWindows = (startedWindows - 1).coerceAtLeast(0)
        TerminalSession.appVisible = startedWindows > 0
    }

    /** Saves tab names, folders and layout so they can reopen if Android stops the process. */
    fun persistSession() {
        if (!started || !restoreTabsFlow.value) return
        val current = workspace.value
        val tabs = current.tabs
        val fallback = filesRoot().path
        fun position(id: Int?) = tabs.indexOfFirst { it.id == id }
        sessionStore.write(SessionSnapshot(
            activeProjectFlow.value,
            tabs.map { tab ->
                val profile = tab.session.sshProfileId
                val directory = if (profile == null) tab.session.currentDirectory()
                    ?: tab.session.startingDirectory?.decodeToString()?.trimEnd('\u0000') ?: fallback else ""
                RestoredTab(tab.title, tab.folder, directory, profile)
            },
            position(current.primary), position(current.secondary), position(current.focused),
            current.splitAxis, current.sideBySideFraction, current.stackedFraction, current.maximized,
        ))
    }

    private fun restoreSnapshot(snapshot: SessionSnapshot) {
        val project = projectsFlow.value.firstOrNull { it.id == snapshot.project }
        val root = project?.folder?.let(::File) ?: homeFolder
        val tabs = snapshot.tabs.map { saved ->
            saved.sshProfileId?.let { return@map sshTab(saved.title, it) }
            val directory = File(saved.directory).takeIf { it.isDirectory } ?: root
            ShellTab(
                TerminalSession(nextId++, shellCommand, directoryBytes(directory.path), scope, terminalColors, appearance.cursor),
                saved.title, saved.folder,
            )
        }
        val primary = tabs.getOrNull(snapshot.primary)?.id ?: tabs.first().id
        val secondary = tabs.getOrNull(snapshot.secondary)?.id?.takeIf { it != primary }
        val focused = tabs.getOrNull(snapshot.focused)?.id?.takeIf { it == primary || it == secondary } ?: primary
        activeProjectFlow.value = project?.id
        workspace.value = WorkspaceState(tabs, primary, secondary, focused, snapshot.maximized && secondary != null,
            snapshot.axis, snapshot.sideBySide, snapshot.stacked)
    }

    fun setKeepAlive(enabled: Boolean) {
        keepAliveFlow.value = enabled
        preferences.edit().putBoolean("keepAlive", enabled).apply()
    }

    /** Ends every shell and SSH session. The next window starts fresh through [start]. */
    fun exitAll() {
        saveActiveLayout()
        val sessions = (runningProjects.values + workspace.value).flatMap { it.tabs }
        runningProjects.clear()
        activeProjectFlow.value = null
        workspace.value = WorkspaceState(emptyList())
        sessions.forEach { it.session.close() }
        // Exiting is a deliberate fresh start, so nothing reopens next time.
        sessionStore.clear()
        started = false
        exitFlow.tryEmit(Unit)
    }
}

private fun directoryBytes(path: String) = (path + '\u0000').encodeToByteArray()
