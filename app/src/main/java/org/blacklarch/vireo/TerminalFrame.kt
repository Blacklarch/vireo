// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

internal data class TerminalCell(
    val foreground: Int,
    val background: Int,
    val flags: Int,
    val span: Int,
    val text: String,
)

internal data class TerminalFrame(
    val columns: Int,
    val rows: Int,
    val background: Int,
    val cursor: Int,
    val cursorStyle: Int,
    val cursorColor: Int,
    val cursorSpan: Int,
    val wrappedRows: BooleanArray,
    val cells: List<TerminalCell>,
) {
    companion object {
        fun decode(data: IntArray): TerminalFrame {
            val columns = data[0]
            val rows = data[1]
            var offset = 7
            val wrapped = BooleanArray(rows)
            val cells = List(columns * rows) { index ->
                if (index % columns == 0) wrapped[index / columns] = data[offset++] != 0
                val foreground = data[offset++]
                val background = data[offset++]
                val flags = data[offset++]
                val span = data[offset++]
                val count = data[offset++]
                val text = if (count == 0) "" else String(data, offset, count)
                offset += count
                TerminalCell(foreground, background, flags, span, text)
            }
            return TerminalFrame(columns, rows, data[2], data[3], data[4], data[5], data[6], wrapped, cells)
        }
    }
}
