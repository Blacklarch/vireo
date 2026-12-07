// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipFile

/**
 * The command-line tools Vireo runs through Loam. Android installs them as executables in the
 * app's native library directory, from the APK and from any tool splits; Loam links the active
 * versions into [Prepared.bin].
 */
internal class LoamTools(private val context: Context) {
    private val stateDir = File(context.noBackupFilesDir, "loam")
    private var prepared: Prepared? = null

    /** [data] maps each installed tool split to the directory its `share/` files were unpacked into. */
    class Prepared(val bin: File, val certificates: File?, val bash: File?, val data: Map<String, File>)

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
            Prepared(bin, certificates, File(bin, "bash").takeIf { it.exists() }, unpackSplitData(tools))
                .also { prepared = it }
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

    /**
     * Unpacks the `share/` files of each installed split, such as Neovim's runtime, which programs
     * read as ordinary files, and deletes those of splits that are gone. A marker records which APK
     * a copy came from, so each split is unpacked once per install. Android runs no code from app
     * data, so a split ships libraries a program loads, such as Neovim's tree-sitter parsers, in
     * its native library directory, with a `NAME.loamlink` entry under `share/` holding the library's
     * file name. Each becomes a link at NAME, renewed on every start because that directory moves.
     */
    private fun unpackSplitData(tools: File): Map<String, File> {
        val info = context.packageManager.getApplicationInfo(context.packageName, 0)
        val apks = info.splitNames.orEmpty().zip(info.splitSourceDirs.orEmpty()).toMap()
        val dataDir = File(stateDir, "data")
        dataDir.listFiles().orEmpty().filter { it.name !in apks }.forEach { it.deleteRecursively() }
        return apks.mapNotNull { (split, apk) ->
            val target = File(dataDir, split)
            val apkFile = File(apk)
            val stamp = "${apkFile.path}\n${apkFile.length()}\n${apkFile.lastModified()}\n"
            val marker = File(target, ".unpacked")
            try {
                if (!(marker.isFile && marker.readText() == stamp)) {
                    target.deleteRecursively()
                    if (!unpackShare(apkFile, target)) return@mapNotNull null
                    marker.writeText(stamp)
                }
                relink(target, tools)
                split to target
            } catch (_: IOException) {
                target.deleteRecursively()
                null
            }
        }.toMap()
    }

    /**
     * Copies the APK's `share/` entries into [target], and records its links in [LinksFile].
     * Returns false if it has none.
     */
    private fun unpackShare(apk: File, target: File): Boolean = ZipFile(apk).use { zip ->
        val root = target.canonicalFile
        val entries = zip.entries().asSequence().filter { it.name.startsWith("share/") && !it.isDirectory }.toList()
        if (entries.isEmpty()) return false
        val links = StringBuilder()
        entries.forEach { entry ->
            val file = File(root, entry.name).canonicalFile
            if (!file.path.startsWith(root.path + File.separator)) throw IOException("Bad entry ${entry.name}")
            file.parentFile?.mkdirs()
            if (entry.name.endsWith(LinkSuffix)) {
                val library = zip.getInputStream(entry).use { it.readBytes().decodeToString().trim() }
                if (!library.matches(LibraryFile)) throw IOException("Bad link ${entry.name}")
                links.append(entry.name.removeSuffix(LinkSuffix)).append('\t').append(library).append('\n')
            } else {
                zip.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
            }
        }
        File(root, LinksFile).writeText(links.toString())
        true
    }

    /** Points the links recorded for [target] at the libraries in [tools]. */
    private fun relink(target: File, tools: File) {
        val root = target.canonicalFile
        File(root, LinksFile).takeIf { it.isFile }?.readLines().orEmpty().filter { it.isNotEmpty() }.forEach { line ->
            val (path, library) = line.split('\t', limit = 2)
            val link = File(root, path)
            // The parent, not the link: the link itself already points outside.
            val parent = link.parentFile?.canonicalFile
            if (parent == null || !(parent.path + File.separator).startsWith(root.path + File.separator)) {
                throw IOException("Bad link $path")
            }
            link.delete()
            Files.createSymbolicLink(link.toPath(), File(tools, library).toPath())
        }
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
        val LibraryFile = Regex("lib[a-z0-9_-]+\\.so")
        const val LinkSuffix = ".loamlink"
        const val LinksFile = ".links"
    }
}
