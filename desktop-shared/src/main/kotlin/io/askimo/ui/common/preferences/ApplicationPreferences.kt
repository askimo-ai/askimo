/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.preferences

import io.askimo.core.agent.AgentMode
import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Resettable application preferences — UI layout, onboarding state, and device identity.
 */
object ApplicationPreferences {
    private val log = logger<ApplicationPreferences>()

    private fun prefs() = PropertyFilePreferences(AskimoHome.base().resolve("prefs/app.properties"))

    // ── Safe preference accessors ─────────────────────────────────────────────

    private fun safePut(key: String, value: String) {
        runCatching { prefs().put(key, value) }
            .onFailure { log.warn("Preferences.put failed for key='$key': ${it.message ?: it.javaClass.simpleName}") }
    }

    private fun safeGet(key: String, default: String?): String? = runCatching { prefs().get(key, default) }
        .onFailure { log.warn("Preferences.get failed for key='$key': ${it.message ?: it.javaClass.simpleName}") }
        .getOrDefault(default)

    private fun safeRemove(key: String) {
        runCatching { prefs().remove(key) }
            .onFailure { log.warn("Preferences.remove failed for key='$key': ${it.message ?: it.javaClass.simpleName}") }
    }

    private fun safePutBoolean(key: String, value: Boolean) {
        safePut(key, value.toString())
    }

    private fun safeGetBoolean(key: String, default: Boolean): Boolean = safeGet(key, null)?.toBooleanStrictOrNull() ?: default

    private fun safePutInt(key: String, value: Int) {
        safePut(key, value.toString())
    }

    private fun safeGetInt(key: String, default: Int): Int = safeGet(key, null)?.toIntOrNull() ?: default

    // ============================================================
    // TUTORIAL & ONBOARDING  (resettable — re-shows on clearAll)
    // ============================================================
    private const val ONBOARDING_COMPLETED_KEY = "onboarding_completed"

    /** Returns true if the onboarding wizard has been completed or skipped. */
    fun isOnboardingCompleted(): Boolean = safeGetBoolean(ONBOARDING_COMPLETED_KEY, false)

    /** Mark the onboarding wizard as completed (or skipped). */
    fun markOnboardingCompleted() {
        safePutBoolean(ONBOARDING_COMPLETED_KEY, true)
    }

    // ============================================================
    // UI PREFERENCES  (resettable — safe to clear)
    // ============================================================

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
    private const val SHOW_PLANS_IN_SIDEBAR_KEY = "ui.show_plans_in_sidebar"
    private const val SHOW_SKILLS_IN_SIDEBAR_KEY = "ui.show_skills_in_sidebar"
    private const val SHOW_PROJECTS_IN_SIDEBAR_KEY = "ui.show_projects_in_sidebar"
    private const val SHOW_RESOURCE_COLLECTIONS_IN_SIDEBAR_KEY = "ui.show_resource_collections_in_sidebar"
    private const val SHOW_TOKEN_USAGE_CARD_KEY = "ui.show_token_usage_card"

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

    private const val SELECTED_AGENT_KEY = "ui.selected_agent"

    fun getSelectedAgentId(): String? = safeGet(SELECTED_AGENT_KEY, null)?.takeIf { it.isNotBlank() }

    fun setSelectedAgentId(agentId: String) {
        safePut(SELECTED_AGENT_KEY, agentId)
    }

    private const val AGENT_MODE_KEY = "ui.agent_mode"

    /** Last agent mode the user picked; Agent (approvals required) when unset. */
    fun getAgentMode(): AgentMode = AgentMode.fromName(safeGet(AGENT_MODE_KEY, null)) ?: AgentMode.AGENT

    fun setAgentMode(mode: AgentMode) {
        safePut(AGENT_MODE_KEY, mode.name)
    }

    fun getShowPlansInSidebar(): Boolean = safeGetBoolean(SHOW_PLANS_IN_SIDEBAR_KEY, true)

    fun setShowPlansInSidebar(show: Boolean) {
        safePutBoolean(SHOW_PLANS_IN_SIDEBAR_KEY, show)
    }

    fun getShowSkillsInSidebar(): Boolean = safeGetBoolean(SHOW_SKILLS_IN_SIDEBAR_KEY, true)

    fun setShowSkillsInSidebar(show: Boolean) {
        safePutBoolean(SHOW_SKILLS_IN_SIDEBAR_KEY, show)
    }

    fun getShowProjectsInSidebar(): Boolean = safeGetBoolean(SHOW_PROJECTS_IN_SIDEBAR_KEY, true)

