// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The optional tools this build of Vireo can install, generated at build time. Each one is a
 * feature split signed with Vireo's key; the SHA-256 here is what the download must match.
 */
internal class LoamCatalog(val splits: List<Split>) {
    class Split(
        val name: String,
        val title: String,
        val summary: String,
        val tool: String,
        val version: String,
        val url: String,
        val size: Long,
        val sha256: String,
        val notices: List<ToolNotice>,
        /** Environment variables for sessions, with paths relative to the split's unpacked data. */
        val env: Map<String, String> = emptyMap(),
    )

    /** A component in a split and its license files under `assets/licenses`. */
    class ToolNotice(val name: String, val license: String, val files: List<String>)

    companion object {
        fun load(context: Context): LoamCatalog = try {
            parse(context.assets.open("loam/catalog.json").bufferedReader().use { it.readText() })
        } catch (_: FileNotFoundException) {
            LoamCatalog(emptyList())
        }

        fun parse(text: String): LoamCatalog {
            fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
            fun JSONArray.strings() = (0 until length()).map { getString(it) }
            return LoamCatalog(JSONObject(text).getJSONArray("splits").objects().map { split ->
                Split(
                    name = split.getString("name"),
                    title = split.getString("title"),
                    summary = split.getString("summary"),
                    tool = split.getString("tool"),
                    version = split.getString("version"),
                    url = split.getString("url"),
                    size = split.getLong("size"),
                    sha256 = split.getString("sha256"),
                    notices = split.getJSONArray("notices").objects().map {
                        ToolNotice(it.getString("name"), it.getString("license"), it.getJSONArray("files").strings())
                    },
                    env = split.optJSONObject("env")?.let { env ->
                        env.keys().asSequence().associateWith { env.getString(it) }
                    }.orEmpty(),
                )
            })
        }
    }
}

internal sealed interface ToolState {
    data object Available : ToolState
    data class Downloading(val fraction: Float) : ToolState
    /** Handed to Android, which may be waiting for the user to confirm. */
    data object Installing : ToolState
    data object Installed : ToolState
    data object Removing : ToolState
    data class Failed(val message: String) : ToolState
}

/**
 * Installs and removes optional tools as feature splits of Vireo itself. Android asks the user to
 * confirm every change. Installing a split keeps Vireo running on Android 14 and newer; removing
 * one, and every change on older versions, restarts it. Updating Vireo with a base APK alone
 * drops installed splits, so the tools the user chose are remembered and offered again.
 */
internal class LoamMarketplace(private val context: Context, private val tools: LoamTools) {
    val catalog = LoamCatalog.load(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences = context.getSharedPreferences("loam", Context.MODE_PRIVATE)
    private val statesFlow = MutableStateFlow(catalog.splits.associate { it.name to settledState(it.name) })
    val states = statesFlow.asStateFlow()
    // A new process may follow an install that restarted Vireo, so record what is installed now.
    private val missingFlow = MutableStateFlow(run { remember(installedSplits()); missingTools() })
    /** Tools the user installed that are no longer installed, usually after a Vireo update. */
    val missing = missingFlow.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onStatus(intent)
    }

