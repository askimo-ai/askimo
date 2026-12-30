/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.cli.autocompleter

import io.askimo.core.context.ParamKey
import org.jline.reader.Candidate
import org.jline.reader.Completer
import org.jline.reader.LineReader
import org.jline.reader.ParsedLine

/**
 * Auto completer for CLI commands and their parameters.
 * Provides completion for all available CLI commands and their respective parameters.
 */
class CliCommandCompleter : Completer {
    companion object {
        // Define available commands with their descriptions
        private val COMMANDS =
            mapOf(
                ":help" to "Show help information for all available commands",
                ":config" to "Display current configuration settings",
                ":params" to "List all available session parameters",
                ":set-param" to "Set a session parameter value",
                ":providers" to "List all available AI providers",
                ":set-provider" to "Set the active AI provider",
                ":models" to "Show available models for the current provider",
                ":copy" to "Copy the last response to clipboard",
                ":clear-memory" to "Clear the conversation memory",
                ":create-project" to "Create a new project",
                ":projects" to "List all available projects",
                ":use-project" to "Set the active project",
                ":delete-project" to "Delete a project",
                ":create-recipe" to "Create a new recipe",
                ":delete-recipe" to "Delete a recipe",
                ":recipes" to "List all available recipes",
                ":delete-all-projects" to "Delete all projects",
                ":history" to "Show command history",
                ":agent" to "Run coding assistant for code modifications, documentation, refactoring",
            )

        private const val MAX_SUGGESTIONS = 5
    }

    override fun complete(
        reader: LineReader,
        line: ParsedLine,
        candidates: MutableList<Candidate>,
    ) {
        val words = line.words()
        if (words.isEmpty()) return

        when (words.size) {
            1 -> completeCommandNames(words[0], candidates)

            2 -> {
                // Complete parameters for commands that need them
                if (words[0] == ":set-param") {
                    completeParamNames(candidates)
                }
            }

            3 -> {
                // Complete values for set-param command
                if (words[0] == ":set-param") {
                    completeParamValues(words[1], candidates)
                }
            }
        }
    }

    private fun completeCommandNames(
        partial: String,
        candidates: MutableList<Candidate>,
    ) {
        val tempCandidates = mutableListOf<Candidate>()

        // Try exact prefix matching for complete commands (highest priority)
        COMMANDS.forEach { (command, description) ->
            if (command.startsWith(partial, ignoreCase = true)) {
                tempCandidates.add(
                    Candidate(
                        command,
                        command,
                        null,
                        description,
                        null,
                        null,
                        false,
                    ),
                )
            }
        }

        // Also suggest commands that contain the partial text in any word segment
        if (partial.startsWith(":") && partial.length > 1) {
            addSegmentMatches(partial.substring(1), tempCandidates)
        }

        // Also suggest incremental completions for compound commands (existing logic)
        if (partial.startsWith(":") && partial.length > 1 && tempCandidates.size < MAX_SUGGESTIONS) {
            addIncrementalCompletions(partial, tempCandidates)
        }

        // Add only top 5 suggestions to the main candidates list
        candidates.addAll(tempCandidates.take(MAX_SUGGESTIONS))
    }

    private fun addSegmentMatches(
        partialWithoutColon: String,
        tempCandidates: MutableList<Candidate>,
    ) {
        COMMANDS.keys.forEach { command ->
            // Check if any word segment in the command starts with the partial
            val commandParts = command.substring(1).split("-") // Remove : and split by -
            val hasMatchingSegment =
                commandParts.any { part ->
                    part.startsWith(partialWithoutColon, ignoreCase = true)
                }

            // Only suggest if we haven't already added this command through exact prefix matching
            val isAlreadyAdded = tempCandidates.any { it.value() == command }

            if (hasMatchingSegment && !isAlreadyAdded && tempCandidates.size < MAX_SUGGESTIONS) {
                tempCandidates.add(
                    Candidate(
                        command,
                        command,
                        null,
                        COMMANDS[command].orEmpty(),
                        null,
                        null,
                        false,
                    ),
                )
            }
        }
    }

    private fun addIncrementalCompletions(
        partial: String,
        tempCandidates: MutableList<Candidate>,
    ) {
        val partialWithoutColon = partial.substring(1)

        // Find commands that start with the partial and suggest the next word segment
        for (command in COMMANDS.keys) {
            if (tempCandidates.size >= MAX_SUGGESTIONS) continue

            val commandWithoutColon = command.substring(1)
            if (commandWithoutColon.startsWith(partialWithoutColon, ignoreCase = true) &&
                commandWithoutColon.length > partialWithoutColon.length &&
                !command.equals(partial, ignoreCase = true) // Don't suggest if it's already an exact match
            ) {
                // Find the next word boundary (hyphen or end)
                val remaining = commandWithoutColon.substring(partialWithoutColon.length)
                val nextHyphen = remaining.indexOf('-')

                val nextSegment =
                    if (nextHyphen != -1) {
                        remaining.substring(0, nextHyphen + 1) // Include the hyphen
                    } else {
                        remaining // Rest of the word
                    }

                val suggestion = partial + nextSegment

                // Only add if this creates a partial command (not a complete one we already added)
                if (suggestion != command) {
                    val description = "Complete to: $command"

                    // Avoid duplicate suggestions
                    if (tempCandidates.none { it.value() == suggestion }) {
                        tempCandidates.add(
                            Candidate(
                                suggestion,
                                suggestion,
                                null,
                                description,
                                null,
                                null,
                                false,
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun completeParamNames(candidates: MutableList<Candidate>) {
        // Complete parameter names for set-param command
        val tempCandidates = mutableListOf<Candidate>()
        ParamKey.all().forEach { param ->
            tempCandidates.add(
                Candidate(
                    param.key,
                    param.key,
                    null,
                    "${param.type} – ${param.description}",
                    null,
                    null,
                    false,
                ),
            )
        }
        candidates.addAll(tempCandidates.take(MAX_SUGGESTIONS))
    }

    private fun completeParamValues(
        paramInput: String,
        candidates: MutableList<Candidate>,
    ) {
        val param = ParamKey.fromInput(paramInput)
        val tempCandidates = mutableListOf<Candidate>()
        param?.suggestions.orEmpty().forEach {
            tempCandidates.add(Candidate(it, it, null, null, null, null, false))
        }
        candidates.addAll(tempCandidates.take(MAX_SUGGESTIONS))
    }
}
