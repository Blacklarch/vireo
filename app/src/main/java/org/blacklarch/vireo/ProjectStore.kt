// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

internal data class SavedProject(
    val id: String,
    val name: String,
    val folder: String,
    val layout: SavedLayout = SavedLayout(),
)

internal data class SavedLayout(
    val titles: List<String> = listOf("Shell 1"),
    val primary: Int = 0,
    val secondary: Int = -1,
    val focused: Int = primary,
    val axis: PaneAxis = PaneAxis.SideBySide,
    val sideBySide: Float = DefaultSplitFraction,
    val stacked: Float = DefaultSplitFraction,
    val maximized: Boolean = false,
    val folders: List<String?> = emptyList(),
    val sshProfiles: List<String?> = emptyList(),
)

internal class ProjectStore(context: Context) {
    private val preferences = context.getSharedPreferences("projects", Context.MODE_PRIVATE)
    private val home = context.filesDir.canonicalFile

    fun read(): List<SavedProject> {
        val saved = runCatching { JSONArray(preferences.getString("items", "[]")) }.getOrNull()
            ?: return emptyList()
        return (0 until saved.length()).mapNotNull { index ->
            runCatching {
                val item = saved.getJSONObject(index)
                val layout = item.getJSONObject("layout")
                val titles = layout.getJSONArray("titles")
                val folders = layout.optJSONArray("folders")
                val sshProfiles = layout.optJSONArray("sshProfiles")
                SavedProject(
                    item.getString("id"), item.getString("name"), item.getString("folder"),
                    SavedLayout(
                        titles = List(titles.length()) { titles.getString(it) },
                        primary = layout.optInt("primary", 0),
                        secondary = layout.optInt("secondary", -1),
                        focused = layout.optInt("focused", 0),
                        axis = PaneAxis.entries.firstOrNull { it.name == layout.optString("axis") }
                            ?: PaneAxis.SideBySide,
                        sideBySide = layout.optDouble("sideBySide", 0.5).toFloat().coerceIn(0.01f, 0.99f),
                        stacked = layout.optDouble("stacked", 0.5).toFloat().coerceIn(0.01f, 0.99f),
                        maximized = layout.optBoolean("maximized"),
                        folders = List(titles.length()) { tab ->
                            folders?.takeUnless { it.isNull(tab) }?.optString(tab)?.takeIf { it.isNotEmpty() }
                        },
                        sshProfiles = List(titles.length()) { tab ->
                            sshProfiles?.takeUnless { it.isNull(tab) }?.optString(tab)?.takeIf { it.isNotEmpty() }
                        },
                    ),
                )
            }.getOrNull()
        }
    }

    fun write(projects: List<SavedProject>) {
        val items = JSONArray()
        projects.forEach { project ->
            val layout = project.layout
            items.put(JSONObject().put("id", project.id).put("name", project.name)
                .put("folder", project.folder).put("layout", JSONObject()
                    .put("titles", JSONArray(layout.titles)).put("primary", layout.primary)
                    .put("secondary", layout.secondary).put("focused", layout.focused)
                    .put("axis", layout.axis.name).put("sideBySide", layout.sideBySide.toDouble())
                    .put("stacked", layout.stacked.toDouble()).put("maximized", layout.maximized)
                    .put("folders", JSONArray(layout.folders)).put("sshProfiles", JSONArray(layout.sshProfiles))))
        }
        preferences.edit().putString("items", items.toString()).apply()
    }

    fun displayFolder(folder: String): String = when {
        folder == home.path -> "~"
        folder.startsWith(home.path + "/") -> "~" + folder.removePrefix(home.path)
        else -> folder
    }

    fun resolveFolder(path: String, create: Boolean = false): Result<File> = runCatching {
        val input = path.trim()
        require('\u0000' !in input) { "Enter a valid starting folder." }
        val folder = when {
            input == "~" -> home
            input.startsWith("~/") -> File(home, input.removePrefix("~/"))
            input.startsWith("/") -> File(input)
            else -> throw IllegalArgumentException("Use ~/ for Vireo home or enter an absolute path.")
        }.canonicalFile
        if (create && !folder.exists()) {
            require(folder.toPath().startsWith(home.toPath())) { "New folders must be inside Vireo home (~)." }
            require(folder.mkdirs() || folder.isDirectory) { "Could not create the starting folder." }
        }
        require(folder.isDirectory) { "Starting folder does not exist." }
        require(runCatching { Os.access(folder.path, OsConstants.X_OK) }.getOrDefault(false)) {
            "Vireo cannot open this folder."
        }
        folder
    }
}
