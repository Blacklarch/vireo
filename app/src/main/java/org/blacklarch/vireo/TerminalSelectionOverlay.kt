// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import kotlin.math.roundToInt

internal class TerminalSelectionOverlay(private val view: View) {
    var selection: TerminalSelection? = null
        private set
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var mode: ActionMode? = null
    private var drag: Drag? = null
    private val toolbarAnchor = PointF()
    private val density get() = view.resources.displayMetrics.density
    private val radius get() = 6f * density
    private var cellWidth = 1
    private var cellHeight = 1

    private data class Drag(val handle: SelectionHandle, val pointer: Int, val offsetX: Float, val offsetY: Float)

    fun begin(frame: TerminalFrame, x: Float, y: Float, width: Int, height: Int) {
        if (frame.cells.isEmpty()) return
        cellWidth = width
        cellHeight = height
        val next = TerminalSelection.at(frame, cellAt(frame, x, y))
        if (next.text().isEmpty()) return
        selection = next
        toolbarAnchor.set(x, y)
        if (mode == null) mode = view.startActionMode(toolbar, ActionMode.TYPE_FLOATING)
        mode?.invalidateContentRect()
        view.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        view.invalidate()
    }

    fun clear(): Boolean {
        if (selection == null) return false
        selection = null
        drag = null
        val previous = mode
        mode = null
        previous?.finish()
        view.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        view.invalidate()
        return true
    }

    fun copy(): Boolean {
        val text = selection?.text()?.takeIf { it.isNotEmpty() } ?: return false
        try {
            view.context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("Terminal selection", text))
        } catch (_: RuntimeException) {
            Toast.makeText(view.context, "Could not copy the selection", Toast.LENGTH_SHORT).show()
            return true
        }
        clear()
        return true
    }

    fun drawHighlight(canvas: Canvas) {
        val current = selection ?: return
        val cols = current.frame.columns
        paint.color = 0x805B438C.toInt()
        for (row in current.start / cols..current.end / cols) {
            val first = if (row == current.start / cols) current.start % cols else 0
            val last = if (row == current.end / cols) current.end % cols + 1 else cols
            canvas.drawRect((first * cellWidth).toFloat(), (row * cellHeight).toFloat(),
                (last * cellWidth).toFloat(), ((row + 1) * cellHeight).toFloat(), paint)
        }
    }

    fun drawHandles(canvas: Canvas) {
        val current = selection ?: return
        paint.color = 0xFFCFBCFF.toInt()
        for (handle in SelectionHandle.entries) {
            val anchor = anchor(current, handle)
            val center = handleCenter(anchor, handle)
            canvas.drawLine(anchor.x, anchor.y, center.x, center.y, paint)
            canvas.drawCircle(center.x, center.y, radius, paint)
        }
    }

    fun handleTouch(event: MotionEvent): Boolean {
        val current = selection ?: return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val handle = SelectionHandle.entries.minBy { distanceTo(current, it, event.x, event.y) }
            val hitRadius = 18f * density
            if (distanceTo(current, handle, event.x, event.y) > hitRadius * hitRadius) return false
            val anchor = anchor(current, handle)
            drag = Drag(handle, event.getPointerId(0), event.x - anchor.x, event.y - anchor.y)
            view.parent?.requestDisallowInterceptTouchEvent(true)
            mode?.hide(200)
            return true
        }
        val tracking = drag ?: return false
        val pointer = event.findPointerIndex(tracking.pointer)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && pointer >= 0) {
            val dx = if (tracking.handle == SelectionHandle.Start) cellWidth / 2f else -cellWidth / 2f
            val x = event.getX(pointer) - tracking.offsetX + dx
            val y = event.getY(pointer) - tracking.offsetY - cellHeight / 2f
            current.move(tracking.handle, cellAt(current.frame, x, y))
            toolbarAnchor.set(x.coerceIn(0f, view.width.toFloat()), y.coerceIn(0f, view.height.toFloat()))
            mode?.hide(200)
            view.invalidate()
        } else if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL ||
            event.actionMasked == MotionEvent.ACTION_POINTER_UP && pointer == event.actionIndex) {
            drag = null
            view.parent?.requestDisallowInterceptTouchEvent(false)
            mode?.invalidateContentRect()
        }
        return true
    }

    private fun cellAt(frame: TerminalFrame, x: Float, y: Float): Int {
        val col = ((x - view.paddingLeft) / cellWidth).toInt().coerceIn(0, frame.columns - 1)
        val row = ((y - view.paddingTop) / cellHeight).toInt().coerceIn(0, frame.rows - 1)
        return row * frame.columns + col
    }

    private fun anchor(current: TerminalSelection, handle: SelectionHandle): PointF {
        val cols = current.frame.columns
        val first = handle == SelectionHandle.Start
        val index = if (first) current.start else current.end
        val col = index % cols + if (first) 0 else 1
        return PointF(
            (view.paddingLeft + col * cellWidth).toFloat(),
            (view.paddingTop + (index / cols + 1) * cellHeight).toFloat(),
        )
    }

    private fun handleCenter(anchor: PointF, handle: SelectionHandle) = PointF(
        (anchor.x + if (handle == SelectionHandle.Start) -radius else radius)
            .coerceIn(radius, maxOf(radius, view.width - radius)),
        (anchor.y + radius / 2).coerceAtMost(view.height - radius),
    )

    private fun distanceTo(current: TerminalSelection, handle: SelectionHandle, x: Float, y: Float): Float {
        val center = handleCenter(anchor(current, handle), handle)
        val dx = center.x - x
        val dy = center.y - y
        return dx * dx + dy * dy
    }

    private val toolbar = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            menu.add(android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            return true
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = false
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = copy()

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            val x = toolbarAnchor.x.roundToInt()
            val y = toolbarAnchor.y.roundToInt()
            outRect.set(x, maxOf(0, y - cellHeight / 2), x + 1, minOf(view.height, y + cellHeight / 2))
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            if (this@TerminalSelectionOverlay.mode === mode) {
                this@TerminalSelectionOverlay.mode = null
                clear()
            }
        }
    }
}
