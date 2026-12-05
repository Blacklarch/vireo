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
        // Most cells hold one ASCII character; sharing these strings avoids thousands of
        // allocations for every frame.
        private val asciiText = Array(128) { it.toChar().toString() }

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
                val text = when {
                    count == 0 -> ""
                    count == 1 && data[offset] in 0 until 128 -> asciiText[data[offset]]
                    else -> String(data, offset, count)
                }
                offset += count
                TerminalCell(foreground, background, flags, span, text)
            }
            return TerminalFrame(columns, rows, data[2], data[3], data[4], data[5], data[6], wrapped, cells)
        }
    }
}

/** The visible text of one row, without trailing blanks or concealed characters. */
internal fun TerminalFrame.rowText(row: Int): String {
    val text = StringBuilder(columns)
    for (column in 0 until columns) {
        val cell = cells[row * columns + column]
        if (cell.span <= 0) continue
        text.append(if (cell.text.isEmpty() || cell.flags and 32 != 0) " " else cell.text)
    }
    return text.trimEnd().toString()
}

/**
 * Finds what a screen reader should announce when the terminal settles: rows that are new
 * since the last settled frame, allowing for scrolling. The cursor row is left out because it
 * holds the prompt and the line being typed, which the keyboard already echoes.
 */
internal class TerminalSpeech {
    private var previous: List<String>? = null

    fun update(frame: TerminalFrame): String? {
        val rows = List(frame.rows) { frame.rowText(it) }
        val old = previous
        previous = rows
        if (old == null || old.size != rows.size) return null
        val cursorRow = frame.cursor / frame.columns.coerceAtLeast(1)
        // Pick the scroll distance that lines up the most non-blank rows.
        var shift = 0
        var best = -1
        for (s in 0..rows.size) {
            var matches = 0
            for (i in 0 until rows.size - s) if (rows[i].isNotEmpty() && rows[i] == old[i + s]) matches++
            if (matches > best) {
                best = matches
                shift = s
            }
        }
        val fresh = rows.indices.filter { i ->
            i != cursorRow && rows[i].isNotEmpty() && (i + shift >= rows.size || old[i + shift] != rows[i])
        }.map { rows[it] }
        if (fresh.isEmpty()) return null
        return fresh.takeLast(20).joinToString("\n").takeLast(1000)
    }
}
