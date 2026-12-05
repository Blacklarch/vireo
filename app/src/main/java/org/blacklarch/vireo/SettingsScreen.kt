// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal enum class SettingsPage(val title: String) {
    Main("Settings"), Terminal("Terminal"), Keyboard("Keyboard"), Shortcuts("Shortcut keys"),
}

@Composable
internal fun SettingsScreen(
    page: SettingsPage,
    workspace: TerminalWorkspace,
    onNavigate: (SettingsPage) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarIcon(R.drawable.ic_back, "Back", onBack)
            Text(page.title, style = MaterialTheme.typography.titleLarge)
        }
        key(page) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth().weight(1f)
                    .verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (page) {
                    SettingsPage.Main -> {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Search settings") },
                            leadingIcon = { Glyph(R.drawable.ic_search, null, 20) },
                            trailingIcon = if (query.isEmpty()) null else {
                                { ToolbarIcon(R.drawable.ic_close, "Clear search") { query = "" } }
                            },
                            singleLine = true,
                            shape = CircleShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedBorderColor = MaterialTheme.colorScheme.surface,
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        )
                        val terms = query.trim().split(Regex("\\s+"))
                        val terminalMatch = terms.all { "terminal font size text".contains(it, ignoreCase = true) }
                        val keyboardMatch = terms.all {
                            "keyboard default vireo android system shortcut keys accessory".contains(it, ignoreCase = true)
                        }
                        if (terminalMatch) {
                            SettingsLink(R.drawable.ic_terminal, "Terminal", "Font size") {
                                focus.clearFocus()
                                onNavigate(SettingsPage.Terminal)
                            }
                        }
                        if (keyboardMatch) {
                            SettingsLink(R.drawable.ic_keyboard, "Keyboard", "Default keyboard and shortcut keys") {
                                focus.clearFocus()
                                onNavigate(SettingsPage.Keyboard)
                            }
                        }
                        if (!terminalMatch && !keyboardMatch) {
                            Text("No matching settings", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    SettingsPage.Terminal -> {
                        val size by workspace.terminalFontSize.collectAsState()
                        FontSizeCard(size, workspace::setTerminalFontSize)
                    }
                    SettingsPage.Keyboard -> {
                        val selected by workspace.defaultKeyboard.collectAsState()
                        DefaultKeyboardCard(selected, workspace::setDefaultKeyboard)
                        SettingsLink(R.drawable.ic_keyboard, "Shortcut keys", "Choose which keys appear above the keyboard") {
                            onNavigate(SettingsPage.Shortcuts)
                        }
                    }
                    SettingsPage.Shortcuts -> {
                        val selected by workspace.accessories.collectAsState()
                        ShortcutKeysCard(selected, workspace::setAccessory)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsLink(icon: Int, title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            Modifier.heightIn(min = 64.dp).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.primary,
            ) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { Glyph(icon, null, 20) }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Glyph(R.drawable.ic_forward, null, 20)
        }
    }
}

@Composable
private fun FontSizeCard(size: Int, onChange: (Int) -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Font size", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("$size sp", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
            Slider(
                value = size.toFloat(),
                onValueChange = { onChange(it.roundToInt()) },
                valueRange = TerminalFontSizes.first.toFloat()..TerminalFontSizes.last.toFloat(),
                steps = TerminalFontSizes.last - TerminalFontSizes.first - 1,
                modifier = Modifier.semantics { contentDescription = "Terminal font size" },
            )
            Surface(shape = RoundedCornerShape(10.dp), color = terminalBackground) {
                Text(
                    "\$ echo Vireo\nVireo",
                    Modifier.fillMaxWidth().padding(12.dp),
                    fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = (size + 5).sp,
                )
            }
        }
    }
}

@Composable
private fun DefaultKeyboardCard(selected: KeyboardKind, onChange: (KeyboardKind) -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surface) {
        Column(Modifier.selectableGroup()) {
            Text("Default keyboard", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp),
                style = MaterialTheme.typography.titleMedium)
            KeyboardKind.entries.forEach { kind ->
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = kind == selected, role = Role.RadioButton, onClick = { onChange(kind) },
                    ).heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = kind == selected, onClick = null)
                    Text(kind.title, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun ShortcutKeysCard(selected: List<AccessoryKey>, onChange: (AccessoryKey, Boolean) -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surface) {
        Column {
            AccessoryKey.entries.forEachIndexed { index, key ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                Row(
                    Modifier.fillMaxWidth().toggleable(value = key in selected, role = Role.Switch,
                        onValueChange = { onChange(key, it) }).heightIn(min = 62.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        modifier = Modifier.widthIn(min = 42.dp),
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Box(Modifier.padding(horizontal = 6.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                            Text(key.label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (key == AccessoryKey.Tab) "Tab key" else key.title,
                            style = MaterialTheme.typography.bodyLarge)
                        if (key.vireoOnly) Text("Vireo keyboard", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = key in selected, onCheckedChange = null)
                }
            }
        }
    }
}
