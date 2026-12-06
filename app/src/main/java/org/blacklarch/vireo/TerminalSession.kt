// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal object NativeTerminal {
    init { System.loadLibrary("vireo") }

    /** program, args and env are NUL-terminated strings packed back to back; see [ShellCommand]. */
    external fun open(
        columns: Int, rows: Int, width: Int, height: Int,
        program: ByteArray, args: ByteArray, env: ByteArray, cwd: ByteArray,
    ): Long

    fun open(columns: Int, rows: Int, width: Int, height: Int, command: ShellCommand, cwd: ByteArray) =
        open(columns, rows, width, height, command.program, command.args, command.env, cwd)
    external fun openSocket(columns: Int, rows: Int, width: Int, height: Int, fd: Int): Long
    external fun write(handle: Long, bytes: ByteArray)
    external fun paste(handle: Long, bytes: ByteArray, confirmed: Boolean): Int
    external fun key(handle: Long, code: Int, modifiers: Int)
    external fun resize(handle: Long, columns: Int, rows: Int, width: Int, height: Int)
    external fun scroll(handle: Long, rows: Int)
    external fun pump(handle: Long): Int
    /** Blocks until output arrives, [wake] is called or [timeoutMs] passes. */
    external fun waitForActivity(handle: Long, timeoutMs: Int)
    external fun wake(handle: Long)
    external fun snapshot(handle: Long): IntArray
    external fun theme(handle: Long, colors: IntArray, cursorStyle: Int, applyCursor: Boolean)
    external fun pid(handle: Long): Int
    external fun close(handle: Long)
}

internal data class Grid(val columns: Int, val rows: Int, val width: Int, val height: Int)

internal sealed interface TerminalInput {
    data class Text(val value: String) : TerminalInput
    data class Paste(val value: String, val confirmed: Boolean = false) : TerminalInput
    data class Key(val code: Int, val modifiers: Int = 0) : TerminalInput
    data class Scroll(val rows: Int) : TerminalInput
}

internal enum class SessionStatus { Starting, Active, Ended, Error }

internal data class SessionState(
    val status: SessionStatus = SessionStatus.Starting,
    val frame: TerminalFrame? = null,
    val error: String? = null,
    val hostKey: String? = null,
)

