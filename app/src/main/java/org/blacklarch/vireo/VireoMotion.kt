// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Animate the rendered layer. Terminal surfaces get their final size and focus immediately,
 * so an animation never creates a second PTY view or sends intermediate window sizes.
 */
@Composable
internal fun Modifier.reveal(destination: Any?, travel: Dp = 8.dp, duration: Int = 220): Modifier {
    val motion = remember(destination) { Animatable(0f) }
    val distance = with(LocalDensity.current) { travel.toPx() }
    LaunchedEffect(motion) {
        motion.animateTo(1f, tween(durationMillis = duration, easing = LinearOutSlowInEasing))
    }
    return graphicsLayer {
        alpha = 0.3f + motion.value * 0.7f
        translationY = (1f - motion.value) * distance
    }
}
