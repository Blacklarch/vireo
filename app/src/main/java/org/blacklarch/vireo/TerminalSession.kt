// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select

internal object NativeTerminal {
    init { System.loadLibrary("vireo") }

    external fun open(columns: Int, rows: Int, width: Int, height: Int, home: ByteArray, cwd: ByteArray): Long
    external fun write(handle: Long, bytes: ByteArray)
    external fun paste(handle: Long, bytes: ByteArray, confirmed: Boolean): Int
    external fun key(handle: Long, code: Int, modifiers: Int)
    external fun resize(handle: Long, columns: Int, rows: Int, width: Int, height: Int)
    external fun scroll(handle: Long, rows: Int)
    external fun pump(handle: Long): Int
    external fun snapshot(handle: Long): IntArray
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
)

internal class TerminalSession(
    val id: Int,
    private val home: ByteArray,
    var startingDirectory: ByteArray?,
    private val scope: CoroutineScope,
) {
    private val geometry = MutableStateFlow<Grid?>(null)
    private val stateFlow = MutableStateFlow(SessionState())
    val state = stateFlow.asStateFlow()
    private val inputWarningFlow = MutableStateFlow(false)
    val inputWarning = inputWarningFlow.asStateFlow()
    private val pendingPasteFlow = MutableStateFlow<String?>(null)
    val pendingPaste = pendingPasteFlow.asStateFlow()

    private var closed = false
    private var input = Channel<TerminalInput>(64)
    private var worker: Job? = null

    init { restart() }

    fun resize(grid: Grid) {
        geometry.value = grid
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
        }
    }

    fun dismissPaste() {
        pendingPasteFlow.value = null
    }

    fun close() {
        closed = true
        worker?.cancel()
        input.cancel()
    }

    fun restart() {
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
            try {
                val start = directory ?: throw IOException("The starting folder is outside the workspace or unavailable.")
                var grid = geometry.filterNotNull().first()
                handle = NativeTerminal.open(grid.columns, grid.rows, grid.width, grid.height, home, start)
                frame = TerminalFrame.decode(NativeTerminal.snapshot(handle))
                stateFlow.value = SessionState(SessionStatus.Active, frame)
                var delayMs = 16L
                while (isActive) {
                    val first = awaitInput(queue, delayMs)
                    if (first != null) {
                        sendToPty(handle, first)
                        repeat(15) {
                            queue.tryReceive().getOrNull()?.let { sendToPty(handle, it) }
                        }
                    }
                    val newGrid = geometry.value ?: grid
                    val resized = newGrid != grid
                    if (resized) {
                        grid = newGrid
                        NativeTerminal.resize(handle, grid.columns, grid.rows, grid.width, grid.height)
                    }
                    val result = NativeTerminal.pump(handle)
                    val changed = resized || first != null || result and 1 != 0
                    if (changed) frame = TerminalFrame.decode(NativeTerminal.snapshot(handle))
                    if (result and 2 != 0) break
                    if (changed) stateFlow.value = SessionState(SessionStatus.Active, frame)
                    delayMs = if (changed) 16 else 40
                }
            } catch (failure: IOException) {
                error = failure.message ?: "Terminal I/O failed"
            } catch (failure: LinkageError) {
                error = failure.message ?: "Could not load the native terminal"
            } finally {
                if (handle != 0L) NativeTerminal.close(handle)
            }
            if (isActive) {
                // Publish the restart action only after the previous child has been reaped.
                val status = if (error == null) SessionStatus.Ended else SessionStatus.Error
                stateFlow.value = SessionState(status, frame, error)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun awaitInput(queue: Channel<TerminalInput>, delayMs: Long): TerminalInput? =
        select {
            // Pick the receive or the timer atomically so a keystroke at the polling deadline is kept.
            queue.onReceive { it }
            onTimeout(delayMs) { null }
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
}
