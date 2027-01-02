/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.cli.commands

import io.askimo.cli.recipes.PostAction
import io.askimo.cli.recipes.RecipeDef
import io.askimo.cli.recipes.ToolRegistry
import io.askimo.cli.recipes.VarCall
import io.askimo.core.logging.display
import io.askimo.core.logging.displayError
import io.askimo.core.logging.logger
import io.askimo.core.util.AskimoHome
import io.askimo.core.util.Yaml.yamlMapper
import org.jline.reader.ParsedLine
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText

class CreateRecipeCommandHandler : CommandHandler {
    private val log = logger<CreateRecipeCommandHandler>()
    override val keyword: String = ":create-recipe"
    override val description: String =
        "Usage: :create-recipe <name?> -f <file.yml> OR :create-recipe <name?> -i\n" +
            "Create a provider-agnostic recipe from a YAML template or interactively.\n" +
            "Template mode: :create-recipe <name?> -f <file.yml>\n" +
            "Interactive mode: :create-recipe <name?> -i (guided prompts)"

    override fun handle(line: ParsedLine) {
        val args = line.words().drop(1)
        val isInteractive = args.any { it == "-i" || it == "--interactive" }

        // If no -f and not interactive, show usage (retain previous behavior expected by tests)
        val hasTemplateFlag = args.contains("-f") || args.contains("--file")
        if (!hasTemplateFlag && !isInteractive) {
            log.display("Usage: :create-recipe <name?> -f <file.yml> OR :create-recipe <name?> -i")
            return
        }

        if (isInteractive) {
            interactiveCreate(args)
            return
        }

        val (maybeName, templatePath) =
            parseArgs(args) ?: run {
                log.display("Usage: :create-recipe <name?> -f <file.yml> OR :create-recipe <name?> -i")
                return
            }

        val src = expandHome(templatePath)
        if (!src.exists()) {
            log.display("❌ Template not found: $src")
            return
        }

        val defFromFile =
            try {
                yamlMapper.readValue(src.readText(), RecipeDef::class.java)
            } catch (e: Exception) {
                log.display("❌ Invalid YAML (${e.message ?: e.javaClass.simpleName})")
                return
            }

        val name =
            when {
                !maybeName.isNullOrBlank() -> maybeName

                defFromFile.name.isNotBlank() -> defFromFile.name

                else -> {
                    log.display("❌ Recipe name missing. Provide it as first arg or in YAML `name:`.")
                    return
                }
            }

        writeRecipe(defFromFile.copy(name = name))
    }

    // --- Interactive creation path ---
    private fun interactiveCreate(args: List<String>) {
        log.display(
            """
            🧪 Interactive recipe creation (PoC)
            Press Enter to accept defaults. Type END on its own line to finish multi-line sections.
            You can use placeholders like {{arg1}}, {{arg2}} for external arguments passed when running the recipe,
            and {{varName}} for variables you define below.

            Example variable (file summarizer):
              file_content:
                tool: readFile
                args: ["{{arg1}}"]

            System example:
              You are an expert writer. Summarize {{file_content}}

            User template example:
              File path: {{arg1}}
              Content:
              {{file_content}}

            (Order matters: variables are resolved in the order you add them.)
            """.trimIndent(),
        )
        val reader = BufferedReader(InputStreamReader(System.`in`))

        val maybeNameArg = args.firstOrNull()?.takeIf { !it.startsWith("-") }
        val name = ask(reader, "Name", maybeNameArg ?: "myRecipe")
        val description = ask(reader, "Description", "Interactive recipe")
        val versionStr = ask(reader, "Version", "1")
        val version = versionStr.toIntOrNull() ?: 1

        val availableTools = ToolRegistry.defaults().keys().sorted()
        val allowedTools = readAllowedTools(reader, availableTools)
        val vars = readVariables(reader, availableTools)

        val systemDefault = "You are an assistant."
        val system =
            captureMultiline(
                reader = reader,
                label = "system section",
                default = systemDefault,
                help =
                "System section: High-level role, constraints, formatting rules.\n" +
                    "It is prepended internally above the user prompt.\n" +
                    "You may reference variables (e.g. {{file_content}}) or args ({{arg1}}).\n" +
                    "Avoid user-specific transient details; keep reusable.",
            )

        val userTemplateDefault = "Input: {{arg1}}\nPlease respond."
        val userTemplate =
            captureMultiline(
                reader = reader,
                label = "userTemplate section",
                default = userTemplateDefault,
                help =
                "User template: Main task content shown to the model.\n" +
                    "Include contextual variables: e.g. \n  File path: {{arg1}}\n  Content:\n  {{file_content}}\n" +
                    "Use placeholders {{argN}} for invocation-time arguments.\n" +
                    "Don't include SYSTEM: or USER: headers; they are added automatically.",
            )

        val def =
            RecipeDef(
                name = name,
                version = version,
                description = description.ifBlank { null },
                allowedTools = allowedTools,
                vars = vars.toMap(),
                system = system,
                userTemplate = userTemplate,
                postActions = emptyList<PostAction>(),
                defaults = emptyMap(),
            )

        writeRecipe(def)
    }

    private fun ask(reader: BufferedReader, prompt: String, default: String? = null): String {
        val suffix = if (default != null) " [$default]" else ""
        print("$prompt$suffix: ")
        val line = reader.readLine()?.trim().orEmpty()
        return if (line.isEmpty() && default != null) default else line
    }

