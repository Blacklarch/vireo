// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class RestoredTab(
    val title: String,
    val folder: String?,
    val directory: String,
    val sshProfileId: String? = null,
)

/**
 * Session metadata kept so tabs can reopen after Android stops Vireo. It holds tab names,
 * folders and the pane layout only: never terminal output, input or credentials.
 */
internal data class SessionSnapshot(
    val project: String?,
    val tabs: List<RestoredTab>,
    val primary: Int,
    val secondary: Int,
    val focused: Int,
    val axis: PaneAxis,
    val sideBySide: Float,
    val stacked: Float,
    val maximized: Boolean,
)

internal class SessionStore(context: Context) {
    private val preferences = context.getSharedPreferences("session", Context.MODE_PRIVATE)

    fun read(): SessionSnapshot? = runCatching {
        val saved = JSONObject(preferences.getString("snapshot", null) ?: return null)
        val items = saved.getJSONArray("tabs")
        val tabs = List(items.length()) { index ->
            val tab = items.getJSONObject(index)
            RestoredTab(tab.getString("title"), tab.optString("folder").ifEmpty { null }, tab.optString("directory"),
                tab.optString("sshProfile").ifEmpty { null })
        }
        SessionSnapshot(
            saved.optString("project").ifEmpty { null }, tabs,
            saved.getInt("primary"), saved.getInt("secondary"), saved.getInt("focused"),
            PaneAxis.entries.firstOrNull { it.name == saved.optString("axis") } ?: PaneAxis.SideBySide,
            saved.getDouble("sideBySide").toFloat(), saved.getDouble("stacked").toFloat(),
            saved.getBoolean("maximized"),
        )
    }.getOrNull()?.takeIf { it.tabs.isNotEmpty() }

    fun write(snapshot: SessionSnapshot) {
        val tabs = JSONArray()
        snapshot.tabs.forEach {
            tabs.put(JSONObject().put("title", it.title).put("folder", it.folder ?: "").put("directory", it.directory)
                .put("sshProfile", it.sshProfileId ?: ""))
        }
        val saved = JSONObject().put("project", snapshot.project ?: "").put("tabs", tabs)
            .put("primary", snapshot.primary).put("secondary", snapshot.secondary).put("focused", snapshot.focused)
            .put("axis", snapshot.axis.name).put("sideBySide", snapshot.sideBySide.toDouble())
            .put("stacked", snapshot.stacked.toDouble()).put("maximized", snapshot.maximized)
        preferences.edit().putString("snapshot", saved.toString()).apply()
    }

    fun clear() {
        preferences.edit().remove("snapshot").apply()
    }
}
