// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature

@Composable
internal fun TwoTerminalPanes(
    axis: PaneAxis,
    requestedFraction: Float,
    fold: FoldingFeature?,
    onResize: ((Float) -> Float) -> Unit,
    onResizeFinished: () -> Unit,
    modifier: Modifier,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val sideBySide = axis == PaneAxis.SideBySide
    val orientation = if (sideBySide) Orientation.Horizontal else Orientation.Vertical
    BoxWithConstraints(modifier.onGloballyPositioned { origin = it.positionInWindow() }) {
        val density = LocalDensity.current
        val hinge = fold?.let {
            with(density) {
                if (sideBySide) HingeGap((it.bounds.left - origin.x).toDp(), (it.bounds.right - origin.x).toDp())
                else HingeGap((it.bounds.top - origin.y).toDp(), (it.bounds.bottom - origin.y).toDp())
            }
        }
        val extent = if (sideBySide) maxWidth else maxHeight
        val gap = hinge?.takeIf { it.start > 0.dp && it.end < extent }
        val divider = if (gap == null) SplitDividerSize else gap.width.coerceAtLeast(8.dp)
        val available = (extent - divider).coerceAtLeast(1.dp)
        val minimum = minimumSplitFraction(axis, available)
        val limits = minimum..(1f - minimum)
        val fraction = if (gap == null) requestedFraction.coerceIn(limits)
            else ((gap.start - (divider - gap.width) / 2) / available).coerceIn(0.01f, 0.99f)
        val availablePx = with(density) { available.toPx() }

        @Composable
        fun Divider(modifier: Modifier) {
            if (gap != null) {
                Spacer(modifier)
            } else {
                SplitHandle(
                    orientation, fraction, limits, modifier,
                    onDrag = { delta ->
                        onResize { current -> (current.coerceIn(limits) + delta / availablePx).coerceIn(limits) }
                    },
                    onSet = { target ->
                        onResize { target.coerceIn(limits) }
                        onResizeFinished()
                    },
                    onDragFinished = onResizeFinished,
                )
            }
        }

        if (sideBySide) {
            Row(Modifier.fillMaxSize()) {
                first(Modifier.weight(fraction).fillMaxHeight())
                Divider(Modifier.width(divider).fillMaxHeight())
                second(Modifier.weight(1f - fraction).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                first(Modifier.weight(fraction).fillMaxWidth())
                Divider(Modifier.height(divider).fillMaxWidth())
                second(Modifier.weight(1f - fraction).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SplitHandle(
    orientation: Orientation,
    fraction: Float,
    limits: ClosedFloatingPointRange<Float>,
    modifier: Modifier,
    onDrag: (Float) -> Unit,
    onSet: (Float) -> Unit,
    onDragFinished: () -> Unit,
) {
    val horizontal = orientation == Orientation.Horizontal
    val draggableState = rememberDraggableState(onDrag)
    val grip = if (horizontal) Modifier.width(4.dp).height(32.dp) else Modifier.width(32.dp).height(4.dp)
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.semantics {
            contentDescription = "Resize split"
            progressBarRangeInfo = ProgressBarRangeInfo(fraction, limits)
            setProgress { fraction -> onSet(fraction); true }
        }.onKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
            val step = when (it.key) {
                if (horizontal) Key.DirectionLeft else Key.DirectionUp -> -0.05f
                if (horizontal) Key.DirectionRight else Key.DirectionDown -> 0.05f
                else -> return@onKeyEvent false
            }
            onSet(fraction + step)
            true
        }.onFocusChanged { focused = it.isFocused }.focusable()
            .draggable(draggableState, orientation, onDragStopped = { onDragFinished() }),
        contentAlignment = Alignment.Center,
    ) {
        Box(grip.background(
            if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape,
        ))
    }
}
