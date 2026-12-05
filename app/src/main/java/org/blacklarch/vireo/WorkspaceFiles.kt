// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException

internal data class WorkspaceFile(
    val name: String,
    val folder: Boolean,
    val bytes: Long,
    val modified: Long = 0,
    val items: Int? = null,
)

internal fun workspacePath(root: File, relative: String): File {
    val canonicalRoot = root.canonicalFile
    val path = File(canonicalRoot, relative).canonicalFile
    if (!path.toPath().startsWith(canonicalRoot.toPath())) throw IOException("This folder is outside the workspace.")
    return path
}

internal fun terminalFolder(root: File, relative: String): File {
    val folder = workspacePath(root, relative)
    if (!folder.isDirectory) throw IOException("This folder is no longer available.")
    if (!runCatching { Os.access(folder.path, OsConstants.X_OK) }.getOrDefault(false)) {
        throw IOException("Vireo cannot open this folder.")
    }
    return folder
}

internal fun listWorkspaceFiles(root: File, relative: String): List<WorkspaceFile> {
    val directory = terminalFolder(root, relative)
    val files = directory.listFiles() ?: throw IOException("Vireo cannot list this folder.")
    return files.map { file ->
        val folder = file.isDirectory
        WorkspaceFile(
            file.name, folder, if (folder) 0 else file.length(), file.lastModified(),
            if (folder) file.list()?.size else null,
        )
    }.sortedWith(compareByDescending<WorkspaceFile> { it.folder }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.name })
}
