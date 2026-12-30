/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.model

import io.askimo.core.agent.AgentAuthenticationRequiredException

private val AUTHENTICATION_REQUIRED_PHRASES = listOf(
    "authentication required",
    "not authenticated",
    "not logged in",
    "please log in",
    "please login",
)

internal fun Throwable.isAuthenticationRequired(): Boolean {
    val seen = mutableSetOf<Throwable>()
    var current: Throwable? = this
    while (current != null && seen.add(current)) {
        if (current is AgentAuthenticationRequiredException) return true
        val message = current.message.orEmpty()
        if (AUTHENTICATION_REQUIRED_PHRASES.any { phrase -> message.contains(phrase, ignoreCase = true) }) {
            return true
        }
        current = current.cause
    }
    return false
}
