// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.view.KeyEvent
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class KeyboardKind(val title: String) {
    Vireo("Vireo keyboard"), System("Android system keyboard"),
}

internal enum class AccessoryKey(val label: String, val title: String, private val keyCode: Int = KeyEvent.KEYCODE_UNKNOWN) {
    Control("Ctrl", "Control"),
    Alt("Alt", "Alt"),
    Escape("Esc", "Escape", KeyEvent.KEYCODE_ESCAPE),
    Tab("Tab", "Tab", KeyEvent.KEYCODE_TAB),
    Interrupt("Ctrl+C", "Interrupt", KeyEvent.KEYCODE_UNKNOWN),
    Up("↑", "Up arrow", KeyEvent.KEYCODE_DPAD_UP),
    Down("↓", "Down arrow", KeyEvent.KEYCODE_DPAD_DOWN),
    Left("←", "Left arrow", KeyEvent.KEYCODE_DPAD_LEFT),
    Right("→", "Right arrow", KeyEvent.KEYCODE_DPAD_RIGHT),
    Home("Home", "Home", KeyEvent.KEYCODE_MOVE_HOME),
    End("End", "End", KeyEvent.KEYCODE_MOVE_END);

    val vireoOnly get() = this == Control || this == Alt

    fun input(modifiers: Int) = if (this == Interrupt) TerminalInput.Text("\u0003")
        else TerminalInput.Key(keyCode, modifiers)
}

/** Key and strip sizes. Large screens get taller keys that span more of the width, like a tablet keyboard. */
internal data class KeyboardMetrics(val keyHeight: Dp, val large: Boolean) {
    val stripKeyHeight get() = if (large) 48.dp else 40.dp
    // With the 4dp gap this gives phone strip keys a 48dp-wide touch target.
    val stripKeyWidth get() = if (large) 56.dp else 44.dp
    val rowMaxWidth get() = if (large) 1120.dp else 720.dp
    val gap get() = if (large) 6.dp else 4.dp
    val letterSize get() = if (large) 21.sp else 16.sp
    val labelSize get() = if (large) 15.sp else 12.sp

    // Strip (key + 6dp padding + 1dp divider), four key rows with three gaps, and 10dp of keyboard padding.
    val totalHeight get() = keyHeight * 4 + stripKeyHeight + 7.dp + gap * 3 + 10.dp
    val stripHeight get() = stripKeyHeight + 7.dp

    companion object {
        fun forWindow(width: Dp, height: Dp): KeyboardMetrics {
            val large = width >= 600.dp && height >= 480.dp
            val key = if (large) (height * 0.072f).coerceIn(48.dp, 64.dp)
                else ((height - 160.dp) / 4).coerceIn(25.dp, 48.dp)
            return KeyboardMetrics(key, large)
        }
    }
}

// Key sizes are fixed, so labels follow the system font size only up to this limit; beyond it
// a key's corner symbol would overlap its letter. Android's own keyboards behave the same way.
private const val KeyFontScaleLimit = 1.3f

@Composable
private fun KeyboardFontScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(KeyFontScaleLimit)),
        content = content,
    )
}

@Composable
internal fun AccessoryRow(
    accessories: List<AccessoryKey>,
    active: Boolean,
    metrics: KeyboardMetrics,
    send: (TerminalInput) -> Unit,
) = KeyboardFontScale { AccessoryRowContent(accessories, active, metrics, send) }

@Composable
internal fun TerminalKeyboard(
    accessories: List<AccessoryKey>,
    active: Boolean,
    metrics: KeyboardMetrics,
    send: (TerminalInput) -> Unit,
    onSystemKeyboard: () -> Unit,
    onHide: () -> Unit,
    onConfigure: () -> Unit,
) = KeyboardFontScale {
    TerminalKeyboardContent(accessories, active, metrics, send, onSystemKeyboard, onHide, onConfigure)
}

