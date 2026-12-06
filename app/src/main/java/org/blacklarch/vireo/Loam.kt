// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * The command-line tools Vireo runs through Loam. Android installs them as executables in the
 * app's native library directory, from the APK and from any tool splits; Loam links the active
 * versions into [Prepared.bin].
 */
internal class LoamTools(private val context: Context) {
    private val stateDir = File(context.noBackupFilesDir, "loam")
    private var prepared: Prepared? = null

    class Prepared(val bin: File, val certificates: File?, val bash: File?)

    /** Android moves this directory on every install, including when a split is added. */
    private val toolDir: File
        get() = File(context.packageManager.getApplicationInfo(context.packageName, 0).nativeLibraryDir)

    /** The Bash version this build ships, or null when it was built without Loam's tools. */
    val bundledBash: String? get() = installedTools()["bash"]

    /**
     * Readies the tools once per process: relinks them, because Android moves the app on every
     * update, and activates every installed tool. Returns null if Loam is missing or broken,
     * so local sessions fall back to Android's shell. Runs processes, so call it off the main thread.
     */
    @Synchronized
    fun prepare(): Prepared? {
        prepared?.let { return it }
        val tools = toolDir
        val cli = File(tools, "libloam_cli.so")
        if (!cli.isFile) return null
        return try {
            // Vireo writes nothing to the system log, so refresh's report of removed tools is dropped.
            run(tools, "refresh")
            installedTools(tools).forEach { (name, version) ->
                if (activeVersion(name) != version) run(tools, "activate", name, version)
            }
            val certificates = try {
                File(run(tools, "certificates").trim())
            } catch (_: IOException) {
                null
            }
            val bin = File(stateDir, "bin")
            Prepared(bin, certificates, File(bin, "bash").takeIf { it.exists() }).also { prepared = it }
        } catch (_: IOException) {
            null
        }
    }

    /** Prepares again, after a tool split was added or removed while Vireo kept running. */
    @Synchronized
    fun reprepare(): Prepared? {
        prepared = null
        return prepare()
    }

    /** Tool name to version, from files named libloam_NAME_VERSION.so. */
    fun installedTools(tools: File = toolDir): Map<String, String> =
        tools.list().orEmpty().mapNotNull { ToolFile.matchEntire(it) }
            .associate { it.groupValues[1] to it.groupValues[2] }

    fun activeVersion(name: String): String? =
        File(stateDir, "$name.active").takeIf { it.isFile }?.readText()?.trim()

    private fun run(tools: File, vararg args: String): String {
        val cli = File(tools, "libloam_cli.so")
        val process = ProcessBuilder(listOf(cli.path, tools.path, stateDir.path) + args)
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val status = process.waitFor()
        if (status != 0) throw IOException("loam ${args.joinToString(" ")} exited $status: ${output.trim()}")
        return output
    }

    private companion object {
        val ToolFile = Regex("libloam_([a-z][a-z0-9-]*)_([0-9]+(?:\\.[0-9]+)*)\\.so")
    }
}
