/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentAuthenticationRequiredException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentAuthenticationFailureTest {

    @Test
    fun `recognizes explicit authentication exceptions`() {
        assertTrue(AgentAuthenticationRequiredException("Sign in required").isAuthenticationRequired())
    }

    @Test
    fun `recognizes authentication errors from other agent clients`() {
        assertTrue(IllegalStateException("Agent failed: Authentication required").isAuthenticationRequired())
        assertTrue(IllegalStateException("Request failed", IllegalStateException("User is not logged in")).isAuthenticationRequired())
    }

    @Test
    fun `does not classify unrelated agent errors as authentication failures`() {
        assertFalse(IllegalStateException("Agent binary not found").isAuthenticationRequired())
    }
}
