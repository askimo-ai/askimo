/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.agent

/**
 * A curated, built-in pointer to a GitHub repository that hosts a skill pack
 * (folders with `skill.md` files) compatible with [SkillImporter.importFromGitHub].
 *
 * This list is intentionally static (no network calls) — it's just a shortcut so
 * users discover well-known skill packs without having to search GitHub first.
 * Picking an entry only pre-fills the import URL; the normal clone/import flow
 * still runs afterward.
 */
data class PopularSkillRepo(
    val name: String,
    val url: String,
    val descriptionKey: String,
)

/**
 * Built-in list of popular skill-pack repositories shown as quick-pick suggestions
 * in the "Import from GitHub" dialog.
 *
 * [PopularSkillRepo.descriptionKey] is an i18n message key (resolved via `stringResource`
 * in the UI layer) rather than a hardcoded string, so descriptions are localized like the
 * rest of the UI — see `messages*.properties` for translations.
 */
object PopularSkillRepos {
    val all: List<PopularSkillRepo> = listOf(
        PopularSkillRepo(
            name = "anthropics/skills",
            url = "https://github.com/anthropics/skills",
            descriptionKey = "settings.agents.popular.repo.anthropics.description",
        ),
        PopularSkillRepo(
            name = "obra/superpowers",
            url = "https://github.com/obra/superpowers",
            descriptionKey = "settings.agents.popular.repo.superpowers.description",
        ),
        PopularSkillRepo(
            name = "K-Dense-AI/scientific-agent-skills",
            url = "https://github.com/K-Dense-AI/scientific-agent-skills",
            descriptionKey = "settings.agents.popular.repo.scientific.description",
        ),
        PopularSkillRepo(
            name = "coreyhaines31/marketingskills",
            url = "https://github.com/coreyhaines31/marketingskills",
            descriptionKey = "settings.agents.popular.repo.marketing.description",
        ),
        PopularSkillRepo(
            name = "addyosmani/agent-skills",
            url = "https://github.com/addyosmani/agent-skills",
            descriptionKey = "settings.agents.popular.repo.engineering.description",
        ),
    )
}
