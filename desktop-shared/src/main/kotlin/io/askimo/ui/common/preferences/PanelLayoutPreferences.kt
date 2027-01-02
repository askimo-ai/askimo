/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.preferences

import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safeGetBoolean
import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safeGetInt
import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safePutBoolean
import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safePutInt

/** Panel and file viewer layout preferences, reset by [ApplicationPreferences.clearAll]. */
object PanelLayoutPreferences {
    private const val PROJECT_SIDE_PANEL_WIDTH_KEY = "ui.project_side_panel_width"
    private const val DEFAULT_PROJECT_SIDE_PANEL_WIDTH = 400
    private const val PROJECT_SIDE_PANEL_EXPANDED_KEY = "ui.project_side_panel_expanded"
    private const val DEFAULT_PROJECT_SIDE_PANEL_EXPANDED = true
    private const val FILE_VIEWER_HEIGHT_RATIO_KEY = "ui.file_viewer_height_ratio"
    private const val DEFAULT_FILE_VIEWER_HEIGHT_RATIO = 50
    private const val PLAN_HISTORY_SIDE_PANEL_WIDTH_KEY = "ui.plan_history_side_panel_width"
    private const val DEFAULT_PLAN_HISTORY_SIDE_PANEL_WIDTH = 320
    private const val PLAN_HISTORY_SIDE_PANEL_EXPANDED_KEY = "ui.plan_history_side_panel_expanded"
    private const val SKILLS_SIDE_PANEL_WIDTH_KEY = "ui.skills_side_panel_width"
    private const val DEFAULT_SKILLS_SIDE_PANEL_WIDTH = 300
    private const val SKILLS_SIDE_PANEL_EXPANDED_KEY = "ui.skills_side_panel_expanded"
    private const val AGENT_WORKSPACE_PANEL_WIDTH_KEY = "ui.agent_workspace_panel_width"
    private const val DEFAULT_AGENT_WORKSPACE_PANEL_WIDTH = 280
    const val MIN_AGENT_WORKSPACE_PANEL_WIDTH = 180
    const val MIN_AGENT_CHAT_PANEL_WIDTH = 320
    private const val AGENT_WORKSPACE_PANEL_EXPANDED_KEY = "ui.agent_workspace_panel_expanded"
    private const val DEFAULT_AGENT_WORKSPACE_PANEL_EXPANDED = true
    private const val AGENT_CHAT_PANEL_WIDTH_KEY = "ui.agent_chat_panel_width"
    private const val DEFAULT_AGENT_CHAT_PANEL_WIDTH = 440
    private const val AGENT_CHAT_PANEL_EXPANDED_KEY = "ui.agent_chat_panel_expanded"
    private const val DEFAULT_AGENT_CHAT_PANEL_EXPANDED = true

    fun getProjectSidePanelWidth(): Int = safeGetInt(PROJECT_SIDE_PANEL_WIDTH_KEY, DEFAULT_PROJECT_SIDE_PANEL_WIDTH)

    fun setProjectSidePanelWidth(width: Int) {
        safePutInt(PROJECT_SIDE_PANEL_WIDTH_KEY, width)
    }

    fun getProjectSidePanelExpanded(): Boolean = safeGetBoolean(PROJECT_SIDE_PANEL_EXPANDED_KEY, DEFAULT_PROJECT_SIDE_PANEL_EXPANDED)

    fun setProjectSidePanelExpanded(expanded: Boolean) {
        safePutBoolean(PROJECT_SIDE_PANEL_EXPANDED_KEY, expanded)
    }

    /**
     * File viewer height as a fraction of the RAG sources tab height (0.0–1.0).
     * Stored as an integer percentage.
     */
    fun getFileViewerHeightRatio(): Float = safeGetInt(FILE_VIEWER_HEIGHT_RATIO_KEY, DEFAULT_FILE_VIEWER_HEIGHT_RATIO) / 100f

    fun setFileViewerHeightRatio(ratio: Float) {
        safePutInt(FILE_VIEWER_HEIGHT_RATIO_KEY, (ratio * 100).toInt().coerceIn(20, 80))
    }

    fun getPlanHistorySidePanelWidth(): Int = safeGetInt(PLAN_HISTORY_SIDE_PANEL_WIDTH_KEY, DEFAULT_PLAN_HISTORY_SIDE_PANEL_WIDTH)

    fun setPlanHistorySidePanelWidth(width: Int) {
        safePutInt(PLAN_HISTORY_SIDE_PANEL_WIDTH_KEY, width)
    }

    fun getPlanHistorySidePanelExpanded(): Boolean = safeGetBoolean(PLAN_HISTORY_SIDE_PANEL_EXPANDED_KEY, true)

    fun setPlanHistorySidePanelExpanded(expanded: Boolean) {
        safePutBoolean(PLAN_HISTORY_SIDE_PANEL_EXPANDED_KEY, expanded)
    }

    fun getSkillsSidePanelWidth(): Int = safeGetInt(SKILLS_SIDE_PANEL_WIDTH_KEY, DEFAULT_SKILLS_SIDE_PANEL_WIDTH)

    fun setSkillsSidePanelWidth(width: Int) {
        safePutInt(SKILLS_SIDE_PANEL_WIDTH_KEY, width)
    }

    fun getSkillsSidePanelExpanded(): Boolean = safeGetBoolean(SKILLS_SIDE_PANEL_EXPANDED_KEY, true)

    fun setSkillsSidePanelExpanded(expanded: Boolean) {
        safePutBoolean(SKILLS_SIDE_PANEL_EXPANDED_KEY, expanded)
    }

    // Agent panels only have a minimum; the maximum depends on the window width.
    fun getAgentWorkspacePanelWidth(): Int = safeGetInt(AGENT_WORKSPACE_PANEL_WIDTH_KEY, DEFAULT_AGENT_WORKSPACE_PANEL_WIDTH).coerceAtLeast(MIN_AGENT_WORKSPACE_PANEL_WIDTH)

    fun setAgentWorkspacePanelWidth(width: Int) {
        safePutInt(AGENT_WORKSPACE_PANEL_WIDTH_KEY, width.coerceAtLeast(MIN_AGENT_WORKSPACE_PANEL_WIDTH))
    }

    fun getAgentWorkspacePanelExpanded(): Boolean = safeGetBoolean(AGENT_WORKSPACE_PANEL_EXPANDED_KEY, DEFAULT_AGENT_WORKSPACE_PANEL_EXPANDED)

    fun setAgentWorkspacePanelExpanded(expanded: Boolean) {
        safePutBoolean(AGENT_WORKSPACE_PANEL_EXPANDED_KEY, expanded)
    }

    fun getAgentChatPanelWidth(): Int = safeGetInt(AGENT_CHAT_PANEL_WIDTH_KEY, DEFAULT_AGENT_CHAT_PANEL_WIDTH).coerceAtLeast(MIN_AGENT_CHAT_PANEL_WIDTH)

    fun setAgentChatPanelWidth(width: Int) {
        safePutInt(AGENT_CHAT_PANEL_WIDTH_KEY, width.coerceAtLeast(MIN_AGENT_CHAT_PANEL_WIDTH))
    }

    fun getAgentChatPanelExpanded(): Boolean = safeGetBoolean(AGENT_CHAT_PANEL_EXPANDED_KEY, DEFAULT_AGENT_CHAT_PANEL_EXPANDED)

    fun setAgentChatPanelExpanded(expanded: Boolean) {
        safePutBoolean(AGENT_CHAT_PANEL_EXPANDED_KEY, expanded)
    }
}
