// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.util.TypedValue
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.window.layout.FoldingFeature
import androidx.window.testing.layout.FoldingFeature as testFoldingFeature
import androidx.window.testing.layout.TestWindowLayoutInfo
import androidx.window.testing.layout.WindowLayoutInfoPublisherRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

class AdaptiveTerminalTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule val folds = WindowLayoutInfoPublisherRule()

    @Test
    fun phoneSessionPickerSwitchesBetweenLiveShells() {
        launch()
        try {
            waitForShell("Shell 1")
            enter("Shell 1", "export VIREO_PROBE=FIRST; printf '\\n%s%s:%s\\n' PROM PT \"\$VIREO_PROBE\"")
            waitForText("Shell 1", "PROMPT:FIRST")
            click("New session")
            waitForShell("Shell 2")
            enter("Shell 2", "printf '\\n%s%s:<%s>\\n' PRO BE \"\$VIREO_PROBE\"")
            waitForText("Shell 2", "PROBE:<>")
            click("Choose session")
            click("Select Shell 1")
            waitForShell("Shell 1")
            enter("Shell 1", "printf '\\n%s%s:%s\\n' RE SUMED \"\$VIREO_PROBE\"")
            waitForText("Shell 1", "RESUMED:FIRST")

            val input = onMain { checkNotNull(pane("Shell 1")).onInput }
            onMain { input(TerminalInput.Text("export VIREO_KEYS=")) }
            val repeatedInput = "aabbcc".repeat(8)
            repeatedInput.forEach { char ->
                onMain { input(TerminalInput.Text(char.toString())) }
                SystemClock.sleep(11)
            }
            onMain { input(TerminalInput.Key(KeyEvent.KEYCODE_ENTER)) }
            enter("Shell 1",
                "if [ \"\$VIREO_KEYS\" = '$repeatedInput' ]; then printf '\\n%s%s\\n' KEY S_OK; fi")
            waitForText("Shell 1", "KEYS_OK")

            click("Choose session")
            click("Close Shell 2")
            click("Done")
            waitForShell("Shell 1")
            assertEquals(1, onMain { panes().size })
        } finally {
            finish()
        }
    }

    @Test
    fun darkKeyboardTypesCommandsInterruptsAndSwitchesToSystemKeyboard() {
        launch()
        try {
            waitForShell("Shell 1")
            click("Terminal options")
            click("Use Vireo keyboard")
            // Capture the positions once. Android's accessibility snapshot swaps individual key
            // labels on different frames while a physical key keeps the same position.
            val labels = listOf("a", "e", "c", "h", "o", "v", "i", "r", "w").map { "Type $it" } +
                listOf("Space", "Shift", "Symbols", "Enter", "Control", "Use system keyboard")
            val keys = labels.associateWith(::keyBounds)
            listOf("Type e", "Type c", "Type h", "Type o", "Space", "Shift", "Type v",
                "Type i", "Type r", "Type e", "Type o", "Symbols", "Type r", "Type w", "Enter")
                .forEach { quickTap(keys.getValue(it)) }
            await("The in-app keyboard never printed the command result") {
                onMain {
                    val frame = pane("Shell 1")?.frame ?: return@onMain false
                    frame.cells.chunked(frame.columns).any { line ->
                        line.joinToString("") { it.text.ifEmpty { " " } }.trimEnd() == "Vireo42"
                    }
                }
            }

            enter("Shell 1", "sleep 30")
            waitForText("Shell 1", "sleep 30")
            SystemClock.sleep(100)
            listOf("Control", "Symbols", "Type c").forEach { tap(keys.getValue(it)) }
            enter("Shell 1", "printf '\\n%s%s\\n' INTER RUPTED")
            waitForText("Shell 1", "INTERRUPTED")

            enter("Shell 1", "printf '%s%s\\n' TYPE _NOW; read VIREO_BURST")
            waitForText("Shell 1", "TYPE_NOW")
            val burst = "a".repeat(40)
            repeat(burst.length) { quickTap(keys.getValue("Type a")) }
            quickTap(keys.getValue("Enter"))
            enter("Shell 1", "if [ \"\$VIREO_BURST\" = '$burst' ]; then printf '%s%s\\n' BURST _OK; fi")
            waitForText("Shell 1", "BURST_OK")

            tap(keys.getValue("Use system keyboard"))
            await("Android's keyboard did not replace Vireo's keyboard") {
                onMain {
                    activity()?.window?.decorView?.let { view ->
                        ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime())
                    } == true
                } && !hasControl("Hide keyboard")
            }
            click("Terminal options")
            click("Use Vireo keyboard")
            await("The dark keyboard did not return") { hasControl("Hide keyboard") }
        } finally {
            finish()
        }
    }

    @Test
    fun vireoKeyboardStaysSelectedWhenTheWindowRestoresFocus() {
        val verifyFold = InstrumentationRegistry.getArguments().getString("verifyFoldPosture") == "true"

        fun changePosture(state: Int) {
            shell("cmd device_state state $state")
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
        }

        fun systemKeyboardVisible(): Boolean = onMain {
            activity()?.window?.decorView?.let {
                ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime())
            } == true
        }

        fun verifyVireoKeyboard() {
            await("The Vireo keyboard lost the terminal after the window changed") {
                hasControl("Hide keyboard") && !systemKeyboardVisible() && onMain {
                    pane("Shell 1")?.let { view ->
                        view.hasWindowFocus() && !view.onCheckIsTextEditor() &&
                            view.onCreateInputConnection(EditorInfo()) == null
                    } == true
                }
            }
        }

        try {
            if (verifyFold) changePosture(2)
            launch()
            waitForShell("Shell 1")
            click("Terminal options")
            click("Use system keyboard")
            await("Android's keyboard did not open before the switch") { systemKeyboardVisible() }
            click("Terminal options")
            click("Use Vireo keyboard")
            verifyVireoKeyboard()

            if (verifyFold) {
                changePosture(0)
                await("The foldable did not switch to the cover screen") {
                    onMain { activity()?.resources?.configuration?.screenWidthDp?.let { it < 600 } == true }
                }
            } else {
                val previousActivity = onMain { checkNotNull(activity()).also { it.recreate() } }
                await("The terminal window did not recreate") {
                    onMain { activity()?.let { it !== previousActivity } == true }
                }
            }
            verifyVireoKeyboard()

            val keys = listOf("e", "c", "h", "o", "f", "l", "d").map { "Type $it" } + listOf("Space", "Enter")
            val bounds = keys.associateWith(::keyBounds)
            listOf("Type e", "Type c", "Type h", "Type o", "Space", "Type f", "Type o", "Type l", "Type d", "Enter")
                .forEach { quickTap(bounds.getValue(it)) }
            await("The Vireo keyboard did not type into the restored shell") {
                onMain {
                    val frame = pane("Shell 1")?.frame ?: return@onMain false
                    frame.cells.chunked(frame.columns).any { line ->
                        line.joinToString("") { it.text.ifEmpty { " " } }.trimEnd() == "fold"
                    }
                }
            }

            click("Use system keyboard")
            await("Android's keyboard could not be selected in the restored window") { systemKeyboardVisible() }
            click("Terminal options")
            click("Use Vireo keyboard")
            verifyVireoKeyboard()
            if (verifyFold) {
                changePosture(2)
                await("The foldable did not return to the inner screen") {
                    onMain { activity()?.resources?.configuration?.screenWidthDp?.let { it >= 600 } == true }
                }
                verifyVireoKeyboard()
            }
        } finally {
            finish()
            if (verifyFold) shell("cmd device_state state reset")
        }
    }

    @Test
    fun selectsTerminalOutputAndPastesIntoTheFocusedShell() {
        // Bash turns on bracketed paste, so Vireo pastes into it without asking. Android's shell
        // does not, which is the case that needs the newline confirmation tested here.
        val keyboard = instrumentation.targetContext.getSharedPreferences("keyboard", 0)
        val shell = keyboard.getString("shell", null)
        keyboard.edit().putString("shell", ShellKind.Android.name).commit()
        launch()
        try {
            waitForShell("Shell 1")
            val clipboard = instrumentation.targetContext.getSystemService(ClipboardManager::class.java)
            enter("Shell 1", "printf '\\033[2J\\033[H%s %s\\n%s %s\\n' ALPHA BETA GAMMA DELTA")
            await("The selection fixture did not render at the top of the terminal") {
                onMain { pane("Shell 1")?.frame?.text()?.startsWith("ALPHA BETA") == true }
            }

            val (first, startHandle, endDrag) = onMain {
                val terminal = checkNotNull(pane("Shell 1"))
                val metrics = terminal.resources.displayMetrics
                val font = terminal.context.getSharedPreferences("keyboard", 0)
                    .getInt("fontSize", DefaultTerminalFontSize).coerceIn(TerminalFontSizes)
                val paint = Paint().apply {
                    typeface = Typeface.MONOSPACE
                    textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, font.toFloat(), metrics)
                }
                val cellWidth = ceil(paint.measureText("M"))
                val cellHeight = ceil(paint.fontSpacing)
                val bounds = IntArray(2)
                terminal.getLocationOnScreen(bounds)
                val x = bounds[0] + terminal.paddingLeft
                val y = bounds[1] + terminal.paddingTop
                val radius = 6f * metrics.density
                fun point(dx: Float, dy: Float) = (x + dx).roundToInt() to (y + dy).roundToInt()
                Triple(point(cellWidth * 2, cellHeight / 2), point(5 * cellWidth + radius, cellHeight + radius / 2),
                    point(11 * cellWidth + radius, 2 * cellHeight + radius / 2))
            }
            fun hold() {
                shell("input swipe ${first.first} ${first.second} ${first.first} ${first.second} 850")
                await("Long press did not make Copy available") {
                    onMain {
                        pane("Shell 1")?.createAccessibilityNodeInfo()?.actionList
                            ?.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_COPY) == true
                    }
                }
            }
            hold()
            shell("input swipe ${startHandle.first} ${startHandle.second} ${endDrag.first} ${endDrag.second} 450")
            assertTrue(onMain {
                checkNotNull(pane("Shell 1")).performAccessibilityAction(AccessibilityNodeInfo.ACTION_COPY, null)
            })
            await("Dragging the end handle did not copy two lines") {
                onMain { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == "ALPHA BETA\nGAMMA DELTA" }
            }

            hold()
            hardwareKey(KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
            await("Ctrl+Shift+C did not copy the selected word") {
                onMain { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == "ALPHA" }
            }

            click("New session")
            waitForShell("Shell 2")
            onMain { clipboard.setPrimaryClip(ClipData.newPlainText("Vireo test", "printf '\\n%s%s\\n' MENU _PASTE")) }
            click("Terminal options")
            click("Paste")
            hardwareKey(KeyEvent.KEYCODE_ENTER)
            waitForText("Shell 2", "MENU_PASTE")

            onMain { clipboard.setPrimaryClip(ClipData.newPlainText("Vireo test", "printf '\\n%s%s\\n' KEY _PASTE")) }
            hardwareKey(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
            hardwareKey(KeyEvent.KEYCODE_ENTER)
            waitForText("Shell 2", "KEY_PASTE")

            onMain { clipboard.setPrimaryClip(ClipData.newPlainText("Vireo test", "printf '\\n%s%s\\n' SAFE _PASTE\n")) }
            hardwareKey(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
            await("A shell paste with a newline did not ask for confirmation") { hasControl("Paste into Shell 2?") }
            assertFalse(onMain { pane("Shell 2")?.frame?.text()?.contains("SAFE_PASTE") == true })
            click("Cancel")
            waitForShell("Shell 2")
            hardwareKey(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON)
            await("The paste confirmation did not return") { hasControl("Paste into Shell 2?") }
            click("Paste")
            waitForText("Shell 2", "SAFE_PASTE")

            enter("Shell 2", "sleep 30")
            waitForText("Shell 2", "sleep 30")
            hardwareKey(KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON)
            enter("Shell 2", "printf '\\n%s%s\\n' INTERRUPT _OK")
            waitForText("Shell 2", "INTERRUPT_OK")
            click("Choose session")
            click("Select Shell 1")
            waitForText("Shell 1", "ALPHA BETA")
            assertFalse(onMain { checkNotNull(pane("Shell 1")?.frame).text().contains("MENU_PASTE") })
        } finally {
            finish()
            keyboard.edit().putString("shell", shell).commit()
        }
    }

    private fun hardwareKey(code: Int, modifiers: Int = 0) {
        await("The focused shell did not accept a physical key event") {
            onMain {
                val terminal = panes().firstOrNull { it.selectedPane && it.active && it.hasWindowFocus() }
                if (terminal == null || !terminal.requestFocus()) return@onMain false
                val time = SystemClock.uptimeMillis()
                terminal.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0, modifiers))
            }
        }
    }

    @Test
    fun workspacesRestoreNamedTabsAndSplitLayoutsInTheirStartingFolder() {
        val context = instrumentation.targetContext
        val preferences = context.getSharedPreferences("projects", 0)
        val initial = preferences.getString("items", null)
        val tag = SystemClock.uptimeMillis().toString()
        val projectName = "Project $tag"
        val folderName = "workspace-test-$tag"
        val wide = InstrumentationRegistry.getArguments().getString("verifyAdaptiveResize") == "true" &&
            (Build.PRODUCT.contains("sdk") || Build.HARDWARE.startsWith("ranchu"))
        val size = shell("wm size").lineSequence().firstOrNull { it.startsWith("Override size: ") }
            ?.substringAfter(": ")
        val density = shell("wm density").lineSequence().firstOrNull { it.startsWith("Override density: ") }
            ?.substringAfter(": ")
        try {
            launch()
            waitForShell("Shell 1")
            openWorkspaces()
            click("New workspace")
            setField(0, projectName)
            hideFormKeyboard()
            setField(1, "~/$folderName")
            hideFormKeyboard()
            val createFolder = "Create folder inside Vireo home if needed"
            click(createFolder)
            await("The new folder checkbox could not be set") {
                clickableControl(createFolder)?.isChecked == true
            }
            click("Create")
            await("The workspace form did not close") { !hasControl("Starting folder") }
            waitForShell("Shell 1")

            fun verifyFolder(title: String) {
                enter(title, "printf '\\n%s%s:%s:%s\\n' PRO J \"\$(basename \"\$PWD\")\" \"\$(basename \"\$HOME\")\"")
                waitForText(title, "PROJ:$folderName:files")
            }
            verifyFolder("Shell 1")
            enter("Shell 1", "export VIREO_WORKSPACE=kept")

            openWorkspaces()
            click("Open scratch terminal")
            waitForShell("Shell 1")
            enter("Shell 1", "printf '\\n%s%s:%s\\n' SCR ATCH \"\$(basename \"\$PWD\")\"")
            waitForText("Shell 1", "SCRATCH:files")

            openWorkspaces()
            click(projectName)
            waitForShell("Shell 1")
            enter("Shell 1", "printf '\\n%s%s:%s\\n' ST ILL \"\$VIREO_WORKSPACE\"")
            waitForText("Shell 1", "STILL:kept")
            click("New session")
            waitForShell("Shell 2")
            verifyFolder("Shell 2")
            click("Terminal options")
            click("Manage sessions")
            click("Rename Shell 2")
            setField(0, "Build")
            click("Save")
            click("Done")
            waitForShell("Build")

            var divider = 0
            var active = "Build"
            if (wide) {
                shell("wm density 240")
                shell("wm size 1800x1300")
                await("The tablet width did not expose Split pane") { hasControl("Split pane") }
                click("Split pane")
                // The restored project also retains its unfocused Build tab.
                active = "Shell 2"
                waitForShell(active)
                click("Terminal options")
                click("Stack panes")
                await("Workspace panes were not stacked") {
                    onMain {
                        val upper = pane("Build")?.windowBounds()
                        val lower = pane(active)?.windowBounds()
                        upper != null && lower != null && upper.bottom < lower.top
                    }
                }
                val original = onMain { checkNotNull(pane("Build")).height }
                dragDivider(dx = 0, dy = 115)
                await("The saved divider was not moved") { onMain { (pane("Build")?.height ?: 0) > original + 40 } }
                divider = onMain { checkNotNull(pane("Build")).height }
            }

            finish()
            launch()
            waitForShell("Shell 1")
            openWorkspaces()
            click(projectName)
            waitForShell(active)
            verifyFolder(active)
            if (wide) {
                await("The stacked split and divider did not survive relaunch") {
                    onMain {
                        val upper = pane("Build")?.windowBounds()
                        val lower = pane(active)?.windowBounds()
                        upper != null && lower != null && upper.bottom < lower.top && abs(upper.height() - divider) <= 2
                    }
                }
            }
            click("Terminal options")
            click("Manage sessions")
            await("The restored tab names were missing") {
                hasControl("Select Build") && hasControl("Select Shell 1")
            }
        } finally {
            finish()
            if (wide) {
                shell("wm size ${size ?: "reset"}")
                shell("wm density ${density ?: "reset"}")
            }
            val restore = preferences.edit()
            if (initial == null) restore.remove("items") else restore.putString("items", initial)
            restore.commit()
            context.filesDir.resolve(folderName).deleteRecursively()
        }
    }

    private fun openWorkspaces() {
        if (hasControl("Open navigation")) click("Open navigation")
        click("Workspaces")
        await("Workspaces did not open") { hasControl("Search workspaces") }
    }

    private fun hideFormKeyboard() {
        fun showing() = shell("dumpsys input_method").contains("mInputShown=true")
        if (showing()) {
            shell("input keyevent KEYCODE_BACK")
            await("The form keyboard did not close") { !showing() }
        }
    }

    private fun setField(index: Int, text: String) {
        fun fields(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
            if (node == null) return emptyList()
            if (node.isEditable) return listOf(node)
            return (0 until node.childCount).flatMap { fields(node.getChild(it)) }
        }
        fun field() = fields(instrumentation.uiAutomation.rootInActiveWindow).getOrNull(index)
        val bounds = Rect()
        await("Could not locate field $index") {
            val node = field()
            if (node == null && index > 0) hideFormKeyboard()
            node?.getBoundsInScreen(bounds)
            node?.isVisibleToUser == true && !bounds.isEmpty
        }
        tap(bounds)
        await("Could not fill field $index with $text") {
            field()
                ?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }) == true
        }
        await({ "Field $index did not show $text. Current value: ${field()?.text}" }) {
            field()?.text?.toString() == text
        }
    }

    @Test
    fun filesBrowseWorkspaceAndRestoreFolderTerminals() {
        val context = instrumentation.targetContext
        val preferences = context.getSharedPreferences("projects", 0)
        val initial = preferences.getString("items", null)
        val tag = SystemClock.uptimeMillis()
        val base = context.filesDir.resolve("files-test-$tag")
        val root = base.resolve("project-root")
        val link = root.resolve("outside-link")
        val name = "Files test $tag"
        try {
            assertTrue(root.resolve("src/feature-level").mkdirs())
            assertTrue(root.resolve("docs").mkdir())
            assertTrue(root.resolve(".cache").mkdir())
            root.resolve("README.md").writeText("Vireo's file-list fixture.")
            val outside = base.resolve("outside")
            assertTrue(outside.mkdir())
            Os.symlink(outside.path, link.path)
            val store = ProjectStore(context)
            store.write(store.read() + SavedProject("files-$tag", name, root.canonicalPath))

            launch()
            waitForShell("Shell 1")
            openWorkspaces()
            click(name)
            waitForShell("Shell 1")
            openFiles()
            await("The active project's files were not listed") { hasControl("README.md") && hasControl("src") }
            assertFalse(hasControl(".cache"))
            click("File options")
            click("Show hidden files")
            await("The hidden folder was not shown") { hasControl(".cache") }
            click("outside-link")
            await("The file browser followed an out-of-workspace link") {
                hasControl("This folder is outside the workspace.")
            }
            click("Back")
            await("Back did not return to the project root") { hasControl("README.md") }

            click("src")
            click("feature-level")
            await("The nested directory did not open") { hasControl("This folder is empty") }
            tap("Open terminal here")
            waitForShell("Shell 2")
            verifyShellFolder("Shell 2", "feature-level")

            openFiles()
            await("The project root did not reopen") { hasControl("Options for docs") }
            click("Options for docs")
            click("Open terminal in docs")
            waitForShell("Shell 3")
            verifyShellFolder("Shell 3", "docs")

            finish()
            launch()
            waitForShell("Shell 1")
            openWorkspaces()
            click(name)
            waitForShell("Shell 3")
            verifyShellFolder("Shell 3", "docs")
            click("Terminal options")
            click("Manage sessions")
            click("Select Shell 2")
            waitForShell("Shell 2")
            verifyShellFolder("Shell 2", "feature-level")
            click("New session")
            waitForShell("Shell 4")
            verifyShellFolder("Shell 4", "project-root")
        } finally {
            finish()
            val restore = preferences.edit()
            if (initial == null) restore.remove("items") else restore.putString("items", initial)
            restore.commit()
            link.delete()
            base.deleteRecursively()
        }
    }

    private fun openFiles() {
        if (hasControl("Open navigation")) click("Open navigation")
        click("Files")
        await("Files did not open") { hasControl("File options") }
    }

    private fun verifyShellFolder(title: String, directory: String) {
        enter(title, "printf '\\n%s%s:%s:%s\\n' FILE S \"\$(basename \"\$PWD\")\" \"\$(basename \"\$HOME\")\"")
        waitForText(title, "FILES:$directory:files")
    }

    @Test
    fun sshConnectionsVerifyHostAndOpenLiveShellTabs() {
        val arguments = InstrumentationRegistry.getArguments()
        val port = arguments.getString("sshFixturePort")?.toIntOrNull()
        val password = arguments.getString("sshFixturePassword")
        assumeTrue("Run the loopback SSH fixture to enable this test", port != null && !password.isNullOrEmpty())
        val context = instrumentation.targetContext
        val preferences = context.getSharedPreferences("ssh_hosts", 0)
        val initial = preferences.getString("profiles", null)
        val store = SshStore(context)
        val host = "10.0.2.2"
        val profile = SshProfile("fixture-${SystemClock.uptimeMillis()}", "Vireo fixture", host,
            checkNotNull(port), "vireo-fixture")
        val mismatched = profile.copy(id = "${profile.id}-wrong", name = "Changed fixture", fingerprint = "SHA256:incorrect")
        val resize = arguments.getString("verifyAdaptiveResize") == "true"
        val originalSize = shell("wm size").lineSequence().firstOrNull { it.startsWith("Override size: ") }
            ?.substringAfter(": ")
        try {
            store.write(store.read() + listOf(profile, mismatched))
            launch()
            waitForShell("Shell 1")
            openSshProfile(profile.name, checkNotNull(password))
            await("The first connection did not ask to verify the SSH host") { hasControl("Verify SSH host") }
            assertFalse(onMain { pane(profile.name)?.active == true })
            click("Trust and connect")
            await({
                val output = onMain { pane(profile.name)?.frame?.text()?.trim().orEmpty() }
                "The SSH prompt did not appear. Screen: $output. Controls: ${visibleTexts()}"
            }) {
                onMain { pane(profile.name)?.let { it.active && it.frame?.text()?.trimEnd()?.endsWith('$') == true } == true }
            }
            enter(profile.name, "printf '\\n%s%s:%s\\n' SSH _LIVE \"\$TERM\"")
            waitForText(profile.name, "SSH_LIVE:xterm-256color")

            if (resize) {
                val before = onMain { checkNotNull(pane(profile.name)?.frame).columns }
                shell("wm size 820x1340")
                await("The SSH terminal grid did not resize") {
                    onMain { pane(profile.name)?.frame?.columns?.let { it != before } == true }
                }
            }
            enter(profile.name, "stty size")
            await("The remote PTY did not receive the viewport dimensions") {
                onMain {
                    val frame = pane(profile.name)?.frame ?: return@onMain false
                    frame.cells.chunked(frame.columns).any { row ->
                        row.joinToString("") { it.text.ifEmpty { " " } }.trim() == "${frame.rows} ${frame.columns}"
                    }
                }
            }
            assertTrue(store.read().first { it.id == profile.id }.fingerprint?.startsWith("SHA256:") == true)
            assertFalse(preferences.getString("profiles", "").orEmpty().contains(password))

            finish()
            launch()
            waitForShell("Shell 1")
            openSshProfile(profile.name, password)
            waitForShell(profile.name)
            assertFalse(hasControl("Verify SSH host"))
            enter(profile.name, "exit")
            await("Closing the remote shell did not end the tab") { hasControl("Shell ended") }
            openSshProfile(mismatched.name, password)
            await("A changed key was accepted or not reported") {
                hasControl("The SSH host key changed. Check the server fingerprint before reconnecting.")
            }
            assertFalse(onMain { pane(mismatched.name)?.active == true })
        } finally {
            finish()
            if (resize) shell("wm size ${originalSize ?: "reset"}")
            val restore = preferences.edit()
            if (initial == null) restore.remove("profiles") else restore.putString("profiles", initial)
            restore.commit()
        }
    }

    @Test
    fun privateKeyAuthenticatesAndRestoredSshTabReconnectsInPlace() {
        val arguments = InstrumentationRegistry.getArguments()
        val port = arguments.getString("sshFixturePort")?.toIntOrNull()
        val keyPath = arguments.getString("sshFixtureKeyPath")
        val password = arguments.getString("sshFixturePassword")
        assumeTrue("Enable the fixture public key to run this test", port != null && keyPath != null && password != null)
        val context = instrumentation.targetContext
        val preferences = context.getSharedPreferences("ssh_hosts", 0)
        val initial = preferences.getString("profiles", null)
        val store = SshStore(context)
        val snapshotStore = SessionStore(context)
        val workspace = context.vireo.workspace
        val profile = SshProfile("key-fixture", "Key fixture", "10.0.2.2", checkNotNull(port), "vireo-fixture")
        try {
            store.write(store.read() + profile)
            launch()
            waitForShell("Shell 1")
            val path = checkNotNull(keyPath)
            require(path.matches(Regex("/[A-Za-z0-9/._-]+")))
            val keyText = shell("cat $path")
            assertTrue("The fixture private key was not readable", keyText.startsWith("-----BEGIN "))
            val privateKey = keyText.encodeToByteArray()
            val passphrase = arguments.getString("sshFixtureKeyPassphrase")?.encodeToByteArray()
            onMain {
                workspace.setRestoreTabs(true)
                assertTrue(workspace.connectSsh(profile.id, SshCredential.PrivateKey(privateKey, passphrase)))
            }
            await({ "Key authentication did not verify the host. Controls: ${visibleTexts()}" }) {
                hasControl("Verify SSH host")
            }
            click("Trust and connect")
            waitForShell(profile.name)
            enter(profile.name, "printf '\\n%s%s\\n' KEY _LIVE")
            waitForText(profile.name, "KEY_LIVE")
            assertTrue(privateKey.all { it == 0.toByte() })
            assertTrue(passphrase?.all { it == 0.toByte() } ?: true)

            onMain { workspace.persistSession() }
            val saved = checkNotNull(snapshotStore.read())
            assertEquals(profile.id, saved.tabs.last().sshProfileId)
            finish()
            snapshotStore.write(saved)
            launch()
            await("The restored SSH tab did not offer a reconnect") { hasControl("Reconnect SSH") }
            assertFalse(onMain { pane(profile.name)?.active == true })
            click("Reconnect SSH")
            await("The restored tab did not ask for credentials") { hasControl("Connect to ${profile.name}") }
            enterSshPassword(checkNotNull(password))
            waitForShell(profile.name)
            assertEquals(2, onMain { workspace.state.value.tabs.size })
            assertFalse(hasControl("Verify SSH host"))
        } finally {
            finish()
            val restore = preferences.edit()
            if (initial == null) restore.remove("profiles") else restore.putString("profiles", initial)
            restore.commit()
        }
    }

    private fun openSshProfile(name: String, password: String) {
        if (hasControl("Open navigation")) click("Open navigation")
        click("Connections")
        await("Connections did not list the test host") { hasControl("Edit $name") }
        click(name)
        await("The SSH password prompt did not open") { hasControl("Connect to $name") }
        enterSshPassword(password)
    }

    private fun enterSshPassword(password: String) {
        tap("SSH password")
        val replacement = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, password)
        }
        await("Could not fill the SSH password field") {
            matchingNode(instrumentation.uiAutomation.rootInActiveWindow, "android.widget.EditText")
                ?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, replacement) == true
        }
        hideFormKeyboard()
        click("Connect")
    }

    @Test
    fun settingsResizeTheLiveShellAndPersistKeyboardChoices() {
        val preferences = instrumentation.targetContext.getSharedPreferences("keyboard", 0)
        val initial = preferences.all
        preferences.edit().putInt("fontSize", 14).putBoolean("system", false)
            .putBoolean("Escape", true).commit()
        try {
            launch()
            waitForShell("Shell 1")
            val originalColumns = onMain { checkNotNull(pane("Shell 1")?.frame).columns }
            enter("Shell 1", "export VIREO_SETTINGS=kept")
            click("Open navigation")
            click("Settings")
            await("The Settings screen did not open") { hasControl("Search settings") }
            click("Terminal")
            await("Terminal settings did not open") { hasControl("Font size") && hasControl("14 sp") }
            val slider = keyBounds("android.widget.SeekBar")
            val target = slider.centerX() + slider.width() / 4
            tap(Rect(target - 2, slider.top, target + 2, slider.bottom))
            await("The selected size was not reflected in the preview") {
                (21..23).any { hasControl("$it sp") }
            }
            click("Back")
            click("Keyboard")
            click("Android system keyboard")
            click("Shortcut keys")
            click("Escape")
            click("Back")
            click("Back")
            click("Back")
            waitForShell("Shell 1")
            await("Larger text did not reduce the column count") {
                onMain { (pane("Shell 1")?.frame?.columns ?: Int.MAX_VALUE) < originalColumns }
            }
            val columns = onMain { checkNotNull(pane("Shell 1")?.frame).columns }
            enter("Shell 1", "printf '\\n%s%s:\\n' LIVE \"\$VIREO_SETTINGS\"; stty size")
            waitForText("Shell 1", "LIVEkept:")
            await("The shell PTY did not receive the new grid size") {
                onMain {
                    val frame = checkNotNull(pane("Shell 1")?.frame)
                    frame.cells.chunked(frame.columns).any { row ->
                        row.joinToString("") { it.text.ifEmpty { " " } }.trim() == "${frame.rows} ${frame.columns}"
                    }
                }
            }

            finish()
            launch()
            waitForShell("Shell 1")
            assertEquals(columns, onMain { checkNotNull(pane("Shell 1")?.frame).columns })
            tap("Terminal screen, Shell 1")
            await("The selected default did not open the Android keyboard after relaunch") {
                onMain {
                    activity()?.window?.decorView?.let { view ->
                        ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime())
                    } == true
                } && !hasControl("Hide keyboard")
            }
            assertTrue(hasControl("Tab"))
            assertFalse(hasControl("Escape"))
            click("Terminal options")
            click("Use Vireo keyboard")
            await("Vireo's keyboard did not return") { hasControl("Hide keyboard") }
            assertFalse(hasControl("Escape"))
        } finally {
            finish()
            val restore = preferences.edit()
            listOf("Escape", "system").forEach { key ->
                val value = initial[key] as? Boolean
                if (value == null) restore.remove(key) else restore.putBoolean(key, value)
            }
            val size = initial["fontSize"] as? Int
            if (size == null) restore.remove("fontSize") else restore.putInt("fontSize", size)
            restore.commit()
        }
    }

    @Test
    fun blackThemesUpdateTheLiveTerminalAndPersist() {
        val appearance = instrumentation.targetContext.vireo.appearance
        val originalMode = appearance.mode.value
        val originalScheme = appearance.scheme.value
        val originalDynamic = appearance.dynamic.value

        fun selectTheme(label: String) {
            if (hasControl("Open navigation")) click("Open navigation")
            click("Settings")
            click("Appearance")
            click(label)
            click("Back")
            await("Appearance did not return to Settings") { hasControl("Search settings") }
            click("Back")
        }

        fun checkBackground(color: Int) = await("The terminal did not use the selected theme") {
            onMain { pane("Shell 1")?.let { it.clipToOutline && it.frame?.background == color } == true }
        }

        try {
            onMain {
                appearance.setMode(ThemeMode.Dark)
                appearance.setScheme(TerminalScheme.MatchApp)
                appearance.setDynamic(true)
            }
            launch()
            waitForShell("Shell 1")
            enter("Shell 1", "export VIREO_THEME=live")
            selectTheme("OLED")
            checkBackground(0xFF09080C.toInt())
            enter("Shell 1", "printf '%s%s:%s\\n' THE ME \"\$VIREO_THEME\"")
            waitForText("Shell 1", "THEME:live")

            selectTheme("AMOLED")
            checkBackground(android.graphics.Color.BLACK)
            assertEquals(ThemeMode.Amoled, Appearance(instrumentation.targetContext).mode.value)
            assertTrue(appearance.dynamic.value)
        } finally {
            finish()
            onMain {
                appearance.setMode(originalMode)
                appearance.setScheme(originalScheme)
                appearance.setDynamic(originalDynamic)
            }
        }
    }

    @Test
    fun separatingHingeReservesSpaceForBothPanes() {
        val layout = TerminalLayout.measure(1060.dp, 700.dp, false, HingeGap(512.dp, 548.dp))
        assertEquals(64.dp, layout.railWidth)
        assertEquals(448.dp, layout.leftOfHinge)
        assertEquals(512.dp, layout.rightOfHinge)
        assertEquals(36.dp, layout.hinge?.width)
        assertTrue(layout.canSplit)
        assertTrue(TerminalLayout.measure(800.dp, 700.dp, false, null).canSplit)
        assertEquals(setOf(PaneAxis.Stacked), TerminalLayout.measure(680.dp, 700.dp, false, null).splitAxes)
        assertEquals(setOf(PaneAxis.Stacked), TerminalLayout.measure(
            1060.dp, 700.dp, false, null, horizontalFold = HingeGap(330.dp, 370.dp),
        ).splitAxes)
        assertFalse(TerminalLayout.measure(1060.dp, 290.dp, false, null).canSplit)
        assertFalse(TerminalLayout.measure(1060.dp, 700.dp, false, HingeGap(350.dp, 400.dp)).canSplit)
    }

    @Test
    fun wideScreenStartsSingleAndRestoresAnExplicitSplitAfterResize() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verifyAdaptiveResize") == "true")
        assumeTrue(Build.PRODUCT.contains("sdk") || Build.HARDWARE.startsWith("ranchu"))
        val sizeOverride = shell("wm size").lineSequence()
            .firstOrNull { it.startsWith("Override size: ") }?.substringAfter(": ")
        val densityOverride = shell("wm density").lineSequence()
            .firstOrNull { it.startsWith("Override density: ") }?.substringAfter(": ")
        try {
            shell("wm density 240")
            shell("wm size 1800x1300")
            launch()
            waitForShell("Shell 1")
            assertEquals(1, onMain { panes().size })
            await("The wide terminal rail did not appear") { hasControl("Terminal") && hasControl("Connections") }
            val tabletPaneWidth = onMain { panes().single().width }
            click("Settings")
            await("The tablet rail did not open Settings") { hasControl("Search settings") }
            assertTrue("The Settings card should fill the tablet content area",
                keyBounds("Keyboard", clickableAncestor = true).width() >= tabletPaneWidth * 0.95f)
            click("Back")
            waitForShell("Shell 1")
            val hinge = onMain {
                testFoldingFeature(
                    activity = checkNotNull(activity()),
                    state = FoldingFeature.State.FLAT,
                    orientation = FoldingFeature.Orientation.VERTICAL,
                    size = 42,
                )
            }
            folds.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(hinge)))
            await("The single pane crossed a separating hinge") {
                onMain {
                    panes().singleOrNull()?.let { !Rect.intersects(it.windowBounds(), hinge.bounds) } == true
                }
            }
            val foldPaneWidth = onMain { panes().single().width }
            click("Settings")
            await("The foldable rail did not open Settings") { hasControl("Search settings") }
            val foldCard = keyBounds("Keyboard", clickableAncestor = true)
            assertFalse("The Settings card should stay clear of the hinge", Rect.intersects(foldCard, hinge.bounds))
            assertTrue("The Settings card should fill the usable foldable panel", foldCard.width() >= foldPaneWidth * 0.95f)
            click("Back")
            waitForShell("Shell 1")
            click("Split pane")
            waitForShell("Shell 2")
            await("The split did not lay out both panes around the hinge") {
                onMain {
                    val left = pane("Shell 1")?.windowBounds()
                    val right = pane("Shell 2")?.windowBounds()
                    left != null && right != null && left.right <= hinge.bounds.left &&
                        right.left >= hinge.bounds.right
                }
            }

            click("Select Shell 1")
            enter("Shell 1", "export VIREO_PROBE=LEFT; printf '\\n%s%s:%s\\n' PA NE \"\$VIREO_PROBE\"")
            waitForText("Shell 1", "PANE:LEFT")
            click("Select Shell 2")
            enter("Shell 2", "export VIREO_PROBE=RIGHT; printf '\\n%s%s:%s\\n' PA NE \"\$VIREO_PROBE\"")
            waitForText("Shell 2", "PANE:RIGHT")

            folds.overrideWindowLayoutInfo(TestWindowLayoutInfo(emptyList()))
            await("The divider did not become movable away from the hinge") { hasControl("Resize split") }
            val widthBefore = onMain { checkNotNull(pane("Shell 1")).width }
            dragDivider(dx = 145, dy = 0)
            await("Dragging the divider did not widen the first pane") {
                onMain { (pane("Shell 1")?.width ?: 0) > widthBefore + 60 }
            }
            val resizedWidth = onMain { checkNotNull(pane("Shell 1")).width }

            click("Maximize pane")
            await("Maximize did not leave just the focused pane on screen") {
                onMain { panes().singleOrNull()?.contentDescription == "Terminal screen, Shell 2" }
            }
            enter("Shell 2", "printf '\\n%s%s:%s\\n' MA X \"\$VIREO_PROBE\"")
            waitForText("Shell 2", "MAX:RIGHT")
            click("Restore split")
            await("Restore did not keep the dragged split size") {
                onMain { abs((pane("Shell 1")?.width ?: 0) - resizedWidth) <= 2 && panes().size == 2 }
            }

            click("Terminal options")
            click("Stack panes")
            await("The split did not stack the two shells") {
                onMain {
                    val first = pane("Shell 1")?.windowBounds()
                    val second = pane("Shell 2")?.windowBounds()
                    first != null && second != null && first.bottom < second.top
                }
            }
            val heightBefore = onMain { checkNotNull(pane("Shell 1")).height }
            dragDivider(dx = 0, dy = 100)
            await("Dragging the horizontal divider did not grow the top pane") {
                onMain { (pane("Shell 1")?.height ?: 0) > heightBefore + 40 }
            }

            val horizontalHinge = onMain {
                testFoldingFeature(
                    activity = checkNotNull(activity()),
                    state = FoldingFeature.State.HALF_OPENED,
                    orientation = FoldingFeature.Orientation.HORIZONTAL,
                    size = 42,
                )
            }
            folds.overrideWindowLayoutInfo(TestWindowLayoutInfo(listOf(horizontalHinge)))
            await("The panes did not use the horizontal hinge") {
                onMain {
                    val first = pane("Shell 1")?.windowBounds()
                    val second = pane("Shell 2")?.windowBounds()
                    first != null && second != null && first.bottom <= horizontalHinge.bounds.top &&
                        second.top >= horizontalHinge.bounds.bottom
                } && !hasControl("Resize split")
            }

            folds.overrideWindowLayoutInfo(TestWindowLayoutInfo(emptyList()))
            shell("wm size 850x1300")
            await("Compact window did not keep the focused pane") {
                onMain { panes().singleOrNull()?.contentDescription == "Terminal screen, Shell 2" }
            }
            enter("Shell 2", "printf '\\n%s%s:%s\\n' FO LD \"\$VIREO_PROBE\"")
            waitForText("Shell 2", "FOLD:RIGHT")

            shell("wm size 1800x1300")
            await("The selected split was not restored") { onMain { panes().size == 2 } }
            click("Select Shell 1")
            enter("Shell 1", "printf '\\n%s%s:%s\\n' RE STORE \"\$VIREO_PROBE\"")
            waitForText("Shell 1", "RESTORE:LEFT")
            click("Single pane")
            await("Single pane did not close the split") { onMain { panes().size == 1 } }
            click("Select Shell 2")
            enter("Shell 2", "printf '\\n%s%s:%s\\n' ST ILL \"\$VIREO_PROBE\"")
            waitForText("Shell 2", "STILL:RIGHT")
        } finally {
            finish()
            shell("wm size ${sizeOverride ?: "reset"}")
            shell("wm density ${densityOverride ?: "reset"}")
        }
    }

    private fun launch() {
        // Skip the first-launch welcome so it does not cover the terminal.
        instrumentation.targetContext.getSharedPreferences("onboarding", 0).edit().putBoolean("done", true).commit()
        instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun finish() {
        onMain { activity()?.exit() }
        await("The terminal activity did not finish") { onMain { activity() == null } }
    }

    private fun activity() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<MainActivity>().firstOrNull()

    private fun panes(): List<TerminalView> {
        fun collect(view: View): List<TerminalView> = when (view) {
            is TerminalView -> if (view.isShown) listOf(view) else emptyList()
            is ViewGroup -> (0 until view.childCount).flatMap { collect(view.getChildAt(it)) }
            else -> emptyList()
        }
        return activity()?.window?.decorView?.let(::collect).orEmpty()
    }

    private fun View.windowBounds(): Rect {
        val xy = IntArray(2)
        getLocationInWindow(xy)
        return Rect(xy[0], xy[1], xy[0] + width, xy[1] + height)
    }

    private fun pane(title: String) = panes().firstOrNull { it.contentDescription == "Terminal screen, $title" }

    private fun waitForShell(title: String) = await("$title never reached an interactive prompt") {
        onMain { pane(title)?.let { it.active && it.selectedPane && it.frame?.text()?.trimEnd()?.endsWith('$') == true } == true }
    }

    private fun waitForText(title: String, text: String) {
        var output = ""
        await({ "$title did not print $text. Screen: $output" }) {
            onMain {
                output = pane(title)?.frame?.text()?.trimEnd().orEmpty()
                output.contains(text)
            }
        }
    }

    private fun TerminalFrame.text() = cells.joinToString("") { it.text.ifEmpty { " " } }

    private fun enter(title: String, command: String) {
        await("$title was not focused") {
            onMain {
                pane(title)?.let { it.selectedPane && it.active && it.hasFocus() && it.hasWindowFocus() } == true
            }
        }
        onMain {
            val terminal = checkNotNull(pane(title))
            terminal.onInput(TerminalInput.Text("$command\r"))
        }
    }

    private fun dragDivider(dx: Int, dy: Int) {
        val bounds = Rect()
        await("Could not locate the pane divider") {
            val node = matchingNode(instrumentation.uiAutomation.rootInActiveWindow, "Resize split")
            node?.getBoundsInScreen(bounds)
            node != null && !bounds.isEmpty
        }
        val start = SystemClock.uptimeMillis()
        fun inject(action: Int, fraction: Float) {
            val event = MotionEvent.obtain(
                start, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX() + dx * fraction, bounds.exactCenterY() + dy * fraction, 0,
            )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        inject(MotionEvent.ACTION_DOWN, 0f)
        for (step in 1..10) {
            SystemClock.sleep(22)
            inject(MotionEvent.ACTION_MOVE, step / 10f)
        }
        inject(MotionEvent.ACTION_UP, 1f)
    }

    private fun tap(label: String) = tap(keyBounds(label))

    private fun tap(bounds: Rect) {
        shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
        SystemClock.sleep(200)
    }

    private fun quickTap(bounds: Rect) {
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                start, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0,
            )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
            SystemClock.sleep(12)
        }
    }

    private fun keyBounds(label: String, clickableAncestor: Boolean = false): Rect {
        val bounds = Rect()
        await({ "Could not locate $label. Current controls: ${visibleDescriptions()}" }) {
            var node = matchingNode(instrumentation.uiAutomation.rootInActiveWindow, label)
            if (clickableAncestor) while (node != null && !node.isClickable) node = node.parent
            node?.getBoundsInScreen(bounds)
            node?.isVisibleToUser == true && !bounds.isEmpty
        }
        return bounds
    }

    private fun visibleDescriptions(): List<String> {
        fun collect(node: AccessibilityNodeInfo?): List<String> {
            if (node == null) return emptyList()
            return listOfNotNull(node.contentDescription?.toString()) +
                (0 until node.childCount).flatMap { collect(node.getChild(it)) }
        }
        return collect(instrumentation.uiAutomation.rootInActiveWindow).take(48)
    }

    private fun visibleTexts(): List<String> {
        fun collect(node: AccessibilityNodeInfo?): List<String> {
            if (node == null) return emptyList()
            return listOfNotNull(node.text?.toString()) + (0 until node.childCount).flatMap { collect(node.getChild(it)) }
        }
        return collect(instrumentation.uiAutomation.rootInActiveWindow).take(48)
    }

    private fun hasControl(label: String) = matchingNode(instrumentation.uiAutomation.rootInActiveWindow, label) != null

    private fun clickableControl(label: String): AccessibilityNodeInfo? {
        var node = matchingNode(instrumentation.uiAutomation.rootInActiveWindow, label)
        while (node != null && !node.isClickable) node = node.parent
        return node
    }

    private fun click(label: String) = await("Could not click $label") {
        clickableControl(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun matchingNode(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.contentDescription?.toString() == label || node.text?.toString() == label ||
            node.className?.toString() == label
        ) return node
        repeat(node.childCount) { matchingNode(node.getChild(it), label)?.let { child -> return child } }
        return null
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command),
    ).bufferedReader().use { it.readText() }

    private fun <T> onMain(action: () -> T): T {
        val result = java.util.concurrent.FutureTask(java.util.concurrent.Callable(action))
        instrumentation.runOnMainSync(result)
        return result.get()
    }

    private fun await(message: String, ready: () -> Boolean) = await({ message }, ready)

    private fun await(message: () -> String, ready: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 12_000
        do {
            if (ready()) return
            SystemClock.sleep(40)
        } while (SystemClock.uptimeMillis() < until)
        fail(message())
    }
}