    fun setShowProjectsInSidebar(show: Boolean) {
        safePutBoolean(SHOW_PROJECTS_IN_SIDEBAR_KEY, show)
    }

    fun getShowResourceCollectionsInSidebar(): Boolean = safeGetBoolean(SHOW_RESOURCE_COLLECTIONS_IN_SIDEBAR_KEY, true)

    fun setShowResourceCollectionsInSidebar(show: Boolean) {
        safePutBoolean(SHOW_RESOURCE_COLLECTIONS_IN_SIDEBAR_KEY, show)
    }

    fun getShowTokenUsageCard(): Boolean = safeGetBoolean(SHOW_TOKEN_USAGE_CARD_KEY, true)

    fun setShowTokenUsageCard(show: Boolean) {
        safePutBoolean(SHOW_TOKEN_USAGE_CARD_KEY, show)
    }

    private const val CHAT_SIDEBAR_EXPANDED_KEY = "ui.chat_sidebar_expanded"

    /** Whether the main window's sidebar is expanded outside Agents; collapsed until the user expands it. */
    fun getChatSidebarExpanded(): Boolean = safeGetBoolean(CHAT_SIDEBAR_EXPANDED_KEY, false)

    fun setChatSidebarExpanded(expanded: Boolean) {
        safePutBoolean(CHAT_SIDEBAR_EXPANDED_KEY, expanded)
    }

    private const val SIDEBAR_SESSIONS_SORT_OPTION_KEY = "ui.sidebar_sessions_sort_option"
    private const val SIDEBAR_SESSIONS_GROUP_OPTION_KEY = "ui.sidebar_sessions_group_option"

    /** Raw persisted value for the sidebar's sessions sort option (see `SessionSortOption`). */
    fun getSidebarSessionsSortOption(): String? = safeGet(SIDEBAR_SESSIONS_SORT_OPTION_KEY, null)

    fun setSidebarSessionsSortOption(value: String) {
        safePut(SIDEBAR_SESSIONS_SORT_OPTION_KEY, value)
    }

    /** Raw persisted value for the sidebar's sessions group option (see `SessionGroupOption`). */
    fun getSidebarSessionsGroupOption(): String? = safeGet(SIDEBAR_SESSIONS_GROUP_OPTION_KEY, null)

    fun setSidebarSessionsGroupOption(value: String) {
        safePut(SIDEBAR_SESSIONS_GROUP_OPTION_KEY, value)
    }

    private const val DISCOVER_RECENT_FILTER_KEY = "ui.discover.recent_filter"

    /** Raw persisted value for the Discover Recent filter tab (see `RecentFilter`). */
    fun getDiscoverRecentFilter(): String? = safeGet(DISCOVER_RECENT_FILTER_KEY, null)

    fun setDiscoverRecentFilter(value: String) {
        safePut(DISCOVER_RECENT_FILTER_KEY, value)
    }

    // ============================================================
    // GIT  (resettable — the base branch is detected again)
    // ============================================================

    private const val GIT_BASE_KEY_PREFIX = "git.base."
    private const val GIT_BASE_KEY_HASH_CHARS = 16

    /** The base branch chosen for [repoRoot] in the Repository dialog, as a full ref name; null when it is detected. */
    fun getGitBaseRef(repoRoot: Path): String? = safeGet(gitBaseKey(repoRoot), null)?.takeIf { it.isNotBlank() }

    /** Saves [ref], a full ref name, as the base branch of [repoRoot]; null removes it so the base is detected again. */
    fun setGitBaseRef(repoRoot: Path, ref: String?) {
        val key = gitBaseKey(repoRoot)
        if (ref == null) safeRemove(key) else safePut(key, ref)
    }

    /** Keyed by a hash of the path, which can be long and hold characters a property key escapes. */
    private fun gitBaseKey(repoRoot: Path): String {
        val path = repoRoot.toAbsolutePath().normalize().toString()
        val hash = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(Charsets.UTF_8)).toHexString()
        return GIT_BASE_KEY_PREFIX + hash.take(GIT_BASE_KEY_HASH_CHARS)
    }

    // ============================================================
    // LIFECYCLE
    // ============================================================

    /**
     * Clears ALL resettable application preferences (UI layout, onboarding state).
     * Non-resettable fields (launch count, first-use date, analytics consent,
     * update dismissals) are stored in [AccountPreferences] and are NOT affected.
     */
    fun clearAll() {
        runCatching { prefs().clear() }
            .onFailure { log.warn("Preferences.clear() failed: ${it.message ?: it.javaClass.simpleName}") }
        log.info("All resettable application preferences cleared")
    }
}