@Composable
private fun AccessoryRowContent(
    accessories: List<AccessoryKey>,
    active: Boolean,
    metrics: KeyboardMetrics,
    send: (TerminalInput) -> Unit,
) {
    val keys = accessories.filterNot { it.vireoOnly }
    if (keys.isEmpty()) return
    KeyboardStrip {
        keys.forEach { key ->
            StripKey(key.label, key.title, metrics, enabled = active) { send(key.input(0)) }
        }
    }
}

@Composable
private fun TerminalKeyboardContent(
    accessories: List<AccessoryKey>,
    active: Boolean,
    metrics: KeyboardMetrics,
    send: (TerminalInput) -> Unit,
    onSystemKeyboard: () -> Unit,
    onHide: () -> Unit,
    onConfigure: () -> Unit,
) {
    var symbols by rememberSaveable { mutableStateOf(false) }
    var moreSymbols by rememberSaveable { mutableStateOf(false) }
    var shift by rememberSaveable { mutableStateOf(false) }
    var caps by rememberSaveable { mutableStateOf(false) }
    var control by rememberSaveable { mutableStateOf(false) }
    var alt by rememberSaveable { mutableStateOf(false) }
    val gap = metrics.gap
    fun modifiers() = (if (shift) 1 else 0) or (if (control) 2 else 0) or (if (alt) 4 else 0)

    fun dispatch(input: TerminalInput) {
        send(input)
        control = false
        alt = false
        shift = false
    }

    fun write(label: String) {
        val character = if (control) controlText(label.single()) ?: label else label
        dispatch(TerminalInput.Text(if (alt) "\u001b$character" else character))
    }

    Column(Modifier.fillMaxWidth()) {
        KeyboardStrip {
            // Keep the keyboard switch and dismissal reachable even on the compact layout.
            StripKey("IME", "Use system keyboard", metrics, onClick = onSystemKeyboard)
            StripKey("↓", "Hide keyboard", metrics, onClick = onHide)
            accessories.forEach { key ->
                when (key) {
                    AccessoryKey.Control -> StripKey(key.label, key.title, metrics, active, selected = control) {
                        control = !control
                    }
                    AccessoryKey.Alt -> StripKey(key.label, key.title, metrics, active, selected = alt) { alt = !alt }
                    else -> StripKey(key.label, key.title, metrics, enabled = active) { dispatch(key.input(modifiers())) }
                }
            }
            StripKey("⋯", "Configure accessory keys", metrics, onClick = onConfigure)
        }

        val rows = when {
            !symbols -> letterRows
            moreSymbols -> extraSymbolRows
            else -> alternateRows
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(gap),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            rows.forEachIndexed { index, row ->
                Row(
                    Modifier.widthIn(max = metrics.rowMaxWidth).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    if (index == 1) Box(Modifier.weight(0.5f))
                    if (index == 2) {
                        if (symbols) {
                            KeyCap(if (moreSymbols) "1/2" else "2/2", "Switch symbol page", metrics,
                                active, weight = 1.25f) { moreSymbols = !moreSymbols }
                        } else {
                            KeyCap("⇧", "Shift", metrics, active, weight = 1.25f,
                                selected = shift || caps, onLongClick = { caps = !caps; shift = false }) {
                                if (caps) caps = false else shift = !shift
                            }
                        }
                    }
                    row.forEachIndexed { position, char ->
                        val label = if (!symbols && (shift || caps)) char.uppercase() else char.toString()
                        val alternate = if (!symbols) alternateRows[index][position].toString() else null
                        KeyCap(label, "Type $label", metrics, active, alternate = alternate,
                            onLongClick = alternate?.let { symbol -> { write(symbol) } }) {
                            write(if (!symbols && (shift || caps)) char.uppercase() else char.toString())
                        }
                    }
                    if (index == 1) Box(Modifier.weight(0.5f))
                    if (index == 2) {
                        KeyCap("⌫", "Backspace", metrics, active, weight = 1.25f) {
                            dispatch(TerminalInput.Key(KeyEvent.KEYCODE_DEL, modifiers()))
                        }
                    }
                }
            }
            Row(Modifier.widthIn(max = metrics.rowMaxWidth).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                KeyCap(if (symbols) "ABC" else "?123", if (symbols) "Letters" else "Symbols",
                    metrics, active, weight = 1.55f) { symbols = !symbols }
                KeyCap(",", "Type ,", metrics, active) { write(",") }
                KeyCap("", "Space", metrics, active, weight = 4.8f) { write(" ") }
                KeyCap(".", "Type .", metrics, active) { write(".") }
                KeyCap("↵", "Enter", metrics, active, weight = 1.65f, accent = true) {
                    dispatch(TerminalInput.Key(KeyEvent.KEYCODE_ENTER, modifiers()))
                }
            }
        }
    }
}

