/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core

import java.util.Properties

object VersionInfo {
    private val props: Properties by lazy {
        Properties().apply {
            VersionInfo::class.java.getResourceAsStream("/about.properties")?.use { load(it) }
        }
    }

    val name: String = props.getProperty("name", "Askimo")
    val version: String = props.getProperty("version", "unknown")
    val author: String = props.getProperty("author", "unknown")
    val buildDate: String = props.getProperty("buildDate", "unknown")
    val license: String = props.getProperty("license", "unknown")
    val homepage: String = props.getProperty("homepage", "unknown")
    val buildJdk: String = props.getProperty("buildJdk", "unknown")

    // Runtime info (useful for native vs jar runs)
    val runtimeVm: String = System.getProperty("java.vm.name") ?: "unknown"
    val runtimeVersion: String = System.getProperty("java.version") ?: "unknown"
}
