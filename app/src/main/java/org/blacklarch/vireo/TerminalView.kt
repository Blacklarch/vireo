// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.util.TypedValue
import android.view.GestureDetector
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.ceil
import kotlin.math.min

internal class TerminalView(context: Context) : View(context) {
    var onGrid: (Grid) -> Unit = {}
    var onInput: (TerminalInput) -> Unit = {}
    var onPaneFocus: () -> Unit = {}
    var onKeyboardRequest: () -> Unit = {}
    var active = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    var selectedPane = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                clearTextSelection()
                deadKey = 0
                inputConnectionGeneration++
            }
            invalidate()
        }
    var frame: TerminalFrame? = null
        set(value) {
            if (field === value) return
            field = value
            if (value == null) clearTextSelection()
            invalidate()
        }

    private var normal: Typeface = Typeface.MONOSPACE
    private var italic: Typeface = Typeface.create(normal, Typeface.ITALIC)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = normal
        textSize = scaledFontSize(DefaultTerminalFontSize)
    }
    private var cellWidth = ceil(paint.measureText("M")).toInt().coerceAtLeast(1)
    private var cellHeight = ceil(paint.fontSpacing).toInt().coerceAtLeast(1)
    private var baseline = -paint.fontMetrics.ascent
    private var inputConnectionGeneration = 0
    private var deadKey = 0
    private var scrollDistance = 0f
    private val selectionOverlay = TerminalSelectionOverlay(this)
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean {
            scrollDistance = 0f
            onPaneFocus()
            requestFocus()
            return true
        }

        override fun onSingleTapUp(event: MotionEvent): Boolean =
            clearTextSelection() || performClick()

        override fun onLongPress(event: MotionEvent) {
            val current = selectionOverlay.selection?.frame ?: frame
            if (selectedPane && current != null) {
                selectionOverlay.begin(current, event.x, event.y, cellWidth, cellHeight)
            }
        }

        override fun onScroll(
            first: MotionEvent?, current: MotionEvent, dx: Float, dy: Float,
        ): Boolean {
            if (!active) return false
            clearTextSelection()
            scrollDistance += dy
            val rows = (scrollDistance / cellHeight).toInt()
            if (rows != 0) {
                scrollDistance -= rows * cellHeight
                onInput(TerminalInput.Scroll(rows))
            }
            return true
        }
    })

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        // The pane border shows focus; Android's grey keyboard-focus wash would hide the terminal colors.
        defaultFocusHighlightEnabled = false
        contentDescription = "Terminal screen"
    }

    fun setTerminalFontSize(size: Int) {
        val pixels = scaledFontSize(size)
        if (pixels == paint.textSize) return
        paint.textSize = pixels
        remeasure()
    }

    fun setTerminalTypeface(typeface: Typeface) {
        if (typeface == normal) return
        normal = typeface
        italic = Typeface.create(typeface, Typeface.ITALIC)
        remeasure()
    }

    private fun remeasure() {
        clearTextSelection()
        paint.typeface = normal
        paint.isFakeBoldText = false
        paint.isStrikeThruText = false
        cellWidth = ceil(paint.measureText("M")).toInt().coerceAtLeast(1)
        cellHeight = ceil(paint.fontSpacing).toInt().coerceAtLeast(1)
        baseline = -paint.fontMetrics.ascent
        scrollDistance = 0f
        reportGrid(width, height)
        invalidate()
    }

    private fun scaledFontSize(size: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size.toFloat(), resources.displayMetrics)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        clearTextSelection()
        reportGrid(w, h)
    }

    override fun onDetachedFromWindow() {
        clearTextSelection()
        super.onDetachedFromWindow()
    }

    private fun reportGrid(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val columns = ((w - paddingLeft - paddingRight) / cellWidth).coerceIn(2, 512)
        val rows = ((h - paddingTop - paddingBottom) / cellHeight).coerceIn(1, 512)
        onGrid(Grid(columns, rows, cellWidth, cellHeight))
    }

    override fun onDraw(canvas: Canvas) {
        val selection = selectionOverlay.selection
        val frame = selection?.frame ?: frame ?: return
        canvas.save()
        canvas.clipRect(0, 0, width, height)
        paint.color = frame.background
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        canvas.translate(paddingLeft.toFloat(), paddingTop.toFloat())

        frame.cells.forEachIndexed { index, cell ->
            if (cell.background != frame.background) {
                val x = (index % frame.columns * cellWidth).toFloat()
                val y = (index / frame.columns * cellHeight).toFloat()
                paint.color = cell.background
                canvas.drawRect(x, y, x + cellWidth, y + cellHeight, paint)
            }
        }

        val cursorCell = frame.cells.getOrNull(frame.cursor)
        val drawCursor = active && selectedPane && cursorCell != null && selection == null
        val cursorX = (frame.cursor % frame.columns * cellWidth).toFloat()
        val cursorY = (frame.cursor / frame.columns * cellHeight).toFloat()
        val cursorWidth = cellWidth * frame.cursorSpan
        if (drawCursor && frame.cursorStyle == 1) {
            paint.color = frame.cursorColor
            canvas.drawRect(cursorX, cursorY, cursorX + cursorWidth, cursorY + cellHeight, paint)
        }

        selectionOverlay.drawHighlight(canvas)
        frame.cells.forEachIndexed { index, cell ->
            if (cell.span <= 0) return@forEachIndexed
            if (cell.flags and 32 != 0) return@forEachIndexed // Conceal.
            if (cell.text.isEmpty() && cell.flags and 0x7c0 == 0) return@forEachIndexed
            val x = (index % frame.columns * cellWidth).toFloat()
            val y = (index / frame.columns * cellHeight).toFloat()
            val span = min(cell.span, frame.columns - index % frame.columns) * cellWidth
            paint.color = if (index == frame.cursor && drawCursor && frame.cursorStyle == 1) {
                frame.background
            } else {
                cell.foreground
            }
            if (cell.flags and 4 != 0) paint.alpha = 160
            paint.typeface = if (cell.flags and 2 != 0) italic else normal
            paint.isFakeBoldText = cell.flags and 1 != 0
            paint.isStrikeThruText = cell.flags and 64 != 0

            canvas.save()
            canvas.clipRect(x, y, x + span, y + cellHeight)
            canvas.drawText(cell.text, x, y + baseline, paint)
            if (cell.flags and 0x700 != 0) canvas.drawRect(
                x, y + cellHeight - 2f, x + span, y + cellHeight - 1f, paint,
            )
            if (cell.flags and 128 != 0) canvas.drawRect(x, y, x + span, y + 1f, paint)
            canvas.restore()
        }

        if (drawCursor) {
            paint.color = frame.cursorColor
            when (frame.cursorStyle) {
                0 -> canvas.drawRect(cursorX, cursorY, cursorX + 2, cursorY + cellHeight, paint)
                2 -> canvas.drawRect(
                    cursorX, cursorY + cellHeight - 2, cursorX + cursorWidth, cursorY + cellHeight, paint,
                )
                3 -> {
                    paint.style = Paint.Style.STROKE
                    canvas.drawRect(
                        cursorX + 1, cursorY + 1, cursorX + cursorWidth - 1, cursorY + cellHeight - 1, paint,
                    )
                    paint.style = Paint.Style.FILL
                }
            }
        }
        canvas.restore()
        selectionOverlay.drawHandles(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean =
        selectionOverlay.handleTouch(event) || gestures.onTouchEvent(event)

    fun clearTextSelection(): Boolean = selectionOverlay.clear()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (selectionOverlay.selection != null) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_COPY)
        if (active && selectedPane) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_PASTE)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_COPY -> selectionOverlay.copy()
        AccessibilityNodeInfo.ACTION_PASTE -> pasteFromClipboard()
        else -> super.performAccessibilityAction(action, arguments)
    }

    fun pasteFromClipboard(): Boolean {
        if (!active || !selectedPane) return false
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clip = clipboard.primaryClip
        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (text.isNullOrEmpty()) {
            Toast.makeText(context, "Clipboard has no text", Toast.LENGTH_SHORT).show()
        } else {
            clearTextSelection()
            onInput(TerminalInput.Paste(text))
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onPaneFocus()
        requestFocus()
        if (active) onKeyboardRequest()
        return true
    }

    fun showKeyboard() {
        if (active) {
            requestFocus()
            context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
        }
    }

    fun hideSystemKeyboard() {
        ViewCompat.getWindowInsetsController(this)?.hide(WindowInsetsCompat.Type.ime())
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(attrs: EditorInfo): InputConnection {
        attrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        attrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        return TerminalConnection(inputConnectionGeneration)
    }

    private fun sendText(text: String) {
        if (active && text.isNotEmpty()) {
            clearTextSelection()
            onInput(TerminalInput.Text(text.replace("\r\n", "\r").replace('\n', '\r')))
        }
    }

    private fun sendKey(code: Int, modifiers: Int = 0) {
        if (active) {
            clearTextSelection()
            onInput(TerminalInput.Key(code, modifiers))
        }
    }

    private fun clipboardShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (!selectedPane || event.isAltPressed || event.isMetaPressed) return false
        val copy = event.isCtrlPressed && (
            event.isShiftPressed && keyCode == KeyEvent.KEYCODE_C ||
                !event.isShiftPressed && keyCode == KeyEvent.KEYCODE_INSERT
            )
        val paste = event.isShiftPressed && (
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_V ||
                !event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_INSERT
            )
        if (!copy && !paste) return false
        if (event.repeatCount == 0) {
            if (copy) selectionOverlay.copy() else pasteFromClipboard()
        }
        return true
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean =
        clipboardShortcut(keyCode, event) || super.onKeyShortcut(keyCode, event)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (clipboardShortcut(keyCode, event)) return true
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && clearTextSelection()) return true
        if (!active) return super.onKeyDown(keyCode, event)
        if (keyCode in specialKeys || keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12) {
            val modifiers = (if (event.isShiftPressed) 1 else 0) or
                (if (event.isCtrlPressed) 2 else 0) or (if (event.isAltPressed) 4 else 0)
            sendKey(keyCode, modifiers)
            return true
        }
        if (event.isCtrlPressed) {
            val control = when (keyCode) {
                in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> keyCode - KeyEvent.KEYCODE_A + 1
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_2 -> 0
                KeyEvent.KEYCODE_LEFT_BRACKET -> 27
                KeyEvent.KEYCODE_BACKSLASH -> 28
                KeyEvent.KEYCODE_RIGHT_BRACKET -> 29
                KeyEvent.KEYCODE_6 -> 30
                KeyEvent.KEYCODE_MINUS -> 31
                else -> return super.onKeyDown(keyCode, event)
            }
            sendText((if (event.isAltPressed) "\u001b" else "") + control.toChar())
            return true
        }
        val unicode = event.unicodeChar
        if (unicode == 0) return super.onKeyDown(keyCode, event)
        if (unicode and KeyCharacterMap.COMBINING_ACCENT != 0) {
            deadKey = unicode and KeyCharacterMap.COMBINING_ACCENT_MASK
            return true
        }
        val combined = if (deadKey != 0) KeyCharacterMap.getDeadChar(deadKey, unicode) else 0
        val prefix = if (deadKey != 0 && combined == 0) String(Character.toChars(deadKey)) else ""
        deadKey = 0
        sendText(prefix + String(Character.toChars(if (combined == 0) unicode else combined)))
        return true
    }

    private inner class TerminalConnection(private val generation: Int) :
        BaseInputConnection(this@TerminalView, true) {
        private val current get() = selectedPane && isAttachedToWindow && generation == inputConnectionGeneration
        private val composingBuffer = Editable.Factory.getInstance().newEditable("").also {
            Selection.setSelection(it, 0)
        }
        override fun getEditable(): Editable = composingBuffer

        override fun performContextMenuAction(id: Int): Boolean {
            if (!current) return false
            return when (id) {
                android.R.id.copy -> selectionOverlay.copy()
                android.R.id.paste, android.R.id.pasteAsPlainText -> pasteFromClipboard()
                else -> super.performContextMenuAction(id)
            }
        }

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            super.commitText(text, newCursorPosition)
            flush()
            return true
        }

        override fun finishComposingText(): Boolean {
            super.finishComposingText()
            flush()
            return true
        }

        private fun flush() {
            val text = composingBuffer.toString()
            composingBuffer.clear()
            Selection.setSelection(composingBuffer, 0)
            if (current) sendText(text)
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (!current) return false
            if (composingBuffer.isNotEmpty()) return super.deleteSurroundingText(beforeLength, afterLength)
            repeat(beforeLength.coerceIn(0, 64)) { sendKey(KeyEvent.KEYCODE_DEL) }
            repeat(afterLength.coerceIn(0, 64)) { sendKey(KeyEvent.KEYCODE_FORWARD_DEL) }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            if (composingBuffer.isNotEmpty()) return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
            return deleteSurroundingText(beforeLength, afterLength)
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            if (!current) return false
            finishComposingText()
            sendKey(KeyEvent.KEYCODE_ENTER)
            return true
        }
    }

    private companion object {
        val specialKeys = setOf(
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DEL,
            KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END,
            KeyEvent.KEYCODE_INSERT, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
        )
    }
}
