// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal enum class SettingsPage(val title: String) {
    Main("Settings"), Appearance("Appearance"), Terminal("Terminal"), Keyboard("Keyboard"),
    Shortcuts("Shortcut keys"), Sessions("Sessions"), Tools("Tools"), About("About Vireo"),
}

private class SettingsEntry(
    val page: SettingsPage,
    val icon: Int,
    val subtitle: String,
    val keywords: String,
)

private val settingsEntries = listOf(
    SettingsEntry(SettingsPage.Appearance, R.drawable.ic_settings, "Themes and Material You",
        "appearance theme light dark oled amoled black system material you dynamic colour color"),
    SettingsEntry(SettingsPage.Terminal, R.drawable.ic_terminal, "Shell, colors, font, size, cursor",
        "terminal shell bash sh mksh android font size text typeface colour color scheme solarized cursor block bar underline"),
    SettingsEntry(SettingsPage.Keyboard, R.drawable.ic_keyboard, "Default keyboard and shortcut keys",
        "keyboard default vireo android system shortcut keys accessory"),
    SettingsEntry(SettingsPage.Sessions, R.drawable.ic_sessions, "Background sessions and restoring tabs",
        "sessions background notification keep running restore tabs persistence"),
    SettingsEntry(SettingsPage.Tools, R.drawable.ic_terminal, "Install Git, Neovim, OpenSSH and other tools",
        "tools loam marketplace install remove less pager openssh ssh scp sftp ssh-keygen git neovim nvim vim editor curl fastfetch packages"),
    SettingsEntry(SettingsPage.About, R.drawable.ic_info, "Version, license and open source notices",
        "about version license licence open source notices gpl warranty source code privacy"),
)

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
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolbarIcon(R.drawable.ic_back, "Back", onBack)
            Text(page.title, Modifier.reveal(page, travel = 3.dp, duration = 160),
                style = MaterialTheme.typography.titleLarge)
        }
        key(page) {
            Column(
                Modifier.fillMaxWidth().weight(1f).reveal(page)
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
                        val matches = settingsEntries.filter { entry ->
                            terms.all { "${entry.page.title} ${entry.keywords}".contains(it, ignoreCase = true) }
                        }
                        matches.forEach { entry ->
                            SettingsLink(entry.icon, entry.page.title, entry.subtitle) {
                                focus.clearFocus()
                                onNavigate(entry.page)
                            }
                        }
                        if (matches.isEmpty()) {
                            Text("No matching settings", Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    SettingsPage.Appearance -> AppearanceSettings(workspace.appearance)
                    SettingsPage.Sessions -> SessionSettings(workspace)
                    SettingsPage.Terminal -> {
                        ShellSettings(workspace)
                        val size by workspace.terminalFontSize.collectAsState()
                        FontSizeCard(size, workspace::setTerminalFontSize)
                        TerminalAppearanceSettings(workspace.appearance)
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
                    SettingsPage.Tools -> ToolsSettings(LocalContext.current.vireo.marketplace)
                    SettingsPage.About -> AboutSettings()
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
            val slider = remember {
                SliderState(
                    value = size.toFloat(),
                    trackRange = TerminalFontSizes.first.toFloat()..TerminalFontSizes.last.toFloat(),
                    steps = TerminalFontSizes.last - TerminalFontSizes.first - 1,
                )
            }
            SideEffect { slider.value = size.toFloat() }
            Slider(state = slider, onValueChange = { onChange(it.roundToInt()) },
                modifier = Modifier.semantics { contentDescription = "Terminal font size" })
            TerminalPreview(size)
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

/** A component shipped in the APK and the license files for it under `assets/licenses`. */
private class Notice(val name: String, val license: String, val files: List<String>)

private val notices = listOf(
    Notice("Vireo", "GPL-3.0-only", listOf("LICENSE")),
    Notice("Loam", "GPL-3.0-only", listOf("LICENSE")),
    Notice("GNU Bash 5.3 and Readline", "GPL-3.0-or-later", listOf("LICENSE")),
    Notice("ncurses", "X11", listOf("ncurses-X11.txt")),
    Notice("libghostty-vt", "MIT", listOf("ghostty-MIT.txt")),
    Notice("Highway", "Apache-2.0 or BSD-3-Clause", listOf("highway-LICENSE.txt", "highway-BSD3.txt")),
    Notice("simdutf", "Apache-2.0 or MIT", listOf("simdutf-Apache.txt", "simdutf-MIT.txt")),
    Notice("uucode", "MIT", listOf("uucode-LICENSE.txt")),
    Notice("Wuffs", "Apache-2.0 or MIT", listOf("wuffs-LICENSE.txt", "wuffs-Apache.txt", "wuffs-MIT.txt")),
    Notice("Rust libc crate", "Apache-2.0 or MIT", listOf("libc-Apache.txt", "libc-MIT.txt")),
    Notice("JSch, JZlib and jBCrypt", "BSD-3-Clause and ISC",
        listOf("jsch/LICENSE.txt", "jsch/LICENSE.JZlib.txt", "jsch/LICENSE.jBCrypt.txt")),
    Notice("AndroidX, Jetpack Compose and Kotlin", "Apache-2.0", listOf("androidx-kotlin-Apache.txt")),
    Notice("Solarized color schemes", "MIT", listOf("solarized-MIT.txt")),
)

@Composable
private fun AboutSettings() {
    val context = LocalContext.current
    val version = remember {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }
    // Optional tools are listed too, since this version offers to download them.
    val allNotices = remember {
        notices + context.vireo.marketplace.catalog.splits.flatMap { split ->
            split.notices.map { Notice("${it.name} (optional tool)", it.license, it.files) }
        }
    }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Vireo $version", style = MaterialTheme.typography.titleMedium)
            Text(
                "Vireo is free software: you can redistribute it and modify it under the terms of the " +
                    "GNU General Public License, version 3. It comes with ABSOLUTELY NO WARRANTY.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text("Source code: github.com/Blacklarch/vireo", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Vireo has no accounts, analytics or crash reporting. Its data stays on this device and is " +
                    "excluded from Android backup and device transfer. Apart from what you run in a terminal, it " +
                    "connects only to the SSH hosts you choose and, when you install a tool, to its download server.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Text("Open source licenses", Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surface) {
        Column {
            allNotices.forEachIndexed { index, notice ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                val open = expanded == notice.name
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide license" else "Show license",
                        role = Role.Button) { expanded = if (open) null else notice.name }
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(notice.name, style = MaterialTheme.typography.bodyLarge)
                        Text(notice.license, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Glyph(R.drawable.ic_down, null, 20, Modifier.rotate(if (open) 180f else 0f))
                }
                if (open) {
                    val text = remember(notice) {
                        notice.files.joinToString("\n\n") { file ->
                            context.assets.open("licenses/$file").bufferedReader().use { it.readText() }.trimEnd()
                        }
                    }
                    Text(text, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
                }
            }
        }
    }
}
