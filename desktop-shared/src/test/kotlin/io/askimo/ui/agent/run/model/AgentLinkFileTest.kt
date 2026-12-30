/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Path

class AgentLinkFileTest {
    @Test
    fun `agent transcript links resolve against workspace root`(@org.junit.jupiter.api.io.TempDir tempDir: Path) {
        val workspaceRoot = tempDir.toFile()

        assertEquals(
            File(workspaceRoot, "pdh-rules/skills/reverse-engineer/output/kafka-consumer-audit.md").absoluteFile.normalize(),
            resolveAgentLinkFile("pdh-rules/skills/reverse-engineer/output/kafka-consumer-audit.md", workspaceRoot),
        )
        assertEquals(
            File(workspaceRoot, "docs/Kafka audit.md").absoluteFile.normalize(),
            resolveAgentLinkFile("./docs/Kafka%20audit.md#L3-L8", workspaceRoot),
        )
        assertEquals(
            File("/tmp/audit.md").absoluteFile.normalize(),
            resolveAgentLinkFile("file:///tmp/audit.md#L1", workspaceRoot),
        )
        assertNull(resolveAgentLinkFile("https://example.com/audit.md", workspaceRoot))
        assertNull(resolveAgentLinkFile("#summary", workspaceRoot))
        assertNull(resolveAgentLinkFile("%ZZ", workspaceRoot))
    }
}
