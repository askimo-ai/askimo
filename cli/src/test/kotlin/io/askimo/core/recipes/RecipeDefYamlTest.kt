/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.recipes

import io.askimo.cli.recipes.RecipeDef
import io.askimo.core.util.Yaml.yamlMapper
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class RecipeDefYamlTest {
    private fun conditionOf(key: String): String? {
        val yaml =
            """
            name: demo
            system: sys
            userTemplate: hi
            postActions:
              - $key: "{{dry_run|false}} == false"
                call:
                  tool: noop
            """.trimIndent()
        return yamlMapper.readValue(yaml, RecipeDef::class.java).postActions.single().condition
    }

    @Test
    fun `post action condition is read from when_ key`() {
        assertEquals("{{dry_run|false}} == false", conditionOf("when_"))
    }

    @Test
    fun `post action condition is read from when key`() {
        assertEquals("{{dry_run|false}} == false", conditionOf("when"))
    }
}
