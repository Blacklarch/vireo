// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import java.io.File

// Replaces Android's /system/etc/mkshrc for local shells. The prompt shows the folder relative to
// Vireo home (~/projects/web-app) instead of the full /data/data/... path. Users customize ~/.mkshrc.
// Bash sessions use bashRc below instead.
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
    # Bash started from here gets Vireo's prompt and history too.
    alias bash='bash --rcfile "${'$'}HOME/.config/vireo/bashrc"'
    if [ -r "${'$'}HOME/.mkshrc" ]; then . "${'$'}HOME/.mkshrc"; fi
""".trimIndent() + "\n"

internal const val ShellRcPath = ".config/vireo/shellrc"
internal const val BashRcPath = ".config/vireo/bashrc"

// Bash's equivalent, passed with --rcfile. The prompt matches the Android shell's. Users customize
// ~/.bashrc, which this file runs last.
private val bashRc = """
    # Managed by Vireo and rewritten on launch. Put your own settings in ~/.bashrc.
    # Command history survives restarts; delete this file to clear it.
    HISTFILE=${'$'}HOME/.config/vireo/bash_history
    HISTSIZE=2000
    HISTFILESIZE=2000
    shopt -s histappend checkwinsize
    __vireo_home=${'$'}(cd "${'$'}HOME" 2>/dev/null && pwd -P)
    __vireo_prompt() {
    	local e=${'$'}? p=${'$'}{PWD:-?} h
    	for h in "${'$'}__vireo_home" "${'$'}HOME"; do
    		[[ -n ${'$'}h ]] || continue
    		if [[ ${'$'}p == "${'$'}h" || ${'$'}p == "${'$'}h"/* ]]; then p="~${'$'}{p#"${'$'}h"}"; break; fi
    	done
    	__vireo_status=
    	(( e )) && __vireo_status="${'$'}e|"
    	__vireo_dir=${'$'}p
    	return ${'$'}e
    }
    PROMPT_COMMAND=__vireo_prompt
    PS1='${'$'}{__vireo_status}${'$'}{__vireo_dir} ${'$'} '
    if [ -r "${'$'}HOME/.bashrc" ]; then . "${'$'}HOME/.bashrc"; fi
""".trimIndent() + "\n"

internal fun writeShellRc(home: File) {
    for ((path, text) in listOf(ShellRcPath to shellRc, BashRcPath to bashRc)) {
        runCatching {
            val file = home.resolve(path)
            file.parentFile?.mkdirs()
            if (!file.exists() || file.readText() != text) file.writeText(text)
        }
    }
}
