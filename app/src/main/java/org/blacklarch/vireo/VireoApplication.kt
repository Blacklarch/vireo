// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import android.app.Application
import android.content.Context

/**
 * Owns the terminal sessions for the whole process, so shells outlive an individual window.
 * The [TerminalService] keeps the process in the foreground while sessions are open.
 */
class VireoApplication : Application() {
    internal val appearance by lazy { Appearance(this) }
    internal val loamTools by lazy { LoamTools(this) }
    internal val workspace by lazy { TerminalWorkspace(this, appearance, loamTools) }
    internal val marketplace by lazy { LoamMarketplace(this, loamTools) }
}

internal val Context.vireo get() = applicationContext as VireoApplication