    init {
        ContextCompat.registerReceiver(context, receiver, IntentFilter(StatusAction), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** Whether the user lets Vireo install apps, which Android requires for tool splits. */
    fun installsAllowed() = context.packageManager.canRequestPackageInstalls()

    /** Android's page for letting Vireo install apps. */
    fun installPermissionIntent() =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** Rereads what is installed, for example when the Tools screen opens. */
    fun refresh() {
        statesFlow.update { current ->
            current.mapValues { (name, state) -> if (state.busy) state else settledState(name) }
        }
        missingFlow.value = missingTools()
    }

    fun install(name: String) {
        val split = catalog.splits.firstOrNull { it.name == name } ?: return
        if (!begin(name, ToolState.Downloading(0f))) return
        scope.launch {
            try {
                val apk = download(split)
                set(name, ToolState.Installing)
                commit(name, Install) { session ->
                    apk.inputStream().use { input ->
                        session.openWrite("$name.apk", 0, apk.length()).use { output ->
                            input.copyTo(output)
                            session.fsync(output)
                        }
                    }
                }
                apk.delete()
            } catch (error: Exception) {
                set(name, ToolState.Failed(error.message ?: "The install failed."))
            }
        }
    }

    fun remove(name: String) {
        if (!begin(name, ToolState.Removing)) return
        scope.launch {
            try {
                // Removal restarts Vireo, so forget the tool before Android acts. If the user
                // cancels, it is still installed and so still counts as chosen.
                forget(name)
                commit(name, Remove) { it.removeSplit(name) }
            } catch (error: Exception) {
                set(name, ToolState.Failed(error.message ?: "Removing the tool failed."))
            }
        }
    }

    /** Starts an operation unless one is already running for this tool. */
    private fun begin(name: String, state: ToolState): Boolean {
        var started = false
        statesFlow.update { current ->
            if (current[name]?.busy == true) current
            else current + (name to state).also { started = true }
        }
        return started
    }

    private fun download(split: LoamCatalog.Split): File {
        val dir = File(context.cacheDir, "loam-splits").apply { mkdirs() }
        val apk = File(dir, "${split.name}.apk")
        val connection = URL(split.url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        try {
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) throw IOException("The download failed with HTTP status $status.")
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            connection.inputStream.use { input ->
                apk.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        received += count
                        if (received > split.size) throw SecurityException("The download is larger than Vireo's catalog says.")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        set(split.name, ToolState.Downloading(received.toFloat() / split.size))
                    }
                }
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            if (received != split.size || sha256 != split.sha256) {
                throw SecurityException("The download does not match Vireo's catalog, so Vireo did not install it.")
            }
            return apk
        } catch (error: Exception) {
            apk.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun commit(name: String, action: String, write: (PackageInstaller.Session) -> Unit) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_INHERIT_EXISTING).apply {
            setAppPackageName(context.packageName)
            // Adding a split need not restart Vireo and close its sessions.
            if (action == Install && Build.VERSION.SDK_INT >= 34) setDontKillApp(true)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            write(session)
            val status = Intent(StatusAction).setPackage(context.packageName)
                .putExtra(ExtraSplit, name).putExtra(ExtraAction, action)
            // Mutable so that Android can add the result to this explicit broadcast.
            val pending = PendingIntent.getBroadcast(context, id, status,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(pending.intentSender)
        }
    }

    private fun onStatus(intent: Intent) {
        val name = intent.getStringExtra(ExtraSplit) ?: return
        val action = intent.getStringExtra(ExtraAction)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
                    context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> scope.launch {
                if (action == Install) remember(setOf(name))
                // Link the new tool's commands, or forget the removed one's.
                tools.reprepare()
                set(name, settledState(name))
                missingFlow.value = missingTools()
            }
            else -> {
                // A cancelled or failed removal leaves the tool installed and chosen.
                if (action == Remove) remember(installedSplits().intersect(setOf(name)))
                missingFlow.value = missingTools()
                // Declining Play Protect's prompt also reports "aborted", so check the reason.
                val cancelled = status == PackageInstaller.STATUS_FAILURE_ABORTED &&
                    message?.contains("VERIFICATION_FAILURE") != true
                set(name, if (cancelled) settledState(name) else ToolState.Failed(failureMessage(message)))
            }
        }
    }

    private fun failureMessage(message: String?) = when {
        message?.contains("VERIFICATION_FAILURE") == true ->
            "Google Play Protect, or another package verifier, stopped the install."
        message?.contains("SIGNATURES") == true || message?.contains("UPDATE_INCOMPATIBLE") == true ->
            "This tool was not built for this copy of Vireo."
        else -> "Android could not complete the change${message?.let { ": $it" } ?: "."}"
    }

    private fun installedSplits(): Set<String> =
        context.packageManager.getPackageInfo(context.packageName, 0).splitNames?.toSet().orEmpty()

    private fun settledState(name: String) =
        if (name in installedSplits()) ToolState.Installed else ToolState.Available

    /**
     * The tools the user chose, remembered so that Vireo can offer them again after an update
     * drops them. Installing a tool records it, and removing one forgets it.
     */
    private fun wanted(): Set<String> = preferences.getStringSet(WantedKey, emptySet()).orEmpty()

    private fun remember(names: Set<String>) {
        val stored = wanted()
        if (!stored.containsAll(names)) preferences.edit().putStringSet(WantedKey, stored + names).commit()
    }

    private fun forget(name: String) {
        preferences.edit().putStringSet(WantedKey, wanted() - name).commit()
    }

    private fun missingTools(): Set<String> =
        wanted().intersect(catalog.splits.map { it.name }.toSet()) - installedSplits()

    private fun set(name: String, state: ToolState) = statesFlow.update { it + (name to state) }

    private val ToolState.busy
        get() = this is ToolState.Downloading || this == ToolState.Installing || this == ToolState.Removing

    private companion object {
        const val StatusAction = "org.blacklarch.vireo.LOAM_STATUS"
        const val ExtraSplit = "split"
        const val ExtraAction = "action"
        const val WantedKey = "wanted"
        const val Install = "install"
        const val Remove = "remove"
    }
}
