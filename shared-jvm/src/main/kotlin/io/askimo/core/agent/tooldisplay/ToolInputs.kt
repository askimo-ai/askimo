/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent.tooldisplay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Reads the common fields agents put in a tool call's input, whatever the agent. */
internal object ToolInputs {
    val PATH_KEYS = listOf("path", "file_path", "filePath", "TargetFile", "targetFile", "notebook_path")
    val COMMAND_KEYS = listOf("command", "CommandLine", "commandLine", "cmd")

    private val json = Json { ignoreUnknownKeys = true }

    /** First non-blank value among [keys]. */
    fun string(input: JsonObject?, vararg keys: String): String? = keys.firstNotNullOfOrNull { key -> input?.get(key).text() }

    fun path(input: JsonObject?): String? = string(input, *PATH_KEYS.toTypedArray())

    /** Shell command; an argv array is joined with spaces. */
    fun command(input: JsonObject?): String? = input?.let { obj ->
        COMMAND_KEYS.firstNotNullOfOrNull { key ->
            when (val value = obj[key]) {
                is JsonArray -> value.mapNotNull { it.text() }.joinToString(" ").takeIf { it.isNotBlank() }
                else -> value.text()
            }
        }
    }

    fun int(input: JsonObject?, key: String): Int? = (input?.get(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.intOrNull

    /** The element as an object, also when it holds an object encoded as a JSON string. */
    fun objectOf(element: JsonElement?): JsonObject? = when (element) {
        is JsonObject -> element

        is JsonPrimitive -> element.text()
            ?.takeIf { it.trimStart().startsWith("{") }
            ?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

        is JsonArray, null -> null
    }

    /**
     * Lines a read covers: `view_range` (`[start, end]`, `end = -1` meaning to the end of the
     * file) or `offset`/`limit` (first line and line count).
     */
    fun lineRange(input: JsonObject?): LineRange {
        input ?: return LineRange.WHOLE_FILE
        (input["view_range"] as? JsonArray)?.let { range ->
            return LineRange.of(range.intAt(0), range.intAt(1))
        }
        val offset = int(input, "offset")
        val limit = int(input, "limit")?.takeIf { it > 0 }
        if (offset == null && limit == null) return LineRange.WHOLE_FILE
        val start = (offset ?: 1).coerceAtLeast(1)
        return LineRange.of(start, limit?.let { start + it - 1 })
    }

    private fun JsonArray.intAt(index: Int): Int? = (getOrNull(index) as? JsonPrimitive)?.intOrNull

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }
}

/** 1-based line range; `null` [start] is the whole file, `null` [end] means to the end. */
internal data class LineRange(val start: Int?, val end: Int?) {
    companion object {
        val WHOLE_FILE = LineRange(null, null)

        fun of(start: Int?, end: Int?): LineRange {
            val first = start?.takeIf { it > 0 } ?: 1
            val last = end?.takeIf { it >= first }
            return if (first == 1 && last == null) WHOLE_FILE else LineRange(first, last)
        }
    }
}
