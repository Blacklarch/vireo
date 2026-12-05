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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

class MainActivity : ComponentActivity() {
    private val session by viewModels<TerminalSession>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent { VireoTheme { TerminalScreen(session) } }
    }
}

private val terminalBackground = Color(0xFF121018)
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
private fun TerminalScreen(session: TerminalSession, accessories: List<Accessory> = localAccessories) {
    val state by session.state.collectAsState()
    val inputWarning by session.inputWarning.collectAsState()
    var terminal by remember { mutableStateOf<TerminalView?>(null) }
    val active = state.status == SessionStatus.Active
    val padding = with(LocalDensity.current) { 12.dp.roundToPx() }

    Column(Modifier.fillMaxSize().background(terminalBackground)
        .windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Vireo",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Box(Modifier.weight(1f)) {
                SessionPill(state.status)
            }
            when (state.status) {
                SessionStatus.Active -> TextButton(onClick = { terminal?.showKeyboard() }) { Text("Keyboard") }
                SessionStatus.Ended, SessionStatus.Error -> FilledTonalButton(onClick = session::restart) {
                    Text("Restart")
                }
                SessionStatus.Starting -> Unit
            }
        }

        if (state.error != null || inputWarning) {
            Text(
                state.error ?: "Input is too large or the terminal is busy.",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.error,
            )
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { context ->
                TerminalView(context).apply {
                    setPadding(padding, padding, padding, padding)
                    onGrid = session::resize
                    onInput = session::send
                    requestFocus()
                    terminal = this
                }
            },
            update = { view ->
                if (view.active != active) {
                    view.active = active
                    view.invalidate()
                }
                view.frame = state.frame
            },
        )

        if (accessories.isNotEmpty()) {
            AccessoryRow(accessories, active, session::send)
        }
    }
}

@Composable
private fun SessionPill(status: SessionStatus) {
    val active = status == SessionStatus.Active
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(
                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            ))
            Text(
                when (status) {
                    SessionStatus.Starting -> "Starting"
                    SessionStatus.Active -> "Local shell"
                    SessionStatus.Ended -> "Shell ended"
                    SessionStatus.Error -> "Shell unavailable"
                },
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AccessoryRow(accessories: List<Accessory>, active: Boolean, send: (TerminalInput) -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        accessories.forEach { accessory ->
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