private val symbolKeys = setOf("↵", "⌫", "⇧")
private val letterRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val alternateRows = listOf("1234567890", "@#_&-+()/", "*\"':;!?")
private val extraSymbolRows = listOf("~`|\\[]{}<>", "=$%^£€¥•§", "…×÷°©®±")

internal fun controlText(char: Char): String? {
    val control = when (val upper = char.uppercaseChar()) {
        in 'A'..'Z' -> upper.code - '@'.code
        ' ', '@', '2' -> 0
        '[', '3' -> 27
        '\\', '4' -> 28
        ']', '5' -> 29
        '^', '6' -> 30
        '_', '-', '7' -> 31
        '?', '8' -> 127
        else -> return null
    }
    return control.toChar().toString()
}

@Composable
private fun KeyboardStrip(content: @Composable RowScope.() -> Unit) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

@Composable
private fun StripKey(
    label: String,
    description: String,
    metrics: KeyboardMetrics,
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    KeyFace(label, description, metrics,
        Modifier.widthIn(min = metrics.stripKeyWidth).height(metrics.stripKeyHeight), enabled, selected,
        onClick = onClick)
}

@Composable
private fun RowScope.KeyCap(
    label: String,
    description: String,
    metrics: KeyboardMetrics,
    enabled: Boolean,
    weight: Float = 1f,
    alternate: String? = null,
    accent: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    KeyFace(label, description, metrics, Modifier.weight(weight).height(metrics.keyHeight), enabled,
        selected || accent, alternate, onLongClick, onClick)
}

@Composable
private fun KeyFace(
    label: String,
    description: String,
    metrics: KeyboardMetrics,
    modifier: Modifier,
    enabled: Boolean,
    emphasized: Boolean,
    alternate: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background = if (emphasized) colors.primary else colors.secondaryContainer
    val foreground = if (emphasized) colors.onPrimary else colors.onSecondaryContainer
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressedBackground = lerp(background, foreground, 0.32f)
    val focusedBackground = lerp(background, foreground, 0.16f)
    Box(
        modifier.alpha(if (enabled) 1f else 0.42f)
            .clip(RoundedCornerShape(if (metrics.large) 10.dp else 8.dp))
            .drawBehind {
                drawRect(when {
                    pressed -> pressedBackground
                    focused -> focusedBackground
                    else -> background
                })
            }
            .combinedClickable(
                interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button,
                onLongClickLabel = alternate?.let { "Type $it" }, onLongClick = onLongClick, onClick = onClick,
            )
            .semantics {
                contentDescription = description
                if (label == "⇧" || label == "Ctrl" || label == "Alt") {
                    stateDescription = if (emphasized) "On" else "Off"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, Modifier.padding(horizontal = 6.dp), color = foreground,
            fontSize = when {
                label.length > 2 -> metrics.labelSize
                label in symbolKeys -> metrics.letterSize * 1.35f
                else -> metrics.letterSize
            }, maxLines = 1,
            overflow = TextOverflow.Clip)
        if (alternate != null) {
            Text(alternate, Modifier.align(Alignment.TopEnd).padding(end = if (metrics.large) 6.dp else 3.dp,
                top = if (metrics.large) 3.dp else 0.dp),
                color = foreground.copy(alpha = 0.66f), fontSize = if (metrics.large) 12.sp else 9.sp, maxLines = 1)
        }
    }
}
