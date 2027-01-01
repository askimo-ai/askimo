/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.fs

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FileNameMatchingTest {
    @Test
    fun `explicit globs are used as-is`() {
        assertEquals(listOf("*.md"), FileNameMatching.generateIntelligentPatterns("*.md"))
        assertEquals(listOf("file?.txt"), FileNameMatching.generateIntelligentPatterns("file?.txt"))
    }

    @Test
    fun `plain terms expand to exact, partial and nested patterns`() {
        val patterns = FileNameMatching.generateIntelligentPatterns("config")
        assertEquals(listOf("config", "config.*", "*config*", "config*", "*config"), patterns.take(5))
        assertTrue(patterns.containsAll(listOf("**/config", "**/config.*", "**/*config*")))
        assertEquals(patterns.distinct(), patterns)
    }

    @Test
    fun `naming convention variants are searched too`() {
        assertTrue(FileNameMatching.generateIntelligentPatterns("UserService").contains("user_service.*"))
        assertTrue(
            FileNameMatching.generateIntelligentPatterns("user_service").containsAll(listOf("userService", "UserService")),
        )
        assertTrue(
            FileNameMatching.generateIntelligentPatterns("user-config").containsAll(listOf("userConfig", "user_config")),
        )
    }

    @Test
    fun `relevance prefers name matches, earlier patterns, shallow paths and source files`() {
        fun score(name: String, path: String = name, index: Int = 0) = FileNameMatching.calculateRelevance(name, path, "UserService", index)

        assertTrue(score("UserService.kt") > score("MyUserService.kt"), "prefix beats contains")
        assertTrue(score("MyUserService.kt") > score("Other.kt"), "contains beats no match")
        assertTrue(score("UserService.kt") > score("UserService.kt", path = "a/b/c/UserService.kt"), "shallow beats deep")
        assertTrue(score("UserService.kt", index = 0) > score("UserService.kt", index = 5), "earlier pattern wins")
        assertTrue(score("UserService.kt") > score("UserService.bin"), "source file beats unknown extension")
        assertTrue(score("UserService") > score("UserService.kt"), "exact name match ranks highest")
    }
}
