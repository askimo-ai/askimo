/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.preferences

import io.askimo.core.agent.AgentMode
import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safeGet
import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safeGetBoolean
import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safePut
import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safePutBoolean
import io.askimo.ui.common.preferences.ApplicationPreferenceStore.safeRemove
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Resettable application preferences, including onboarding, UI visibility, and Git settings.
 */
object ApplicationPreferences {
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

    private const val SHOW_PLANS_IN_SIDEBAR_KEY = "ui.show_plans_in_sidebar"
    private const val SHOW_SKILLS_IN_SIDEBAR_KEY = "ui.show_skills_in_sidebar"
    private const val SHOW_PROJECTS_IN_SIDEBAR_KEY = "ui.show_projects_in_sidebar"
    private const val SHOW_RESOURCE_COLLECTIONS_IN_SIDEBAR_KEY = "ui.show_resource_collections_in_sidebar"
    private const val SHOW_TOKEN_USAGE_CARD_KEY = "ui.show_token_usage_card"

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
     * Clears ALL resettable application preferences, including [PanelLayoutPreferences].
     * Non-resettable fields (launch count, first-use date, analytics consent,
     * update dismissals) are stored in [AccountPreferences] and are NOT affected.
     */
    fun clearAll() {
        ApplicationPreferenceStore.clear()
    }
}
