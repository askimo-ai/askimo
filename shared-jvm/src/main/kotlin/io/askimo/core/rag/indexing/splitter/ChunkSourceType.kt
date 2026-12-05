/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing.splitter

/**
 * Which structure-aware splitting strategy [io.askimo.core.rag.indexing.TextProcessor]
 * should use for a chunk of text, based on the source file's extension.
 */
enum class ChunkSourceType { MARKDOWN, CODE, PLAIN }

/** Resolves a file name to the [ChunkSourceType] that best fits its content. */
object ChunkSourceTypeResolver {
    private val MARKDOWN_EXT = setOf("md", "markdown", "mdx")
    private val CODE_EXT = setOf(
        "kt", "kts", "java", "ts", "tsx", "js", "jsx", "py", "go", "rs",
        "c", "cpp", "h", "hpp", "cs", "rb", "swift", "scala", "php",
    )

    /** File extensions whose declarations are indentation-delimited rather than brace-delimited. */
    val INDENTATION_BASED_EXT = setOf("py")

    fun resolve(fileName: String): ChunkSourceType {
        val ext = extensionOf(fileName)
        return when {
            ext in MARKDOWN_EXT -> ChunkSourceType.MARKDOWN
            ext in CODE_EXT -> ChunkSourceType.CODE
            else -> ChunkSourceType.PLAIN
        }
    }

    fun extensionOf(fileName: String): String = fileName.substringAfterLast('.', "").lowercase()
}
