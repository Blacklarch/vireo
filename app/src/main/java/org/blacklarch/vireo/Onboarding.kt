// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal fun needsOnboarding(context: Context) =
    !context.getSharedPreferences("onboarding", Context.MODE_PRIVATE).getBoolean("done", false)

private fun finishOnboarding(context: Context) {
    context.getSharedPreferences("onboarding", Context.MODE_PRIVATE).edit().putBoolean("done", true).apply()
}

/** A short, skippable first-launch welcome. The terminal is already running behind it. */
@Composable
internal fun Onboarding(workspace: TerminalWorkspace, onDone: () -> Unit) {
    val context = LocalContext.current
    val keyboard by workspace.defaultKeyboard.collectAsState()
    val keepAlive by workspace.keepAlive.collectAsState()
    var keyboardChoice by remember { mutableStateOf(keyboard) }
    var keepChoice by remember { mutableStateOf(keepAlive) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        finishOnboarding(context)
        onDone()
    }

    fun done(apply: Boolean) {
        if (apply) {
            workspace.setDefaultKeyboard(keyboardChoice)
            workspace.setKeepAlive(keepChoice)
        }
        if (apply && keepChoice && !notificationsAllowed(context) && Build.VERSION.SDK_INT >= 33) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            finishOnboarding(context)
            onDone()
        }
    }

    AlertDialog(
        onDismissRequest = { done(false) },
        icon = { VireoMark(40) },
        title = { Text("Welcome to Vireo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Your terminal is ready. It runs Android's own shell inside this app, with no root, " +
                    "account or setup needed.", style = MaterialTheme.typography.bodyMedium)
                Text("Keyboard", style = MaterialTheme.typography.titleSmall)
                Column(Modifier.selectableGroup()) {
                    listOf(
                        KeyboardKind.System to "Your Android keyboard, with a row of terminal keys",
                        KeyboardKind.Vireo to "Vireo's keyboard, with Ctrl, Alt and symbols built in",
                    ).forEach { (kind, description) ->
                        Row(
                            Modifier.fillMaxWidth().selectable(kind == keyboardChoice, role = Role.RadioButton,
                                onClick = { keyboardChoice = kind }).heightIn(min = 48.dp).padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(kind == keyboardChoice, onClick = null)
                            Text(description, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().toggleable(keepChoice, role = Role.Switch, onValueChange = { keepChoice = it })
                        .heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Keep sessions running", style = MaterialTheme.typography.titleSmall)
                        Text("Shells keep running after you leave Vireo, with a notification while they're open.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(keepChoice, onCheckedChange = null)
                }
                Text("You can change these any time in Settings.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { done(true) }) { Text("Start") } },
        dismissButton = { TextButton(onClick = { done(false) }) { Text("Skip") } },
    )
}