internal class TerminalSession(
    val id: Int,
    /** Builds the local shell's command when it starts or restarts; runs off the main thread. */
    private val shell: () -> ShellCommand,
    var startingDirectory: ByteArray?,
    private val scope: CoroutineScope,
    private val colors: StateFlow<TerminalColors>,
    private val cursor: StateFlow<CursorShape>,
    val ssh: SshRequest? = null,
    val sshProfileId: String? = ssh?.profile?.id,
) {
    private val geometry = MutableStateFlow<Grid?>(null)
    private val stateFlow = MutableStateFlow(
        if (sshProfileId != null && ssh == null)
            SessionState(SessionStatus.Ended, error = "SSH session disconnected")
        else SessionState(),
    )
    val state = stateFlow.asStateFlow()
    private val inputWarningFlow = MutableStateFlow(false)
    val inputWarning = inputWarningFlow.asStateFlow()
    private val pendingPasteFlow = MutableStateFlow<String?>(null)
    val pendingPaste = pendingPasteFlow.asStateFlow()

    @Volatile private var pid = 0
    private var closed = false
    private var input = Channel<TerminalInput>(64)
    private var worker: Job? = null
    // The open native handle, guarded so other threads can wake the worker without racing close.
    private val handleLock = Any()
    private var liveHandle = 0L
    private val themeWatcher = scope.launch {
        combine(colors, cursor) { _, _ -> }.drop(1).collect { wake() }
    }

    init { restart() }

    fun resize(grid: Grid) {
        geometry.value = grid
        wake()
    }

    /** Interrupts the worker's wait so it handles input, resizes and theme changes at once. */
    fun wake() = synchronized(handleLock) {
        if (liveHandle != 0L) NativeTerminal.wake(liveHandle)
    }

    fun send(event: TerminalInput) {
        if (closed || stateFlow.value.status != SessionStatus.Active) return
        val length = when (event) {
            is TerminalInput.Text -> event.value.length
            is TerminalInput.Paste -> event.value.length
            else -> 0
        }
        if (length > 16_384) {
            inputWarningFlow.value = true
        } else {
            inputWarningFlow.value = input.trySend(event).isFailure
            wake()
        }
    }

    /** The local shell's current folder, read from /proc while it runs; null for SSH or ended shells. */
    fun currentDirectory(): String? {
        val process = pid.takeIf { it > 0 } ?: return null
        return runCatching { java.io.File("/proc/$process/cwd").canonicalPath }.getOrNull()
            ?.takeIf { it != "/proc/$process/cwd" }
    }

    fun dismissPaste() {
        pendingPasteFlow.value = null
    }

    fun close() {
        closed = true
        ssh?.clearCredentials()
        themeWatcher.cancel()
        worker?.cancel()
        input.cancel()
        wake()
    }

    fun trustHostKey(fingerprint: String) {
        if (stateFlow.value.hostKey != fingerprint) return
        ssh?.trust(fingerprint)
        restart()
    }

    fun cancelHostVerification() {
        ssh?.clearCredentials()
        stateFlow.value = stateFlow.value.copy(hostKey = null, error = "SSH host verification was canceled.")
    }

    fun restart() {
        if (sshProfileId != null && ssh == null) return
        val status = stateFlow.value.status
        if (closed || (worker?.isActive == true && (status == SessionStatus.Starting ||
                status == SessionStatus.Active))) return
        input.cancel()
        val queue = Channel<TerminalInput>(64)
        input = queue
        stateFlow.value = SessionState()
        inputWarningFlow.value = false
        dismissPaste()
        val directory = startingDirectory
        worker = scope.launch(Dispatchers.IO) {
            var handle = 0L
            var frame: TerminalFrame? = null
            var error: String? = null
            var hostKey: String? = null
            var remote: SshShell? = null
            try {
                var grid = geometry.filterNotNull().first()
                if (ssh == null) {
                    val start = directory ?: throw IOException("The starting folder is outside the workspace or unavailable.")
                    handle = NativeTerminal.open(grid.columns, grid.rows, grid.width, grid.height, shell(), start)
                    pid = NativeTerminal.pid(handle)
                } else {
                    val pair = ParcelFileDescriptor.createSocketPair()
                    pair[1].use { peer ->
                        pair[0].use { endpoint ->
                            handle = NativeTerminal.openSocket(grid.columns, grid.rows, grid.width, grid.height, endpoint.fd)
                        }
                        remote = ssh.open(grid, peer)
                    }
                }
                var appliedColors = colors.value
                var appliedCursor = cursor.value
                NativeTerminal.theme(handle, appliedColors.encode(), appliedCursor.native, true)
                frame = TerminalFrame.decode(NativeTerminal.snapshot(handle))
                synchronized(handleLock) { liveHandle = handle }
                stateFlow.value = SessionState(SessionStatus.Active, frame)
                // Output is read as soon as it arrives, but frames are published at most once per
                // FRAME_MS and only while Vireo is on screen. Idle sessions sleep in the kernel.
                var dirty = false
                var published = SystemClock.uptimeMillis()
                while (isActive) {
                    var handled = 0
                    while (handled < INPUT_BATCH_SIZE) {
                        val event = queue.tryReceive().getOrNull() ?: break
                        sendToPty(handle, event)
                        handled++
                    }
                    val newGrid = geometry.value ?: grid
                    val resized = newGrid != grid
                    if (resized) {
                        grid = newGrid
                        NativeTerminal.resize(handle, grid.columns, grid.rows, grid.width, grid.height)
                        remote?.resize(grid)
                    }
                    val themed = colors.value != appliedColors || cursor.value != appliedCursor
                    if (themed) {
                        val cursorChanged = cursor.value != appliedCursor
                        appliedColors = colors.value
                        appliedCursor = cursor.value
                        NativeTerminal.theme(handle, appliedColors.encode(), appliedCursor.native, cursorChanged)
                    }
                    val result = NativeTerminal.pump(handle)
                    if (themed || resized || handled > 0 || result and 1 != 0) dirty = true
                    val ended = result and 2 != 0
                    val now = SystemClock.uptimeMillis()
                    if (dirty && (ended || appVisible && now - published >= FRAME_MS)) {
                        frame = TerminalFrame.decode(NativeTerminal.snapshot(handle))
                        dirty = false
                        published = now
                        if (!ended) stateFlow.value = SessionState(SessionStatus.Active, frame)
                    }
                    if (ended) break
                    // A wake can cover many inputs. Finish queued batches before blocking again.
                    if (handled == INPUT_BATCH_SIZE) continue
                    val timeout = if (dirty && appVisible) (FRAME_MS - (now - published)).coerceAtLeast(1) else IDLE_MS
                    NativeTerminal.waitForActivity(handle, timeout.toInt())
                }
            } catch (failure: UnverifiedHost) {
                hostKey = failure.fingerprint
                error = failure.message
            } catch (failure: IOException) {
                error = failure.message ?: "Terminal I/O failed"
            } catch (failure: LinkageError) {
                error = failure.message ?: "Could not load the native terminal"
            } finally {
                pid = 0
                synchronized(handleLock) { liveHandle = 0L }
                if (handle != 0L) NativeTerminal.close(handle)
                remote?.close()
                if (hostKey == null || !isActive) ssh?.clearCredentials()
            }
            if (isActive) {
                // Publish the restart action only after the previous child has been reaped.
                val status = if (error == null) SessionStatus.Ended else SessionStatus.Error
                stateFlow.value = SessionState(status, frame, error, hostKey)
            }
        }
    }

    private fun sendToPty(handle: Long, event: TerminalInput) {
        when (event) {
            is TerminalInput.Text -> {
                NativeTerminal.scroll(handle, 0)
                NativeTerminal.write(handle, event.value.encodeToByteArray())
            }
            is TerminalInput.Paste -> {
                when (NativeTerminal.paste(handle, event.value.encodeToByteArray(), event.confirmed)) {
                    0 -> NativeTerminal.scroll(handle, 0)
                    1 -> pendingPasteFlow.value = event.value
                    else -> inputWarningFlow.value = true
                }
            }
            is TerminalInput.Key -> {
                NativeTerminal.scroll(handle, 0)
                NativeTerminal.key(handle, event.code, event.modifiers)
            }
            is TerminalInput.Scroll -> NativeTerminal.scroll(handle, event.rows)
        }
    }

    companion object {
        private const val INPUT_BATCH_SIZE = 16
        private const val FRAME_MS = 16L
        // A safety net only: input, resizes, theme changes and visibility changes wake the worker.
        private const val IDLE_MS = 1000L

        /** False while Vireo is in the background, so sessions skip building frames nobody sees. */
        @Volatile var appVisible = true
    }
}
