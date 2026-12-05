// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

internal enum class SelectionHandle { Start, End }

internal class TerminalSelection private constructor(
    val frame: TerminalFrame,
    var start: Int,
    var end: Int,
) {
    fun move(handle: SelectionHandle, index: Int) {
        val first = frame.glyphStart(index)
        val last = frame.glyphEnd(first)
        when (handle) {
            SelectionHandle.Start -> if (first <= end) start = first
            SelectionHandle.End -> if (last >= start) end = last
        }
    }

    fun text(): String = buildString {
        val columns = frame.columns
        for (row in start / columns..end / columns) {
            val first = maxOf(row * columns, start)
            val last = minOf((row + 1) * columns - 1, end)
            val lastText = (last downTo first).firstOrNull { frame.cells[it].copyableText.isNotEmpty() }
            if (lastText != null) for (index in first..lastText) {
                val cell = frame.cells[index]
                if (cell.span > 0) append(cell.copyableText.ifEmpty { " " })
            }
            if (row < end / columns && !frame.wrappedRows[row]) append('\n')
        }
    }

    companion object {
        fun at(frame: TerminalFrame, index: Int): TerminalSelection {
            val rowStart = index / frame.columns * frame.columns
            val rowEnd = rowStart + frame.columns
            val firstGlyph = frame.glyphStart(index)
            var start = firstGlyph
            var end = frame.glyphEnd(firstGlyph)
            if (frame.cells[firstGlyph].isWord) {
                while (start > rowStart) {
                    val previous = frame.glyphStart(start - 1)
                    if (!frame.cells[previous].isWord) break
                    start = previous
                }
                while (end + 1 < rowEnd && frame.cells[end + 1].isWord) {
                    end = frame.glyphEnd(end + 1)
                }
            }
            return TerminalSelection(frame, start, end)
        }
    }
}

private fun TerminalFrame.glyphStart(index: Int): Int =
    if (cells[index].span == 0 && index % columns != 0) index - 1 else index

private fun TerminalFrame.glyphEnd(start: Int): Int =
    if (cells[start].span == 2 && (start + 1) % columns != 0) start + 1 else start

private val TerminalCell.copyableText: String
    get() = if (span <= 0 || flags and 32 != 0) "" else text

private val TerminalCell.isWord: Boolean
    get() = copyableText.isNotEmpty() && (Character.isLetterOrDigit(text.codePointAt(0)) || text[0] == '_')
