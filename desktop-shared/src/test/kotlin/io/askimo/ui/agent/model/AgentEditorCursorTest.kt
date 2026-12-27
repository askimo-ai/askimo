/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AgentEditorCursorTest {

    @Test
    fun `accepts only line numbers in the document`() {
        assertEquals(1, agentEditorLineNumber("1", lineCount = 3))
        assertEquals(3, agentEditorLineNumber("3", lineCount = 3))
        assertNull(agentEditorLineNumber("", lineCount = 3))
        assertNull(agentEditorLineNumber("0", lineCount = 3))
        assertNull(agentEditorLineNumber("4", lineCount = 3))
        assertNull(agentEditorLineNumber("not a number", lineCount = 3))
    }
}
