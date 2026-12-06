// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * The command-line tools Vireo ships through Loam. Android installs them as executables in the
 * app's native library directory; Loam links the active versions into [Prepared.bin].
 */
internal class LoamTools(context: Context) {
    private val toolDir = File(context.applicationInfo.nativeLibraryDir)
    private val stateDir = File(context.noBackupFilesDir, "loam")
    private val cli = File(toolDir, "libloam_cli.so")
    private var prepared: Prepared? = null

    class Prepared(val bin: File, val certificates: File?, val bash: File?)

    /** The Bash version this build ships, or null when it was built without Loam's tools. */
    val bundledBash: String? get() = bundledVersion("bash")

    /**
     * Readies the tools once per process: relinks them, because Android moves the app on every
     * update, and activates the bundled Bash. Returns null if the tools are missing or broken,
     * so local sessions fall back to Android's shell. Runs processes, so call it off the main thread.
     */
    @Synchronized
    fun prepare(): Prepared? {
        prepared?.let { return it }
        if (!cli.isFile) return null
        return try {
            run("refresh").lineSequence().filter { it.isNotBlank() }.forEach { Log.i(TAG, it) }
            bundledBash?.let { version ->
                if (activeVersion("bash") != version) run("activate", "bash", version)
            }
            val certificates = try {
                File(run("certificates").trim())
            } catch (error: IOException) {
                Log.w(TAG, "No certificate bundle", error)
                null
            }
            val bin = File(stateDir, "bin")
            Prepared(bin, certificates, File(bin, "bash").takeIf { it.exists() }).also { prepared = it }
        } catch (error: IOException) {
            Log.e(TAG, "Could not prepare Loam tools", error)
            null
        }
    }

    private fun bundledVersion(name: String): String? {
        val pattern = Regex("libloam_${Regex.escape(name)}_([0-9]+(?:\\.[0-9]+)*)\\.so")
        return toolDir.list()?.firstNotNullOfOrNull { pattern.matchEntire(it)?.groupValues?.get(1) }
    }

    private fun activeVersion(name: String): String? =
        File(stateDir, "$name.active").takeIf { it.isFile }?.readText()?.trim()

    private fun run(vararg args: String): String {
        val process = ProcessBuilder(listOf(cli.path, toolDir.path, stateDir.path) + args)
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val status = process.waitFor()
        if (status != 0) throw IOException("loam ${args.joinToString(" ")} exited $status: ${output.trim()}")
        return output
    }

    private companion object {
        const val TAG = "VireoLoam"
    }
}
