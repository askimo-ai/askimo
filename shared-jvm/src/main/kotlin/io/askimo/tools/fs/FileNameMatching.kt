/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.tools.fs

/** Smart filename search: glob patterns for naming-convention variants and result relevance. */
internal object FileNameMatching {
    /**
     * Generate intelligent search patterns for better file discovery
     */
    fun generateIntelligentPatterns(searchTerm: String): List<String> {
        val patterns = mutableListOf<String>()

        // If it's already a glob pattern, use as-is
        if (searchTerm.contains('*') || searchTerm.contains('?') || searchTerm.contains('[')) {
            patterns.add(searchTerm)
            return patterns
        }

        // Strategy 1: Exact filename with any extension
        patterns.add(searchTerm) // Exact name (could be directory)
        patterns.add("$searchTerm.*") // With any extension

        // Strategy 2: Partial matches
        patterns.add("*$searchTerm*") // Contains anywhere
        patterns.add("$searchTerm*") // Starts with
        patterns.add("*$searchTerm") // Ends with

        // Strategy 3: Case variations and common separators
        val variations = generateNameVariations(searchTerm)
        variations.forEach { variation ->
            patterns.add(variation)
            patterns.add("$variation.*")
            patterns.add("*$variation*")
        }

        // Strategy 4: Directory-based patterns
        patterns.add("**/$searchTerm") // In any subdirectory
        patterns.add("**/$searchTerm.*") // File in any subdirectory
        patterns.add("**/*$searchTerm*") // Partial match in any subdirectory

        return patterns.distinct()
    }

    /**
     * Generate naming convention variations
     */
    private fun generateNameVariations(term: String): List<String> {
        val variations = mutableListOf<String>()

        // Original term
        variations.add(term)

        // Convert CamelCase to snake_case
        if (term.matches(Regex(".*[A-Z].*"))) {
            val snakeCase = term.replace(Regex("([a-z])([A-Z])")) { match ->
                "${match.groupValues[1]}_${match.groupValues[2].lowercase()}"
            }.lowercase()
            variations.add(snakeCase)
        }

        // Convert snake_case to CamelCase
        if (term.contains('_')) {
            val camelCase = term.split('_')
                .mapIndexed { index, part ->
                    if (index == 0) {
                        part.lowercase()
                    } else {
                        part.lowercase().replaceFirstChar { it.uppercase() }
                    }
                }
                .joinToString("")
            variations.add(camelCase)

            // Also try PascalCase
            val pascalCase = term.split('_')
                .joinToString("") { part ->
                    part.lowercase().replaceFirstChar { it.uppercase() }
                }
            variations.add(pascalCase)
        }

        // Convert kebab-case variations
        if (term.contains('-')) {
            val camelCase = term.split('-')
                .mapIndexed { index, part ->
                    if (index == 0) {
                        part.lowercase()
                    } else {
                        part.lowercase().replaceFirstChar { it.uppercase() }
                    }
                }
                .joinToString("")
            variations.add(camelCase)

            val snakeCase = term.replace('-', '_')
            variations.add(snakeCase)
        }

        return variations.distinct()
    }

    /**
     * Calculate relevance score for search results
     */
    fun calculateRelevance(
        fileName: String,
        filePath: String,
        searchTerm: String,
        patternIndex: Int,
    ): Double {
        var score = 1.0

        // Exact filename match gets highest score
        if (fileName.equals(searchTerm, ignoreCase = true) ||
            fileName.equals("$searchTerm.*".replace(".*", ""), ignoreCase = true)
        ) {
            score += 5.0
        }

        // Filename starts with search term
        if (fileName.startsWith(searchTerm, ignoreCase = true)) {
            score += 3.0
        }

        // Filename contains search term
        if (fileName.contains(searchTerm, ignoreCase = true)) {
            score += 2.0
        }

        // Earlier patterns get higher scores (more specific patterns first)
        score += (10 - patternIndex) * 0.1

        // Prefer files in root directory over deeply nested ones
        val depth = filePath.count { it == '/' }
        score += (10 - depth) * 0.05

        // Prefer certain file extensions (customizable)
        val extension = fileName.substringAfterLast('.', "").lowercase()
        when (extension) {
            "kt", "java", "py", "js", "ts", "rb" -> score += 0.5

            // Source code
            "md", "txt", "rst" -> score += 0.3

            // Documentation
            "json", "yml", "yaml", "xml" -> score += 0.2 // Config
        }

        return score
    }
}
