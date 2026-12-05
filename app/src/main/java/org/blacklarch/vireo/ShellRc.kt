// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import java.io.File

// Replaces Android's /system/etc/mkshrc for local shells. The prompt shows the folder relative to
// Vireo home (~/projects/web-app) instead of the full /data/data/... path. Users customize ~/.mkshrc.
private val shellRc = """
    # Managed by Vireo and rewritten on launch. Put your own settings in ~/.mkshrc.
    set +o nohup
    # Command history survives restarts; delete this file to clear it.
    HISTFILE=${'$'}HOME/.config/vireo/history
    HISTSIZE=2000
    VIREO_HOME=${'$'}(cd "${'$'}HOME" 2>/dev/null && pwd -P)
    PS1='${'$'}{|
    	local e=${'$'}?
    	(( e )) && REPLY+="${'$'}e|"
    	return ${'$'}e
    }${'$'}{|
    	local p=${'$'}{PWD:-?} h
    	for h in "${'$'}VIREO_HOME" "${'$'}HOME"; do
    		[[ -n ${'$'}h ]] || continue
    		if [[ ${'$'}p == "${'$'}h" || ${'$'}p == "${'$'}h"/* ]]; then p="~${'$'}{p#"${'$'}h"}"; break; fi
    	done
    	REPLY=${'$'}p
    } ${'$'} '
    if [ -r "${'$'}HOME/.mkshrc" ]; then . "${'$'}HOME/.mkshrc"; fi
""".trimIndent() + "\n"

internal fun writeShellRc(home: File) {
    runCatching {
        val file = home.resolve(".config/vireo/shellrc")
        file.parentFile?.mkdirs()
        if (!file.exists() || file.readText() != shellRc) file.writeText(shellRc)
    }
}
