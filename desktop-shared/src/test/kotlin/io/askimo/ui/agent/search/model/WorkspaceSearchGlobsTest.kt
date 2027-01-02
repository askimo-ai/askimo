/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class WorkspaceSearchGlobsTest {

    @Test
    fun `adding preset masks preserves custom masks and avoids duplicates`() {
        assertEquals("*.java", WorkspaceSearchGlobs.appendPreset("", "*.java"))
        assertEquals("src/**, *.{kt,kts}", WorkspaceSearchGlobs.appendPreset("src/**, ", "*.{kt,kts}"))
        assertEquals("*.{kt,kts}, *.java", WorkspaceSearchGlobs.appendPreset("*.{kt,kts}", "*.java"))
        assertEquals("*.{kt,kts}, *.java", WorkspaceSearchGlobs.appendPreset("*.{kt,kts}, *.java", "*.{kt,kts}"))
    }

    @Test
    fun `split ignores commas inside brace alternatives and blank entries`() {
        assertEquals(listOf("*.{kt,kts}", "src/**", "docs"), WorkspaceSearchGlobs.split(" *.{kt,kts}, src/** ,, docs ,"))
    }

    @Test
    fun `include globs also match everything below a named folder`() {
        assertEquals(listOf("src", "**/src/**"), WorkspaceSearchGlobs.includeGlobs("src"))
        assertEquals(listOf("src/main", "src/main/**"), WorkspaceSearchGlobs.includeGlobs("src/main"))
        assertEquals(listOf("/src", "/src/**"), WorkspaceSearchGlobs.includeGlobs("/src"))
        assertEquals(listOf("**/src/**"), WorkspaceSearchGlobs.includeGlobs("src/"))
    }

    @Test
    fun `dot slash anchors at the workspace root`() {
        assertEquals(listOf("/src", "/src/**"), WorkspaceSearchGlobs.includeGlobs("./src"))
        assertEquals(listOf("/build"), WorkspaceSearchGlobs.excludeGlobs("./build"))
    }

    @Test
    fun `globs that already cover descendants, negations and empty roots are not expanded`() {
        assertEquals(listOf("**", "src/**", "!src/gen/**"), WorkspaceSearchGlobs.includeGlobs("**, src/**, !src/gen/**"))
        assertEquals(emptyList<String>(), WorkspaceSearchGlobs.includeGlobs("/, ./"))
    }

    @Test
    fun `exclude globs pass through unchanged`() {
        assertEquals(listOf("**/test/**", "*.md", "build"), WorkspaceSearchGlobs.excludeGlobs("**/test/**, *.md, build, /"))
    }
}
