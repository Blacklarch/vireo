// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {
    private val workspace by viewModels<TerminalWorkspace>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val folds = WindowInfoTracker.getOrCreate(this).windowLayoutInfo(this).map { layout ->
            layout.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull { it.isSeparating }
        }
        setContent {
            val fold by folds.collectAsState(initial = null)
            VireoTheme { WorkspaceScreen(workspace, fold) }
        }
    }
}

internal val terminalBackground = Color(0xFF121018)
private val terminalTheme = darkColorScheme(
    primary = Color(0xFFCFBCFF),
    onPrimary = Color(0xFF372661),
    secondaryContainer = Color(0xFF322947),
    onSecondaryContainer = Color(0xFFE9DDFF),
    surface = Color(0xFF1D1926),
    onSurface = Color(0xFFE6E0F2),
    background = terminalBackground,
)

@Composable
private fun VireoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = terminalTheme, motionScheme = MotionScheme.expressive(), content = content)
}
