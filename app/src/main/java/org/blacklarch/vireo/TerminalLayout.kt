// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class PaneAxis { SideBySide, Stacked }

internal const val DefaultSplitFraction = 0.5f
internal val PaneMargin = 8.dp
internal val SplitDividerSize = 16.dp
internal val TerminalToolbarHeight = 56.dp

internal data class HingeGap(val start: Dp, val end: Dp) {
    val width get() = end - start
}

internal data class TerminalLayout(
    val wide: Boolean,
    val railWidth: Dp,
    val canExpandRail: Boolean,
    val leftOfHinge: Dp,
    val rightOfHinge: Dp,
    val hinge: HingeGap?,
    val splitAxes: Set<PaneAxis>,
) {
    val canSplit get() = splitAxes.isNotEmpty()

    // An opaque hinge leaves the larger usable panel for the single terminal and its controls.
    val useRightPanel get() = rightOfHinge > leftOfHinge
    val chromeLeft get() = if (hinge != null && useRightPanel) hinge.end else 0.dp
    val chromeRight get() = if (hinge != null && !useRightPanel) rightOfHinge + hinge.width else 0.dp

    fun axis(preferred: PaneAxis): PaneAxis? = preferred.takeIf { it in splitAxes } ?: splitAxes.firstOrNull()

    companion object {
        fun measure(
            width: Dp,
            height: Dp,
            showLabels: Boolean,
            separatingFold: HingeGap?,
            horizontalFold: HingeGap? = null,
            keyboardHeight: Dp = 0.dp,
        ): TerminalLayout {
            val wide = width >= 600.dp
            val hinge = separatingFold?.takeIf { it.start > 0.dp && it.end < width }
            val horizontal = horizontalFold?.takeIf { it.start > 0.dp && it.end < height }
            val canExpandRail = width >= 1000.dp && (hinge == null || hinge.start >= 544.dp)
            val rail = when {
                !wide -> 0.dp
                showLabels && canExpandRail -> 216.dp
                else -> 64.dp
            }
            val inside = hinge?.let {
                HingeGap((it.start - rail).coerceAtLeast(0.dp), (it.end - rail).coerceAtLeast(0.dp))
            }
            val contentWidth = width - rail
            val left = inside?.start ?: contentWidth
            val right = inside?.let { contentWidth - it.end } ?: 0.dp
            val terminalHeight = height - TerminalToolbarHeight - PaneMargin * 2 - keyboardHeight
            val axes = buildSet {
                if (wide && terminalHeight >= 222.dp) {
                    if (horizontal == null && if (inside == null) {
                            contentWidth >= minPaneSize(PaneAxis.SideBySide) * 2 + PaneMargin * 2 + SplitDividerSize
                        } else {
                            left >= minPaneSize(PaneAxis.SideBySide) + PaneMargin &&
                                right >= minPaneSize(PaneAxis.SideBySide) + PaneMargin
                        }
                    ) add(PaneAxis.SideBySide)

                    if (inside == null && if (horizontal == null) {
                            terminalHeight >= minPaneSize(PaneAxis.Stacked) * 2 + SplitDividerSize
                        } else {
                            horizontal.start - TerminalToolbarHeight - PaneMargin >= minPaneSize(PaneAxis.Stacked) &&
                                height - horizontal.end - PaneMargin - keyboardHeight >= minPaneSize(PaneAxis.Stacked)
                        }
                    ) add(PaneAxis.Stacked)
                }
            }
            return TerminalLayout(wide, rail, canExpandRail, left, right, inside, axes)
        }
    }
}

internal fun minPaneSize(axis: PaneAxis): Dp = when (axis) {
    PaneAxis.SideBySide -> 320.dp
    PaneAxis.Stacked -> 160.dp
}

internal fun minimumSplitFraction(axis: PaneAxis, available: Dp): Float =
    if (available > 0.dp) (minPaneSize(axis) / available).coerceAtMost(DefaultSplitFraction)
    else DefaultSplitFraction
