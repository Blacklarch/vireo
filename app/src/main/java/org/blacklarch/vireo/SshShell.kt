// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.os.ParcelFileDescriptor
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import java.io.Closeable
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

internal class UnverifiedHost(val fingerprint: String) : IOException("Verify the SSH host key before connecting.")

internal class SshRequest(val profile: SshProfile, private val password: ByteArray) {
    @Volatile private var fingerprint = profile.fingerprint
    fun trust(key: String) { fingerprint = key }
    fun clearPassword() { password.fill(0) }

    fun open(grid: Grid, socket: ParcelFileDescriptor): SshShell {
        val keys = PinnedHostKey(fingerprint)
        val client = JSch().apply { hostKeyRepository = keys }
        val session = client.getSession(profile.user, profile.host, profile.port)
        var channel: ChannelShell? = null
        var source: Closeable? = null
        var destination: Closeable? = null
        var connected = false
        try {
            session.setConfig("StrictHostKeyChecking", "yes")
            session.setConfig("PreferredAuthentications", "password")
            session.setServerAliveInterval(15_000)
            session.setServerAliveCountMax(2)
            session.setPassword(password)
            session.connect(12_000)
            val shell = session.openChannel("shell") as ChannelShell
            channel = shell
            shell.setPty(true)
            shell.setPtyType("xterm-256color", grid.columns, grid.rows, grid.columns * grid.width, grid.rows * grid.height)
            val input = ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(socket.fileDescriptor))
            source = input
            shell.setInputStream(input)
            val output = ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(socket.fileDescriptor))
            destination = output
            shell.setOutputStream(output)
            shell.connect(12_000)
            connected = true
            return SshShell(session, shell, input, output)
        } catch (failure: JSchException) {
            val offered = keys.received
            if (offered != null && offered != fingerprint) {
                if (fingerprint == null) throw UnverifiedHost(offered)
                throw IOException("The SSH host key changed. Check the server fingerprint before reconnecting.")
            }
            val message = if (failure.message?.startsWith("Auth fail") == true) "SSH authentication failed."
                else failure.message ?: "Could not connect to the SSH host."
            throw IOException(message)
        } finally {
            if (keys.received == null || fingerprint != null) clearPassword()
            if (!connected) {
                channel?.disconnect()
                session.disconnect()
                runCatching { source?.close() }
                runCatching { destination?.close() }
            }
        }
    }
}

internal class SshShell(
    private val session: Session,
    private val channel: ChannelShell,
    private val source: Closeable,
    private val destination: Closeable,
) : Closeable {
    fun resize(grid: Grid) = channel.setPtySize(grid.columns, grid.rows, grid.columns * grid.width, grid.rows * grid.height)

    override fun close() {
        channel.disconnect()
        session.disconnect()
        runCatching { source.close() }
        runCatching { destination.close() }
    }
}

private class PinnedHostKey(private val expected: String?) : HostKeyRepository {
    var received: String? = null
        private set

    override fun check(host: String, key: ByteArray): Int {
        val hash = MessageDigest.getInstance("SHA-256").digest(key)
        val fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(hash)
        received = fingerprint
        return when {
            expected == null -> HostKeyRepository.NOT_INCLUDED
            expected == fingerprint -> HostKeyRepository.OK
            else -> HostKeyRepository.CHANGED
        }
    }

    override fun add(hostkey: HostKey, userinfo: UserInfo?) = Unit
    override fun remove(host: String, type: String) = Unit
    override fun remove(host: String, type: String, key: ByteArray) = Unit
    override fun getKnownHostsRepositoryID() = "Vireo SSH hosts"
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
}
