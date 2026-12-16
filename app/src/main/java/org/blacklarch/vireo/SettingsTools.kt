// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Settings › Tools: install and remove the optional tools in Vireo's catalog. */
@Composable
internal fun ToolsSettings(marketplace: LoamMarketplace) {
    val context = LocalContext.current
    val states by marketplace.states.collectAsState()
    val missing by marketplace.missing.collectAsState()
    var allowed by remember { mutableStateOf(marketplace.installsAllowed()) }
    // The user may have changed the install permission, or Android a split, while Vireo was away.
    LifecycleResumeEffect(marketplace) {
        allowed = marketplace.installsAllowed()
        marketplace.refresh()
        onPauseOrDispose { }
    }
    val splits = marketplace.catalog.splits
    val host = splits.firstOrNull()?.let { Uri.parse(it.url).host }

    ToolsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Tools install into Vireo as optional parts of the app. Once installed, they work in Bash " +
                    "and in Android's shell.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                listOfNotNull(
                    host?.let { "Vireo downloads a tool from $it only when you install it, and checks it against the catalog built into this version." },
                    "Android asks you to confirm each change. If Play Protect blocks an install, Vireo does not work around it.",
                    if (Build.VERSION.SDK_INT >= 34) "Removing a tool restarts Vireo and closes local sessions."
                    else "Installing or removing a tool restarts Vireo and closes local sessions.",
                ).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (splits.isNotEmpty() && !allowed) {
                Text(
                    "To install tools, allow Vireo to install apps.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                FilledTonalButton(onClick = { context.startActivity(marketplace.installPermissionIntent()) }) {
                    Text("Allow installs")
                }
            }
        }
    }
    if (splits.isEmpty()) {
        Text("This build of Vireo has no optional tools.", Modifier.padding(4.dp),
            style = MaterialTheme.typography.bodyMedium)
    }
    if (missing.isNotEmpty()) {
        val titles = splits.filter { it.name in missing }.map { it.title }
        val names = if (titles.size > 1) titles.dropLast(1).joinToString(", ") + " and " + titles.last() else titles.single()
        Text(
            "Updating Vireo removed $names. Install ${if (titles.size > 1) "them" else "it"} again to get ${if (titles.size > 1) "them" else "it"} back.",
            Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    splits.forEach { split ->
        ToolCard(split, states[split.name] ?: ToolState.Available, allowed,
            onInstall = { marketplace.install(split.name) }, onRemove = { marketplace.remove(split.name) })
    }
}

@Composable
private fun ToolCard(
    split: LoamCatalog.Split,
    state: ToolState,
    allowed: Boolean,
    onInstall: () -> Unit,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    ToolsCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(split.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Version ${split.version} · ${Formatter.formatShortFileSize(context, split.size)} download",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when (state) {
                    ToolState.Available, is ToolState.Failed -> FilledTonalButton(onClick = onInstall, enabled = allowed) {
                        Text(if (state is ToolState.Failed) "Try again" else "Install")
                    }
                    ToolState.Installed -> OutlinedButton(onClick = onRemove) { Text("Remove") }
                    else -> Unit
                }
            }
            Text(split.summary, style = MaterialTheme.typography.bodyMedium)
            val status = when (state) {
                is ToolState.Downloading -> "Downloading ${(state.fraction * 100).toInt()}%"
                ToolState.Installing -> "Waiting for Android to install"
                ToolState.Removing -> "Waiting for Android to remove"
                // Variables such as VIMRUNTIME reach only sessions started after the install.
                ToolState.Installed -> if (split.env.isEmpty()) "Installed. Enter ${split.tool} in a terminal."
                else "Installed. Enter ${split.tool} in a new terminal tab. Tabs already open lack its settings."
                is ToolState.Failed -> state.message
                ToolState.Available -> null
            }
            if (state is ToolState.Downloading) {
                LinearProgressIndicator(progress = { state.fraction }, Modifier.fillMaxWidth())
            } else if (state == ToolState.Installing || state == ToolState.Removing) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            status?.let {
                Text(
                    it,
                    // Announce changes, but not every step of the download.
                    if (state is ToolState.Downloading) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state is ToolState.Failed) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ToolsCard(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surface) { content() }
}
