// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class SshProfile(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val user: String,
    val fingerprint: String? = null,
) {
    val address get() = "$user@" + (if (':' in host) "[$host]" else host) + (if (port == 22) "" else ":$port")
    fun sameHost(other: SshProfile) = host.equals(other.host, ignoreCase = true) && port == other.port
}

internal class SshStore(context: Context) {
    private val preferences = context.getSharedPreferences("ssh_hosts", Context.MODE_PRIVATE)

    fun read(): List<SshProfile> {
        val array = runCatching { JSONArray(preferences.getString("profiles", "[]")) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            runCatching {
                val item = array.getJSONObject(index)
                SshProfile(item.getString("id"), item.getString("name"), item.getString("host"), item.getInt("port"),
                    item.getString("user"), item.optString("fingerprint").ifEmpty { null })
            }.getOrNull()
        }
    }

    fun write(profiles: List<SshProfile>) {
        val array = JSONArray()
        profiles.forEach {
            array.put(JSONObject().put("id", it.id).put("name", it.name).put("host", it.host)
                .put("port", it.port).put("user", it.user).put("fingerprint", it.fingerprint))
        }
        preferences.edit().putString("profiles", array.toString()).apply()
    }

    fun profile(previous: SshProfile?, name: String, host: String, port: String, user: String): Result<SshProfile> = runCatching {
        val address = host.trim().removeSurrounding("[", "]")
        val number = port.trim().toIntOrNull()
        val login = user.trim()
        require(name.isNotBlank()) { "Enter a connection name." }
        require(address.isNotEmpty() && address.none { it.isWhitespace() || it.isISOControl() || it in "/@?#[]" }) {
            "Enter a hostname or IP address."
        }
        require(number != null && number in 1..65535) { "Enter a port from 1 to 65535." }
        require(login.isNotEmpty() && login.none { it.isWhitespace() || it.isISOControl() }) {
            "Enter an SSH username."
        }
        SshProfile(previous?.id ?: UUID.randomUUID().toString(), name.trim(), address, number, login).let {
            it.copy(fingerprint = previous?.takeIf(it::sameHost)?.fingerprint)
        }
    }
}
