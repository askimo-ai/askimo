/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MarkdownTextTest {
    @Test
    fun `only agent handlers intercept relative links`() {
        val defaultHandler: (String) -> Unit = {}
        val agentHandler = LocalFileLinkClickHandler {}

        assertFalse(shouldInterceptLink("docs/a.md", defaultHandler))
        assertTrue(shouldInterceptLink("docs/a.md", agentHandler))
        assertTrue(shouldInterceptLink("file:///tmp/a.md", defaultHandler))
        assertFalse(shouldInterceptLink("https://example.com/a.md", agentHandler))
    }
}
