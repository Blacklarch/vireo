// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

class TerminalSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun shellAndVtRoundTrip() = roundTrip(ShellKind.Android)

    /** The same checks in Bash, which Vireo ships through Loam. Skipped in builds without it. */
    @Test
    fun bashAndVtRoundTrip() {
        val shells = LocalShells(instrumentation.targetContext)
        org.junit.Assume.assumeTrue("This build does not include Bash", shells.bashAvailable)
        roundTrip(ShellKind.Bash)
    }

    private fun roundTrip(kind: ShellKind) {
        val home = (instrumentation.targetContext.filesDir.absolutePath + '\u0000').encodeToByteArray()
        writeShellRc(instrumentation.targetContext.filesDir)
        val command = LocalShells(instrumentation.targetContext).command(kind)
        val handle = NativeTerminal.open(80, 24, 8, 16, command, home)
        var closed = false
        try {
            awaitFrame(handle) { it.hasShellPrompt() }
            send(handle, "printf '\\n%s%s:%s:%s\\n' P T \"\$\$\" \"\$(id -u)\"\r")
            val processLine = Regex("PT:(\\d+):(\\d+)")
            val pidFrame = awaitFrame(handle) { processLine.containsMatchIn(it.text()) }
            val ids = processLine.find(pidFrame.text())!!.groupValues
            val pid = ids[1].toInt()
            assertEquals(Process.myUid(), ids[2].toInt())

            NativeTerminal.resize(handle, 64, 18, 9, 17)
            send(handle, "printf '\\n%s%s:' SI ZE; stty size\r")
            val sized = awaitFrame(handle) { it.text().contains("SIZE:18 64") }
            assertEquals(18, sized.rows)
            assertEquals(64, sized.columns)

            send(handle, "printf '\\033[2J\\033[H\\033[1;32mGREEN\\033[0m 界é\\n'\r")
            // The width-two glyph has a separate spacer cell on the VT grid.
            val colored = awaitFrame(handle) { it.text().contains("GREEN 界 é") }
            val green = colored.cells[colored.text().indexOf("GREEN")]
            assertTrue((green.foreground ushr 8 and 255) > (green.foreground ushr 16 and 255))
            assertEquals(1, green.flags and 1)
            assertEquals(2, colored.cells.first { it.text == "界" }.span)
            assertTrue(colored.cells.any { it.text == "é" })

            send(handle, "stty raw -echo; printf '\\033[1;1H\\033[6n'; reply=\$(dd bs=1 count=6 2>/dev/null); " +
                "stty sane; printf '\\n%s%s:%s\\n' RE PLY \"\$reply\" | od -An -tx1\r")
            // The cursor-position response begins with ESC '[' and ends in 'R'.
            awaitFrame(handle) { it.text().contains("52 45 50 4c 59 3a 1b 5b") }

            send(handle, "sleep 30\r")
            awaitFrame(handle) { it.text().contains("sleep 30") }
            SystemClock.sleep(100)
            send(handle, "\u0003printf '\\n%s%s\\n' AL IVE\r")
            awaitFrame(handle) { it.text().contains("ALIVE") }

            NativeTerminal.close(handle)
            closed = true
            try {
                Os.kill(pid, 0)
                fail("Shell remained alive after close")
            } catch (error: ErrnoException) {
                assertEquals(OsConstants.ESRCH, error.errno)
            }
        } finally {
            if (!closed) NativeTerminal.close(handle)
        }
    }

    @Test
    fun selectionPreservesWrapsAndPasteUsesLiveTerminalMode() {
        val home = (instrumentation.targetContext.filesDir.absolutePath + '\u0000').encodeToByteArray()
        val command = LocalShells(instrumentation.targetContext).command(ShellKind.Android)
        val handle = NativeTerminal.open(24, 16, 8, 16, command, home)
        try {
            awaitFrame(handle) { it.hasShellPrompt() }
            val prefix = "12345678901234567890123"
            send(handle, "printf '\\033[2J\\033[H%s\\n%s\\n' ${prefix}界é FINAL\r")
            val frame = awaitFrame(handle) {
                it.text().startsWith(prefix) && it.cells.any { cell -> cell.text == "é" } &&
                    it.text().contains("FINAL")
            }
            assertTrue(frame.wrappedRows[0])
            val selection = TerminalSelection.at(frame, 0)
            selection.move(SelectionHandle.End, frame.cells.indexOfFirst { it.text == "F" } + 4)
            assertEquals("${prefix}界é\nFINAL", selection.text())
            val wide = frame.cells.indexOfFirst { it.text == "界" }
            val wideSelection = TerminalSelection.at(frame, wide + 1)
            wideSelection.move(SelectionHandle.End, wide)
            assertEquals("界", wideSelection.text())

            NativeTerminal.resize(handle, 80, 16, 8, 16)
            send(handle, "stty raw -echo; printf '\\033[?2004h%s%s\\r\\n' PASTE _READY; " +
                "dd bs=1 count=15 2>/dev/null | od -An -tx1; stty sane\r")
            awaitFrame(handle) { it.text().contains("PASTE_READY") }
            assertEquals(0, NativeTerminal.paste(handle, "abc".encodeToByteArray(), false))
            awaitFrame(handle) { it.text().contains("1b 5b 32 30 30 7e 61 62 63 1b 5b 32 30 31 7e") }
        } finally {
            NativeTerminal.close(handle)
        }
    }

    @Test
    fun activityImePhysicalKeysAndCanvas() {
        // Skip the first-launch welcome so it does not cover the terminal.
        instrumentation.targetContext.getSharedPreferences("onboarding", 0).edit().putBoolean("done", true).commit()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            instrumentation.runOnMainSync { activity.vireo.workspace.chooseKeyboard(KeyboardKind.System) }
            var candidate: TerminalView? = null
            await {
                onMain {
                    candidate = findTerminal(activity.window.decorView)
                    candidate?.let {
                        it.active && it.selectedPane && it.systemKeyboardEnabled && it.hasFocus() && it.hasWindowFocus() &&
                            it.frame?.hasShellPrompt() == true
                    } == true
                }
            }
            val terminal = checkNotNull(candidate)

            instrumentation.runOnMainSync {
                assertTrue(terminal.requestFocus())
                val ime = checkNotNull(terminal.onCreateInputConnection(EditorInfo()))
                ime.setComposingText("printf 'wrong", 1)
                ime.setComposingText("printf '\\033[31m%s%s\\033[0m\\n' IM E", 1)
                ime.finishComposingText()
                val enter = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
                assertTrue("Terminal handles a hardware Enter event", terminal.dispatchKeyEvent(enter))
            }
            var output = ""
            await(message = { "IME command did not reach the PTY or produce output. Screen: $output" }) {
                onMain {
                    output = terminal.frame?.text()?.trimEnd().orEmpty()
                    output.contains("IME")
                }
            }
            instrumentation.runOnMainSync {
                val frame = checkNotNull(terminal.frame)
                val steadyRed = frame.cells[frame.text().indexOf("IME")].foreground
                assertTrue("libghostty resolves red for the output",
                    Color.red(steadyRed) > Color.green(steadyRed) + 35)
                val bitmap = Bitmap.createBitmap(terminal.width, terminal.height, Bitmap.Config.ARGB_8888)
                terminal.draw(Canvas(bitmap))
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                bitmap.recycle()
                assertTrue("Canvas contains a glyph in libghostty's resolved red",
                    pixels.any { pixel ->
                        abs(Color.red(steadyRed) - Color.red(pixel)) < 25 &&
                            abs(Color.green(steadyRed) - Color.green(pixel)) < 25 &&
                            abs(Color.blue(steadyRed) - Color.blue(pixel)) < 25
                    })
            }
        } finally {
            instrumentation.runOnMainSync { (activity as MainActivity).exit() }
        }
    }

    private fun onMain(condition: () -> Boolean): Boolean {
        var result = false
        instrumentation.runOnMainSync { result = condition() }
        return result
    }

    private fun findTerminal(view: View): TerminalView? {
        if (view is TerminalView) return view
        if (view is ViewGroup) repeat(view.childCount) { index ->
            findTerminal(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun send(handle: Long, text: String) = NativeTerminal.write(handle, text.encodeToByteArray())

    private fun TerminalFrame.hasShellPrompt(): Boolean = text().trimEnd().endsWith('$')

    private fun TerminalFrame.text(): String = cells.joinToString("") { it.text.ifEmpty { " " } }

    private fun awaitFrame(handle: Long, matches: (TerminalFrame) -> Boolean): TerminalFrame {
        var frame = TerminalFrame.decode(NativeTerminal.snapshot(handle))
        await(message = { frame.text().trimEnd() }) {
            val result = NativeTerminal.pump(handle)
            if (result and 1 != 0) frame = TerminalFrame.decode(NativeTerminal.snapshot(handle))
            matches(frame)
        }
        return frame
    }

    private fun await(message: () -> String = { "Terminal activity did not become ready" }, ready: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (ready()) return
            SystemClock.sleep(16)
        }
        fail(message())
    }
}
