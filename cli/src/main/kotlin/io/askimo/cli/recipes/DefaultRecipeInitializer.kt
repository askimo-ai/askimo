/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.cli.recipes

import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome
import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.io.path.writeText

object DefaultRecipeInitializer {
    private val log = logger<DefaultRecipeInitializer>()

    private val bundledTemplates = listOf("gitcommit.yml", "summarize.yml")

    fun initializeDefaultTemplates() {
        val recipesDir = AskimoHome.recipesDir()

        // Ensure recipes directory exists
        if (!recipesDir.exists()) {
            Files.createDirectories(recipesDir)
        }

        bundledTemplates.forEach { templateName ->
            val recipePath = recipesDir.resolve(templateName)

            // Only create if it doesn't exist (preserve user customizations)
            if (!recipePath.exists()) {
                val resourceContent = javaClass.classLoader
                    .getResourceAsStream("templates/$templateName")
                    ?.run { readBytes().toString(Charsets.UTF_8) }

                if (resourceContent != null) {
                    recipePath.writeText(resourceContent)
                    log.debug("Created default template: $recipePath")
                } else {
                    log.debug("Could not load bundled template: $templateName")
                }
            }
        }
    }
}
