// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal data class HingeGap(val start: Dp, val end: Dp) {
    val width get() = end - start
}

internal data class TerminalLayout(
    val wide: Boolean,
    val railWidth: Dp,
    val canSplit: Boolean,
    val canExpandRail: Boolean,
    val leftOfHinge: Dp,
    val rightOfHinge: Dp,
    val hinge: HingeGap?,
) {
    // On dual displays the single terminal uses the larger usable panel.
    val useRightPanel get() = rightOfHinge > leftOfHinge
    val chromeLeft get() = if (hinge != null && useRightPanel) hinge.end else 0.dp
    val chromeRight get() = if (hinge != null && !useRightPanel) rightOfHinge + hinge.width else 0.dp

    companion object {
        fun measure(width: Dp, height: Dp, showLabels: Boolean, separatingFold: HingeGap?): TerminalLayout {
            val wide = width >= 600.dp
            val hinge = separatingFold?.takeIf { it.start > 0.dp && it.end < width }
            val canExpandRail = width >= 1000.dp && (hinge == null || hinge.start >= 544.dp)
            val rail = when {
                !wide -> 0.dp
                showLabels && canExpandRail -> 216.dp
                else -> 64.dp
            }
            val inside = hinge?.let { HingeGap((it.start - rail).coerceAtLeast(0.dp), (it.end - rail).coerceAtLeast(0.dp)) }
            val contentWidth = width - rail
            val left = inside?.start ?: contentWidth
            val right = inside?.let { contentWidth - it.end } ?: 0.dp
            val fits = if (inside == null) contentWidth >= 664.dp else left >= 328.dp && right >= 328.dp
            return TerminalLayout(wide, rail, wide && height >= 310.dp && fits, canExpandRail, left, right, inside)
        }
    }
}
