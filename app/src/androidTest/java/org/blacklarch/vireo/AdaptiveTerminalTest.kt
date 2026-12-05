// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.unit.dp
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

            val connection = onMain { checkNotNull(pane("Shell 1")).onCreateInputConnection(EditorInfo()) }
            onMain { connection.commitText("export VIREO_KEYS=", 1) }
            val repeatedInput = "aabbcc".repeat(8)
            repeatedInput.forEach { char ->
                onMain { connection.commitText(char.toString(), 1) }
                SystemClock.sleep(11)
            }
            onMain { connection.commitText("\n", 1) }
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
    fun separatingHingeReservesSpaceForBothPanes() {
        val layout = TerminalLayout.measure(1060.dp, 700.dp, false, HingeGap(512.dp, 548.dp))
        assertEquals(64.dp, layout.railWidth)
        assertEquals(448.dp, layout.leftOfHinge)
        assertEquals(512.dp, layout.rightOfHinge)
        assertEquals(36.dp, layout.hinge?.width)
        assertTrue(layout.canSplit)
        assertTrue(TerminalLayout.measure(800.dp, 700.dp, false, null).canSplit)
        assertFalse(TerminalLayout.measure(680.dp, 700.dp, false, null).canSplit)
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
            assertTrue(hasControl("Terminal"))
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
        instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun finish() {
        onMain { activity()?.finish() }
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
            terminal.onCreateInputConnection(EditorInfo()).commitText("$command\n", 1)
        }
    }

    private fun hasControl(label: String) = matchingNode(instrumentation.uiAutomation.rootInActiveWindow, label) != null

    private fun click(label: String) = await("Could not click $label") {
        var node = matchingNode(instrumentation.uiAutomation.rootInActiveWindow, label)
        while (node != null && !node.isClickable) node = node.parent
        node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun matchingNode(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.contentDescription?.toString() == label || node.text?.toString() == label) return node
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