    private fun readAllowedTools(reader: BufferedReader, availableTools: List<String>): List<String> {
        log.display("Available tools: ${availableTools.joinToString(", ")}")
        log.display(
            "Allowed tools help: Leave blank for ALL tools. Provide a comma list to restrict. Example: readFile,writeFile.\n" +
                "If you restrict and then reference a tool outside the list, execution will error.",
        )
        val toolsInput = ask(reader, "Allowed tools (comma-separated, blank = ALL)", "")
        return toolsInput
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .also { list ->
                val unknown = list.filterNot { it in availableTools }
                if (unknown.isNotEmpty()) log.display("⚠️ Unknown tools ignored: ${unknown.joinToString(", ")}")
            }.filter { it in availableTools }
    }

    private fun readVariables(reader: BufferedReader, availableTools: List<String>): Map<String, VarCall> {
        val vars = mutableMapOf<String, VarCall>()
        log.display(
            "Variables section: Each variable resolves BEFORE prompts are rendered.\n" +
                "Use them to fetch context (diffs, file content, git status, etc.).\n" +
                "Args may include placeholders ({{arg1}}, {{otherVar}}) which are substituted before the tool runs.\n" +
                "Enter '?' as variable name to show a quick example again.",
        )
        while (ask(reader, "Add variable? (y/n)", if (vars.isEmpty()) "y" else "n").lowercase() == "y") {
            var varName = ask(reader, "  Variable name", "var${vars.size + 1}")
            if (varName == "?") {
                log.display(
                    "Example:\n  file_content:\n    tool: readFile\n    args: [\"{{arg1}}\"]\n  diff:\n    tool: stagedDiff\n    args: [\"--no-color\"]",
                )
                varName = ask(reader, "  Variable name", "var${vars.size + 1}")
            }
            val nameError = when {
                varName.isBlank() -> "  Skipped (blank name)."

                !varName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) ->
                    "  ❌ Invalid name '$varName' (must match [A-Za-z_][A-Za-z0-9_]*). Skipping."

                else -> null
            }
            if (nameError != null) {
                log.display(nameError)
                continue
            }
            val toolName = ask(reader, "  Tool name", availableTools.firstOrNull() ?: "readFile")
            if (toolName in availableTools) {
                val argsRaw = ask(reader, "  Args (comma-separated; placeholders allowed; blank = none)", "")
                val argList = argsRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val call =
                    if (argList.isEmpty()) {
                        VarCall(tool = toolName, args = null)
                    } else {
                        VarCall(tool = toolName, args = argList)
                    }
                if (vars.containsKey(varName)) log.display("  ⚠️ Overwriting existing variable '$varName'.")
                vars[varName] = call
            } else {
                log.display("  ❌ Unknown tool '$toolName'. Skipping.")
            }
        }
        return vars
    }

    private fun captureMultiline(reader: BufferedReader, label: String, default: String, help: String): String {
        log.display(help)
        log.display("Type END on a new line to finish entering $label. Leaving blank uses default.")
        val lines = mutableListOf<String>()
        while (true) {
            val ln = reader.readLine() ?: break
            if (ln.trim() == "END") break
            lines += ln
        }
        val text = lines.joinToString("\n").trim()
        return text.ifBlank { default }
    }

    private fun writeRecipe(def: RecipeDef) {
        val targetDir = AskimoHome.recipesDir()
        try {
            Files.createDirectories(targetDir)
        } catch (e: Exception) {
            log.displayError("❌ Cannot create recipes dir: $targetDir", e)
            return
        }

        val dst = targetDir.resolve("${def.name}.yml")
        val isFilePresent = Files.exists(dst)
        if (isFilePresent) {
            log.display("⚠️ Recipe '${def.name}' already exists at $dst")
            log.display("Do you want to overwrite it? (y/n): ")
            val response = readlnOrNull()?.run { trim().lowercase() }
            if (response != "y" && response != "yes") {
                log.display("Operation cancelled. Choose a different name or delete the existing recipe first.")
                return
            }
        }

        val yamlOut =
            try {
                yamlMapper.writerWithDefaultPrettyPrinter().writeValueAsString(def)
            } catch (e: Exception) {
                log.displayError("❌ Failed to serialize YAML (${e.message ?: e.javaClass.simpleName})", e)
                return
            }

        try {
            Files.writeString(dst, yamlOut)
        } catch (e: Exception) {
            log.displayError("❌ Failed to write: $dst (${e.message ?: e.javaClass.simpleName})", e)
            return
        }

        val action = if (isFilePresent) "Updated" else "Registered"
        log.display("✅ $action recipe '${def.name}' at $dst")
        log.display("➡  Run: askimo -r ${def.name} <arguments>")
    }

    private fun parseArgs(args: List<String>): Pair<String?, String>? {
        var name: String? = null
        var template: String? = null
        var i = 0
        if (args.isNotEmpty() && !args[0].startsWith("-")) {
            name = args[0]
            i = 1
        }
        while (i < args.size) {
            when (args[i]) {
                "-f", "--file" -> {
                    if (i + 1 < args.size) {
                        template = args[i + 1]
                        i += 2
                    } else {
                        return null
                    }
                }

                "-i", "--interactive" -> {
                    i++
                }

                else -> return null
            }
        }
        return if (!template.isNullOrBlank()) name to template else null
    }

    private fun expandHome(raw: String): Path = AskimoHome.expandTilde(raw)
}
