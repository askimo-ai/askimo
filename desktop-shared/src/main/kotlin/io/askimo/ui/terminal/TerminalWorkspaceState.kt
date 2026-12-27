/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import io.askimo.core.util.AskimoHome
import io.askimo.core.util.JsonUtils
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateSection
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

internal const val DEFAULT_TERMINAL_PANEL_HEIGHT_DP = 300
internal const val MIN_TERMINAL_PANEL_HEIGHT_DP = 150
internal const val MAX_TERMINAL_PANEL_HEIGHT_DP = 800

internal data class TerminalTabState(
    val id: String,
    val title: String,
    val directory: String,
)

internal enum class TerminalPanelTool(val storageKey: String) {
    TERMINAL("terminal"),
    QUICK_RUNS("quickRuns"),
    ;

    companion object {
        fun fromStorageKey(key: String?): TerminalPanelTool = entries.firstOrNull { it.storageKey == key } ?: TERMINAL
    }
}

internal data class WorkspaceTerminalState(
    val isPanelOpen: Boolean = false,
    val panelHeightDp: Int = DEFAULT_TERMINAL_PANEL_HEIGHT_DP,
    val tabs: List<TerminalTabState> = emptyList(),
    val selectedTabId: String? = null,
    val tool: TerminalPanelTool = TerminalPanelTool.TERMINAL,
)

/** Directory used when neither the workspace root nor a saved tab directory is usable. */
internal fun terminalFallbackDirectory(): File = AskimoHome.base().resolve("workspace").toFile().apply { mkdirs() }

internal fun terminalDefaultDirectory(context: WorkspaceStateContext?): File = context?.root?.absoluteFile?.run { normalize().takeIf(File::isDirectory) } ?: terminalFallbackDirectory()

/** Terminal panel visibility, height, and tabs of a workspace. Shells restart fresh on restore. */
internal object TerminalStateSection : WorkspaceStateSection<WorkspaceTerminalState> {
    override val key = "terminal"
    override val version = 1

    override fun default(context: WorkspaceStateContext) = WorkspaceTerminalState()

    override fun encode(value: WorkspaceTerminalState): String = buildJsonObject {
        put("panelOpen", JsonPrimitive(value.isPanelOpen))
        put("panelHeightDp", JsonPrimitive(value.panelHeightDp))
        put(
            "tabs",
            JsonArray(
                value.tabs.map { tab ->
                    buildJsonObject {
                        put("id", JsonPrimitive(tab.id))
                        put("title", JsonPrimitive(tab.title))
                        put("directory", JsonPrimitive(tab.directory))
                    }
                },
            ),
        )
        put("selectedTabId", value.selectedTabId?.let { JsonPrimitive(it) } ?: JsonNull)
        if (value.tool != TerminalPanelTool.TERMINAL) put("tool", JsonPrimitive(value.tool.storageKey))
    }.toString()

    override fun decode(stateJson: String, version: Int, context: WorkspaceStateContext): WorkspaceTerminalState {
        require(version == 1) { "Unsupported terminal state format v$version." }
        val json = JsonUtils.json.parseToJsonElement(stateJson).jsonObject
        val defaultDirectory = terminalDefaultDirectory(context)
        val tabs = (json["tabs"] as? JsonArray).orEmpty()
            .mapNotNull { element -> (element as? JsonObject)?.let { decodeTab(it, defaultDirectory) } }
            .distinctBy { it.id }
        val selectedTabId = json.string("selectedTabId")?.takeIf { id -> tabs.any { it.id == id } }
            ?: tabs.firstOrNull()?.id

        return WorkspaceTerminalState(
            isPanelOpen = (json["panelOpen"] as? JsonPrimitive)?.booleanOrNull == true,
            panelHeightDp = ((json["panelHeightDp"] as? JsonPrimitive)?.intOrNull ?: DEFAULT_TERMINAL_PANEL_HEIGHT_DP)
                .coerceIn(MIN_TERMINAL_PANEL_HEIGHT_DP, MAX_TERMINAL_PANEL_HEIGHT_DP),
            tabs = tabs,
            selectedTabId = selectedTabId,
            tool = TerminalPanelTool.fromStorageKey(json.string("tool")),
        )
    }

    private fun decodeTab(json: JsonObject, defaultDirectory: File): TerminalTabState? {
        val id = json.string("id")?.takeIf(String::isNotBlank) ?: return null
        val directory = json.string("directory")
            ?.let { File(it).takeIf(File::isDirectory) }
            ?: defaultDirectory
        return TerminalTabState(
            id = id,
            title = json.string("title")?.takeIf(String::isNotBlank) ?: "Terminal",
            directory = directory.absolutePath,
        )
    }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
