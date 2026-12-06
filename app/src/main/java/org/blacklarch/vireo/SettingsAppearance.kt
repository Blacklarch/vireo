// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AppearanceSettings(appearance: Appearance) {
    val mode by appearance.mode.collectAsState()
    val dynamic by appearance.dynamic.collectAsState()
    ChoiceCard("Theme", ThemeMode.entries, mode, { it.title }, appearance::setMode)
    SettingsCard {
        SwitchRow(
            "Material You colors",
            if (mode.supportsDynamic) "Use colors from your wallpaper instead of Vireo's lavender theme"
            else "Available with Follow system, Light, and Dark",
            dynamic && mode.supportsDynamic, appearance::setDynamic, enabled = mode.supportsDynamic,
        )
    }
}

@Composable
internal fun TerminalAppearanceSettings(appearance: Appearance) {
    val scheme by appearance.scheme.collectAsState()
    val cursor by appearance.cursor.collectAsState()
    val fontName by appearance.fontName.collectAsState()
    val context = LocalContext.current
    val coroutines = rememberCoroutineScope()
    var fontError by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Custom font"
        coroutines.launch {
            fontError = withContext(Dispatchers.IO) { appearance.importFont(uri, name.substringBeforeLast('.')) }
        }
    }

    ChoiceCard("Color scheme", TerminalScheme.entries, scheme, { it.title }, appearance::setScheme)
    SettingsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Font", style = MaterialTheme.typography.titleMedium)
            Text(fontName ?: "System monospace", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = {
                    fontError = null
                    picker.launch(arrayOf("font/ttf", "font/otf", "font/*", "application/x-font-ttf",
                        "application/x-font-otf", "application/octet-stream"))
                }) { Text("Import font") }
                if (fontName != null) TextButton(onClick = appearance::useSystemFont) { Text("Use system font") }
            }
            fontError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Text("Import a monospace .ttf or .otf file. Vireo keeps a private copy.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    ChoiceCard("Cursor", CursorShape.entries, cursor, { it.title }, appearance::setCursor)
}

@Composable
internal fun ShellSettings(workspace: TerminalWorkspace) {
    val kind by workspace.shellKind.collectAsState()
    if (workspace.bashAvailable) {
        ChoiceCard("Shell", ShellKind.entries, kind, { it.title }, workspace::setShell)
    }
    Text(
        if (workspace.bashAvailable) {
            "New and restarted sessions use this shell. In any session, enter sh for Android's shell or bash for Bash, and exit to return."
        } else {
            "This build of Vireo does not include Bash, so sessions use Android's shell."
        },
        Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun SessionSettings(workspace: TerminalWorkspace) {
    val keepAlive by workspace.keepAlive.collectAsState()
    val restore by workspace.restoreTabs.collectAsState()
    val context = LocalContext.current
    var notificationsAllowed by remember { mutableStateOf(notificationsAllowed(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAllowed = it
    }
    LaunchedEffect(keepAlive) { notificationsAllowed = notificationsAllowed(context) }
    SettingsCard {
        Column {
            SwitchRow(
                "Keep sessions running",
                "Shells keep running after you leave Vireo. A notification shows while sessions are open.",
                keepAlive, workspace::setKeepAlive,
            )
            if (keepAlive && !notificationsAllowed && Build.VERSION.SDK_INT >= 33) {
                Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    FilledTonalButton(onClick = { permission.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("Allow notification")
                    }
                }
            }
            SwitchRow(
                "Restore tabs",
                "Reopen your tabs, names and folders after Android stops Vireo. Running programs and output are not restored.",
                restore, workspace::setRestoreTabs,
            )
        }
    }
    Text(
        "Android can still stop Vireo when memory is low, after a force stop or on restart. " +
            "Programs that were running in a shell cannot be recovered.",
        Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

internal fun notificationsAllowed(context: android.content.Context) = Build.VERSION.SDK_INT < 33 ||
    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

@Composable
internal fun TerminalPreview(size: Int) {
    val colors = LocalTerminalColors.current
    val typeface = LocalTerminalTypeface.current
    fun ansi(index: Int) = Color(colors.ansi[index])
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = ansi(2))) { append("~/projects") }
        append(" \$ ls\n")
        withStyle(SpanStyle(color = ansi(4))) { append("src  docs  ") }
        append("README.md\n")
        withStyle(SpanStyle(color = ansi(1))) { append("error") }
        append(" ")
        withStyle(SpanStyle(color = ansi(3))) { append("warning") }
        append(" ")
        withStyle(SpanStyle(color = ansi(5))) { append("info") }
    }
    Surface(shape = RoundedCornerShape(10.dp), color = Color(colors.background)) {
        Text(
            text, Modifier.fillMaxWidth().padding(12.dp), color = Color(colors.foreground),
            fontFamily = FontFamily(typeface), fontSize = size.sp, lineHeight = (size + 5).sp,
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surface) { content() }
}

@Composable
private fun <T> ChoiceCard(title: String, options: List<T>, selected: T, label: (T) -> String, onChange: (T) -> Unit) {
    SettingsCard {
        Column(Modifier.selectableGroup()) {
            Text(title, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp),
                style = MaterialTheme.typography.titleMedium)
            options.forEach { option ->
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = option == selected, role = Role.RadioButton, onClick = { onChange(option) },
                    ).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = option == selected, onClick = null)
                    Text(label(option), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
