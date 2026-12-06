// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ConnectionsScreen(workspace: TerminalWorkspace, onExit: () -> Unit, modifier: Modifier = Modifier) {
    val profiles by workspace.sshProfiles.collectAsState()
    var creating by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var connectingId by rememberSaveable { mutableStateOf<String?>(null) }
    var forgettingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = profiles.firstOrNull { it.id == editingId }
    val connecting = profiles.firstOrNull { it.id == connectingId }
    val forgetting = profiles.firstOrNull { it.id == forgettingId }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolbarIcon(R.drawable.ic_back, "Back", onExit)
                Text("Connections", style = MaterialTheme.typography.titleLarge)
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (profiles.isEmpty()) item {
                    Text("Save an SSH host to open it in a terminal tab.", Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium)
                }
                items(profiles, key = { it.id }) { profile ->
                    ConnectionCard(profile, { connectingId = profile.id }, { editingId = profile.id })
                }
            }
        }
        FloatingActionButton(
            onClick = { creating = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) { Glyph(R.drawable.ic_add, "New SSH connection", 24) }
    }

    if (creating || editing != null) {
        ConnectionEditor(
            editing,
            onClose = { creating = false; editingId = null },
            onSave = { name, address, port, user ->
                workspace.saveSshHost(editing?.id, name, address, port, user).also { error ->
                    if (error == null) { creating = false; editingId = null }
                }
            },
            onForget = { editingId = null; forgettingId = editing?.id },
        )
    }
    if (connecting != null) {
        SshAuthDialog(connecting, onClose = { connectingId = null }) { credential ->
            val opened = workspace.connectSsh(connecting.id, credential)
            if (opened) {
                connectingId = null
                onExit()
            }
            opened
        }
    }
    if (forgetting != null) {
        AlertDialog(
            onDismissRequest = { forgettingId = null },
            title = { Text("Forget the saved host key?") },
            text = { Text("Vireo will ask you to verify the key for ${forgetting.address} on the next connection.") },
            dismissButton = { TextButton(onClick = { forgettingId = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = { workspace.forgetSshHostKey(forgetting.id); forgettingId = null }) {
                    Text("Forget key")
                }
            },
        )
    }
}

@Composable
private fun ConnectionCard(profile: SshProfile, onConnect: () -> Unit, onEdit: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Connect with SSH", onClick = onConnect)
                    .heightIn(min = 68.dp).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                        Glyph(R.drawable.ic_connection, null, 21)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(profile.name, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text("ssh://${profile.address}", style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Glyph(R.drawable.ic_forward, null, 20)
            }
            ToolbarIcon(R.drawable.ic_edit, "Edit ${profile.name}", onEdit)
        }
    }
}

@Composable
private fun ConnectionEditor(
    profile: SshProfile?,
    onClose: () -> Unit,
    onSave: (String, String, String, String) -> String?,
    onForget: () -> Unit,
) {
    var name by rememberSaveable(profile?.id) { mutableStateOf(profile?.name.orEmpty()) }
    var address by rememberSaveable(profile?.id) { mutableStateOf(profile?.host.orEmpty()) }
    var port by rememberSaveable(profile?.id) { mutableStateOf(profile?.port?.toString() ?: "22") }
    var user by rememberSaveable(profile?.id) { mutableStateOf(profile?.user.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (profile == null) "New SSH connection" else "Edit connection") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(48); error = null }, Modifier.fillMaxWidth(),
                    label = { Text("Connection name") }, singleLine = true)
                OutlinedTextField(address, { address = it.take(253); error = null }, Modifier.fillMaxWidth(),
                    label = { Text("Hostname or IP") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(port, { port = it.take(5); error = null }, Modifier.fillMaxWidth(),
                    label = { Text("Port") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(user, { user = it.take(64); error = null }, Modifier.fillMaxWidth(),
                    label = { Text("Username") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                if (profile?.fingerprint != null) {
                    TextButton(onClick = onForget) { Text("Forget saved host key") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { error = onSave(name, address, port, user) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
internal fun SshAuthDialog(profile: SshProfile, onClose: () -> Unit, onConnect: (SshCredential) -> Boolean) {
    var useKey by remember(profile.id) { mutableStateOf(false) }
    var secret by remember(profile.id, useKey) { mutableStateOf("") }
    var document by remember(profile.id) { mutableStateOf<Uri?>(null) }
    var error by remember(profile.id) { mutableStateOf<String?>(null) }
    var reading by remember(profile.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
        if (it != null) {
            document = it
            error = null
        }
    }
    val ready = !reading && if (useKey) document != null else secret.isNotEmpty()

    fun submit(credential: SshCredential) {
        secret = ""
        if (!onConnect(credential)) error = "This SSH host is no longer available."
    }

    fun connect() {
        if (!ready) return
        if (!useKey) {
            submit(SshCredential.Password(secret.encodeToByteArray()))
            return
        }
        val uri = checkNotNull(document)
        val passphrase = secret.takeIf { it.isNotEmpty() }?.encodeToByteArray()
        reading = true
        scope.launch {
            var credential: SshCredential.PrivateKey? = null
            var handedOff = false
            try {
                withContext(Dispatchers.IO) {
                    credential = SshCredential.PrivateKey(readSshKey(resolver, uri), passphrase)
                }
                submit(checkNotNull(credential))
                handedOff = true
            } catch (_: IOException) {
                error = "Vireo could not read this key. Choose a private key file up to 256 KB."
            } catch (_: SecurityException) {
                error = "Vireo lost access to this key. Choose it again."
            } finally {
                if (!handedOff) {
                    credential?.clear()
                    passphrase?.fill(0)
                }
                reading = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Connect to ${profile.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(profile.address, style = MaterialTheme.typography.bodyMedium)
                TextButton(enabled = !reading, onClick = { useKey = !useKey; error = null }) {
                    Text(if (useKey) "Use password" else "Use private key")
                }
                if (useKey) {
                    TextButton(enabled = !reading, onClick = { picker.launch("*/*") }) {
                        Text(if (document == null) "Choose key file" else "Change key file")
                    }
                }
                OutlinedTextField(
                    secret, { secret = it }, Modifier.fillMaxWidth(),
                    label = { Text(if (useKey) "Key passphrase (optional)" else "SSH password") },
                    enabled = !reading, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { connect() }),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = ready, onClick = ::connect) { Text("Connect") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

private fun readSshKey(resolver: ContentResolver, uri: Uri): ByteArray {
    val buffer = ByteArray(256 * 1024 + 1)
    try {
        val count = resolver.openInputStream(uri)?.use { stream ->
            var size = 0
            while (size < buffer.size) {
                val bytes = stream.read(buffer, size, buffer.size - size)
                if (bytes <= 0) break
                size += bytes
            }
            size
        } ?: throw IOException("Key unavailable")
        if (count == 0 || count == buffer.size) throw IOException("Invalid key size")
        return buffer.copyOf(count)
    } finally {
        buffer.fill(0)
    }
}
