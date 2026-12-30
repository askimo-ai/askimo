/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

/**
 * Parsed representation of a single `stream-json` event line, produced by
 * [ClaudeStreamJsonEventParser].
 *
 * @property type   The event name from `type`, e.g. `"system"`, `"assistant"`, `"result"`.
 * @property fields All fields for this event, with any nested `<type>` payload object
 *                   flattened together with top-level extras (e.g. `conversation_id`),
 *                   excluding fields the parser chooses to omit.
 */
data class StreamJsonEvent(
    val type: String,
    val fields: Map<String, Any>, // String | Boolean | Map<String,Any> (nested object)
)
