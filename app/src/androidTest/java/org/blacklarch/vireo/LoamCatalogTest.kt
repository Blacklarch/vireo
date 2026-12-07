// SPDX-License-Identifier: GPL-3.0-only
package org.blacklarch.vireo

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoamCatalogTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun catalogEntriesAreCompleteAndTheirLicensesShip() {
        val catalog = LoamCatalog.load(context)
        catalog.splits.forEach { split ->
            assertTrue("${split.name}: bad name", split.name.matches(Regex("[a-z][a-z0-9]*")))
            assertTrue("${split.name}: no title", split.title.isNotBlank())
            assertTrue("${split.name}: no tool", split.tool.isNotBlank())
            assertTrue("${split.name}: no version", split.version.matches(Regex("[0-9]+(\\.[0-9]+)*")))
            assertTrue("${split.name}: no size", split.size > 0)
            assertTrue("${split.name}: bad SHA-256", split.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue("${split.name}: no notices", split.notices.isNotEmpty())
            split.notices.flatMap { it.files }.forEach { file ->
                context.assets.open("licenses/$file").use { assertTrue("$file is empty", it.read() >= 0) }
            }
        }
        assertEquals(catalog.splits.size, catalog.splits.map { it.name }.toSet().size)
    }

    @Test
    fun parsesACatalog() {
        val catalog = LoamCatalog.parse(
            """{"splits":[{"name":"less","title":"less","summary":"A pager.","tool":"less","version":"710",
            "url":"https://example.invalid/less.apk","size":1234,"sha256":"${"a".repeat(64)}","env":{"LESSHISTFILE":"-"},
            "notices":[{"name":"less 710","license":"GPL-3.0-or-later","files":["tools/less/LICENSE"]}]}]}""",
        )
        val split = catalog.splits.single()
        assertEquals("less", split.name)
        assertEquals(1234L, split.size)
        assertEquals(listOf("tools/less/LICENSE"), split.notices.single().files)
        assertEquals(mapOf("LESSHISTFILE" to "-"), split.env)
    }
}
