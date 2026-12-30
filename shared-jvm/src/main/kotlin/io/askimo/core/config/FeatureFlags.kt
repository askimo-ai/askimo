/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.config

/**
 * Feature flags for controlling feature availability across Askimo editions.
 *
 * Initialize at app startup via [FeatureFlags.initialize].
 */
data class FeatureFlagsConfig(
    val arePlansEnabled: Boolean = true,
    val areAgentsEnabled: Boolean = true,
    val areProjectsEnabled: Boolean = true,
    val isDiscoverEnabled: Boolean = true,
    val isMcpIntegrationEnabled: Boolean = true,
    val isRagEnabled: Boolean = true,
)

/**
 * Singleton accessor for feature flags.
 */
object FeatureFlags {
    @Volatile
    private var config: FeatureFlagsConfig = FeatureFlagsConfig()

    /**
     * Initialize feature flags at app startup.
     * Call once from Main.kt before any UI is rendered.
     */
    fun initialize(config: FeatureFlagsConfig) {
        this.config = config
    }

    val arePlansEnabled: Boolean get() = config.arePlansEnabled
    val areAgentsEnabled: Boolean get() = config.areAgentsEnabled
    val areProjectsEnabled: Boolean get() = config.areProjectsEnabled
    val isMcpIntegrationEnabled: Boolean get() = config.isMcpIntegrationEnabled
    val isRagEnabled: Boolean get() = config.isRagEnabled
}
