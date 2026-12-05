// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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

private data class Accessory(val label: String, val input: TerminalInput)

private val localAccessories = listOf(
    Accessory("Esc", TerminalInput.Key(KeyEvent.KEYCODE_ESCAPE)),
    Accessory("Tab", TerminalInput.Key(KeyEvent.KEYCODE_TAB)),
    Accessory("Ctrl+C", TerminalInput.Text("\u0003")),
    Accessory("↑", TerminalInput.Key(KeyEvent.KEYCODE_DPAD_UP)),
    Accessory("↓", TerminalInput.Key(KeyEvent.KEYCODE_DPAD_DOWN)),
    Accessory("←", TerminalInput.Key(KeyEvent.KEYCODE_DPAD_LEFT)),
    Accessory("→", TerminalInput.Key(KeyEvent.KEYCODE_DPAD_RIGHT)),
)

@Composable
internal fun AccessoryRow(active: Boolean, send: (TerminalInput) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        localAccessories.forEach { accessory ->
            Surface(
                onClick = { send(accessory.input) },
                enabled = active,
                shape = RoundedCornerShape(10.dp),
                color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                contentColor = if (active) MaterialTheme.colorScheme.onSecondaryContainer
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            ) {
                Box(
                    Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 34.dp).padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(accessory.label, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
