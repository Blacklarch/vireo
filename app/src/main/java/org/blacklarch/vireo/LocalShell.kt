// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Context
import java.io.File

/** The shell a new local session starts. In any session, `sh` or `bash` starts the other one. */
internal enum class ShellKind(val title: String) {
    Bash("Bash"),
    Android("Android shell"),
}

/** A program, its arguments (including argv[0]) and its environment, packed for the native layer. */
internal class ShellCommand(program: String, args: List<String>, env: List<String>) {
    val program = pack(listOf(program))
    val args = pack(args)
    val env = pack(env)

    private companion object {
        fun pack(strings: List<String>) = strings.joinToString("") { "$it\u0000" }.encodeToByteArray()
    }
}

internal class LocalShells(context: Context, val tools: LoamTools = LoamTools(context)) {
    private val home = context.filesDir.absolutePath
    private val temporary = context.cacheDir.absolutePath
    private val catalog by lazy { LoamCatalog.load(context) }

    /** Whether this build includes Bash. */
    val bashAvailable: Boolean = tools.bundledBash != null

    /**
     * The command for a new session. Falls back to Android's shell when Bash is unavailable.
     * Runs Loam the first time, so call it off the main thread.
     */
    fun command(kind: ShellKind): ShellCommand {
        val prepared = if (bashAvailable) tools.prepare() else null
        val path = listOfNotNull(prepared?.bin?.path, "/system/bin", "/system/xbin").joinToString(":")
        val env = mutableListOf(
            "PATH=$path",
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "HOME=$home",
            // Android has no /tmp. Bash writes large here-documents here.
            "TMPDIR=$temporary",
            // Bionic only treats input as UTF-8 under a UTF-8 locale.
            "LANG=C.UTF-8",
            // Android's shell reads its startup file from $ENV, also when started from Bash.
            // Interactive Bash ignores it.
            "ENV=$home/$ShellRcPath",
        )
        prepared?.certificates?.let { env += "SSL_CERT_FILE=${it.path}" }
        // Variables tool splits need, such as Neovim's VIMRUNTIME, pointing into their unpacked data.
        prepared?.data?.forEach { (split, dir) ->
            catalog.splits.find { it.name == split }?.env?.forEach { (name, path) ->
                if (name.matches(EnvName) && path.split('/').none { it == ".." }) env += "$name=${File(dir, path).path}"
            }
        }
        val bash = prepared?.bash?.takeIf { kind == ShellKind.Bash }
        return if (bash != null) {
            env += "SHELL=${bash.path}"
            ShellCommand(bash.path, listOf("bash", "--rcfile", "$home/$BashRcPath", "-i"), env)
        } else {
            env += listOf("SHELL=/system/bin/sh", "PS1=vireo$ ")
            ShellCommand("/system/bin/sh", listOf("/system/bin/sh", "-i"), env)
        }
    }

    private companion object {
        val EnvName = Regex("[A-Z_][A-Z0-9_]*")
    }
}
