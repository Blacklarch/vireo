// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class KeyboardKind { Vireo, System }

internal enum class AccessoryKey(val label: String, val title: String, val keyCode: Int) {
    Escape("Esc", "Escape", KeyEvent.KEYCODE_ESCAPE),
    Tab("Tab", "Tab", KeyEvent.KEYCODE_TAB),
    Interrupt("Ctrl+C", "Interrupt", KeyEvent.KEYCODE_UNKNOWN),
    Up("↑", "Up arrow", KeyEvent.KEYCODE_DPAD_UP),
    Down("↓", "Down arrow", KeyEvent.KEYCODE_DPAD_DOWN),
    Left("←", "Left arrow", KeyEvent.KEYCODE_DPAD_LEFT),
    Right("→", "Right arrow", KeyEvent.KEYCODE_DPAD_RIGHT),
    Home("Home", "Home", KeyEvent.KEYCODE_MOVE_HOME),
    End("End", "End", KeyEvent.KEYCODE_MOVE_END);

    fun input(modifiers: Int) = if (this == Interrupt) TerminalInput.Text("\u0003")
        else TerminalInput.Key(keyCode, modifiers)
}

@Composable
internal fun AccessoryRow(accessories: List<AccessoryKey>, active: Boolean, send: (TerminalInput) -> Unit) {
    if (accessories.isEmpty()) return
    KeyboardStrip {
        accessories.forEach { key ->
            StripKey(key.label, key.title, enabled = active) { send(key.input(0)) }
        }
    }
}

@Composable
internal fun TerminalKeyboard(
    accessories: List<AccessoryKey>,
    active: Boolean,
    keyHeight: Dp,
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
    val modifiers = (if (shift) 1 else 0) or (if (control) 2 else 0) or (if (alt) 4 else 0)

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

    Column(Modifier.fillMaxWidth().background(terminalBackground)) {
        KeyboardStrip {
            // Keep the keyboard switch and dismissal reachable even on the compact layout.
            StripKey("IME", "Use system keyboard", onClick = onSystemKeyboard)
            StripKey("↓", "Hide keyboard", onClick = onHide)
            StripKey("Ctrl", "Control", active, selected = control) { control = !control }
            StripKey("Alt", "Alt", active, selected = alt) { alt = !alt }
            accessories.forEach { key ->
                StripKey(key.label, key.title, enabled = active) { dispatch(key.input(modifiers)) }
            }
            StripKey("⋯", "Configure accessory keys", onClick = onConfigure)
        }

        val rows = when {
            !symbols -> letterRows
            moreSymbols -> extraSymbolRows
            else -> alternateRows
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            rows.forEachIndexed { index, row ->
                Row(
                    Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (index == 1) Box(Modifier.weight(0.5f))
                    if (index == 2) {
                        if (symbols) {
                            KeyCap(if (moreSymbols) "1/2" else "2/2", "Switch symbol page", keyHeight,
                                active, weight = 1.25f) { moreSymbols = !moreSymbols }
                        } else {
                            KeyCap("⇧", "Shift", keyHeight, active, weight = 1.25f,
                                selected = shift || caps, onLongClick = { caps = !caps; shift = false }) {
                                if (caps) caps = false else shift = !shift
                            }
                        }
                    }
                    row.forEachIndexed { position, char ->
                        val label = if (!symbols && (shift || caps)) char.uppercase() else char.toString()
                        val alternate = if (!symbols) alternateRows[index][position].toString() else null
                        KeyCap(label, "Type $label", keyHeight, active, alternate = alternate,
                            onLongClick = alternate?.let { symbol -> { write(symbol) } }) {
                            write(label)
                        }
                    }
                    if (index == 1) Box(Modifier.weight(0.5f))
                    if (index == 2) {
                        KeyCap("⌫", "Backspace", keyHeight, active, weight = 1.25f) {
                            dispatch(TerminalInput.Key(KeyEvent.KEYCODE_DEL, modifiers))
                        }
                    }
                }
            }
            Row(Modifier.widthIn(max = 720.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                KeyCap(if (symbols) "ABC" else "?123", if (symbols) "Letters" else "Symbols",
                    keyHeight, active, weight = 1.55f) { symbols = !symbols }
                KeyCap(",", "Type ,", keyHeight, active) { write(",") }
                KeyCap("", "Space", keyHeight, active, weight = 4.8f) { write(" ") }
                KeyCap(".", "Type .", keyHeight, active) { write(".") }
                KeyCap("↵", "Enter", keyHeight, active, weight = 1.65f, accent = true) {
                    dispatch(TerminalInput.Key(KeyEvent.KEYCODE_ENTER, modifiers))
                }
            }
        }
    }
}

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
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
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
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    KeyFace(label, description, Modifier.widthIn(min = 40.dp).height(40.dp), enabled, selected,
        onClick = onClick)
}

@Composable
private fun RowScope.KeyCap(
    label: String,
    description: String,
    height: Dp,
    enabled: Boolean,
    weight: Float = 1f,
    alternate: String? = null,
    accent: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    KeyFace(label, description, Modifier.weight(weight).height(height), enabled, selected || accent,
        alternate, onLongClick, onClick)
}

@Composable
private fun KeyFace(
    label: String,
    description: String,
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
    Box(
        modifier.alpha(if (enabled) 1f else 0.42f)
            .clip(RoundedCornerShape(8.dp)).background(background)
            .combinedClickable(enabled = enabled, role = Role.Button, onLongClickLabel = alternate?.let { "Type $it" },
                onLongClick = onLongClick, onClick = onClick)
            .semantics {
                contentDescription = description
                if (label == "⇧" || label == "Ctrl" || label == "Alt") {
                    stateDescription = if (emphasized) "On" else "Off"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = foreground, fontSize = if (label.length > 2) 12.sp else 16.sp, maxLines = 1,
            overflow = TextOverflow.Clip)
        if (alternate != null) {
            Text(alternate, Modifier.align(Alignment.TopEnd).padding(end = 3.dp),
                color = foreground.copy(alpha = 0.66f), fontSize = 9.sp, maxLines = 1)
        }
    }
}

@Composable
internal fun AccessorySettings(
    accessories: List<AccessoryKey>,
    onChange: (AccessoryKey, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Accessory keys") },
        text = {
            LazyColumn {
                items(AccessoryKey.entries.size) { index ->
                    val key = AccessoryKey.entries[index]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = key in accessories, onCheckedChange = { onChange(key, it) },
                            modifier = Modifier.semantics { contentDescription = key.title },
                        )
                        Text(key.title)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
