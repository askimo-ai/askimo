/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.cli

import io.askimo.cli.commands.CommandHandler
import io.askimo.cli.commands.CommandHandlerTestBase
import io.askimo.cli.commands.HelpCommandHandler
import org.jline.reader.ParsedLine
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatCliDispatchTest : CommandHandlerTestBase() {

    @Test
    fun `composite commands run in argument order before recipe dispatch`() {
        val calls = mutableListOf<String>()
        val handlers = listOf(handler(":first", calls), handler(":second", calls))
        val args = arrayOf("--second", "two", "--first", "one", "-r", "recipe")

        assertTrue(dispatchNonInteractiveCommands(args, handlers))
        assertEquals(listOf(":second:two", ":first:one,-r,recipe"), calls)
    }

    @Test
    fun `single command dispatches its arguments and unmatched flags fall through`() {
        val calls = mutableListOf<String>()
        val handlers = listOf(handler(":first", calls))
        assertTrue(dispatchNonInteractiveCommands(arrayOf("--first", "value"), handlers))
        assertEquals(listOf(":first:value"), calls)
        assertFalse(dispatchNonInteractiveCommands(arrayOf("--unknown", "-r", "recipe"), handlers))
    }

    @Test
    fun `recipe arguments retain existing flag and override filtering`() {
        assertEquals(listOf("alpha", "value", "omega"), arrayOf("-r", "name", "alpha", "--set", "value", "x=y", "-x", "omega").recipeExternalArgs("-r", "--recipe"))
        assertEquals(listOf("file-arg"), arrayOf("--recipe-file", "a.yml", "file-arg").recipeExternalArgs("-f", "--recipe-file"))
        assertEquals(emptyList(), arrayOf("--recipe").recipeExternalArgs("-r", "--recipe"))
        assertEquals(mapOf("model" to "new", "temperature" to "0.5"), arrayOf("--set", "model=old", "--set", "temperature=0.5", "--set", "model=new", "--set", "invalid").extractOverrides("--set"))
    }

    @Test
    fun `help runs in non-interactive mode`() {
        val help = HelpCommandHandler()
        help.setCommands(listOf(help))
        assertTrue(dispatchNonInteractiveCommands(arrayOf("--help", "-r", "recipe"), listOf(help)))
        assertTrue(getOutput().contains("Available commands (non-interactive mode)"))
    }

    @Test
    fun `exit recognizes existing command spellings`() {
        for (command in listOf("exit", " EXIT ", "quit", "Quit", ":exit", ":quit")) {
            assertTrue(isExitCommand(command), command)
        }
        for (command in listOf(":EXIT", ":QUIT", "exit now", ":unknown")) {
            assertFalse(isExitCommand(command), command)
        }
    }

    private fun handler(name: String, calls: MutableList<String>) = object : CommandHandler {
        override val keyword = name
        override val description = "test"
        override fun handle(line: ParsedLine) {
            calls += "$name:${line.words().drop(1).joinToString(",")}"
        }
    }
}
