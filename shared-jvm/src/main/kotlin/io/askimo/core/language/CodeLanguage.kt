/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.language

import java.nio.file.Path

/**
 * Every language the editor recognizes, and the one place that says what each supports.
 *
 * An entry says how files are recognized ([extensions], [fileNames], and fence or alternate names in
 * [aliases]) and lists the features it supports. A feature the language doesn't support is left out:
 * - [family]: languages Find Usages searches together;
 * - [comments]: comment syntax for keyword highlighting and folding;
 * - [highlighting]: how the code highlighter colors it;
 * - [folding]: which fold regions the editor offers;
 * - [navigation]: Go to Definition and Find Usages;
 * - [formatting]: Format Document.
 *
 * To add a language, add an entry here; extensions, file names and aliases must belong to one entry
 * only. Then build: the compiler lists the `when (language)` blocks that must handle the new entry,
 * such as the file badge and, for navigable languages, the declaration rules.
 *
 * [id] follows the Language Server Protocol language identifiers where one exists.
 */
enum class CodeLanguage(
    val id: String,
    val extensions: Set<String>,
    val fileNames: Set<String> = emptySet(),
    val aliases: Set<String> = emptySet(),
    val family: CodeLanguageFamily? = null,
    val comments: CommentSyntax? = null,
    val highlighting: Highlighting? = null,
    val folding: Set<FoldStyle> = emptySet(),
    val navigation: NavigationSpec? = null,
    val formatting: Formatting? = null,
) {
    KOTLIN(
        id = "kotlin",
        extensions = setOf("kt", "kts"),
        family = CodeLanguageFamily.JVM,
        comments = CommentSyntax.C_STYLE_NESTED,
        highlighting = Highlighting.Keywords(HighlightKeywords.KOTLIN),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.KOTLIN),
        formatting = Formatting.BRACE_INDENT,
    ),
    JAVA(
        id = "java",
        extensions = setOf("java"),
        family = CodeLanguageFamily.JVM,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.JAVA),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.JAVA, areDollarInIdentifiersAllowed = true),
        formatting = Formatting.BRACE_INDENT,
    ),
    JAVASCRIPT(
        id = "javascript",
        extensions = setOf("js", "jsx", "mjs", "cjs"),
        aliases = setOf("node"),
        family = CodeLanguageFamily.WEB,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.JAVASCRIPT),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.JAVASCRIPT, areDollarInIdentifiersAllowed = true),
        formatting = Formatting.BRACE_INDENT,
    ),
    TYPESCRIPT(
        id = "typescript",
        extensions = setOf("ts", "tsx", "mts", "cts"),
        family = CodeLanguageFamily.WEB,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.JAVASCRIPT),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.TYPESCRIPT, areDollarInIdentifiersAllowed = true),
        formatting = Formatting.BRACE_INDENT,
    ),
    PYTHON(
        id = "python",
        extensions = setOf("py", "pyi", "pyw"),
        aliases = setOf("python3"),
        family = CodeLanguageFamily.PYTHON,
        comments = CommentSyntax.HASH,
        highlighting = Highlighting.Keywords(HighlightKeywords.PYTHON),
        folding = setOf(FoldStyle.BRACKETS, FoldStyle.INDENTATION),
        navigation = NavigationSpec(ReservedWords.PYTHON),
    ),
    GO(
        id = "go",
        extensions = setOf("go"),
        aliases = setOf("golang"),
        family = CodeLanguageFamily.GO,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.GO),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.GO),
        formatting = Formatting.BRACE_INDENT,
    ),
    RUST(
        id = "rust",
        extensions = setOf("rs"),
        family = CodeLanguageFamily.RUST,
        comments = CommentSyntax.C_STYLE_NESTED,
        highlighting = Highlighting.Keywords(HighlightKeywords.RUST),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.RUST),
        formatting = Formatting.BRACE_INDENT,
    ),
    C(
        id = "c",
        extensions = setOf("c"),
        family = CodeLanguageFamily.C_FAMILY,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.C),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.C),
        formatting = Formatting.BRACE_INDENT,
    ),
    CPP(
        id = "cpp",
        // Headers are C++ because its keywords include C's.
        extensions = setOf("cpp", "cc", "cxx", "c++", "h", "hpp", "hh", "hxx", "h++", "ipp", "inl", "tpp"),
        family = CodeLanguageFamily.C_FAMILY,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.CPP),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.CPP),
        formatting = Formatting.BRACE_INDENT,
    ),
    CSHARP(
        id = "csharp",
        extensions = setOf("cs", "csx"),
        aliases = setOf("c#"),
        family = CodeLanguageFamily.DOTNET,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.CSHARP),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.CSHARP),
        formatting = Formatting.BRACE_INDENT,
    ),
    RUBY(
        id = "ruby",
        extensions = setOf("rb", "rake", "gemspec", "ru"),
        fileNames = setOf("Rakefile", "Gemfile"),
        family = CodeLanguageFamily.RUBY,
        comments = CommentSyntax.HASH,
        highlighting = Highlighting.Keywords(HighlightKeywords.RUBY),
        navigation = NavigationSpec(ReservedWords.RUBY),
    ),
    PHP(
        id = "php",
        extensions = setOf("php", "phtml"),
        family = CodeLanguageFamily.PHP,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.PHP),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.PHP),
        formatting = Formatting.BRACE_INDENT,
    ),
    SWIFT(
        id = "swift",
        extensions = setOf("swift"),
        family = CodeLanguageFamily.SWIFT,
        comments = CommentSyntax.C_STYLE,
        highlighting = Highlighting.Keywords(HighlightKeywords.SWIFT),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.SWIFT),
        formatting = Formatting.BRACE_INDENT,
    ),
    SHELL(
        id = "shellscript",
        extensions = setOf("sh", "bash", "zsh", "ksh", "fish"),
        aliases = setOf("shell"),
        family = CodeLanguageFamily.SHELL,
        comments = CommentSyntax.HASH,
        highlighting = Highlighting.Keywords(HighlightKeywords.SHELL),
        folding = setOf(FoldStyle.BRACKETS),
        navigation = NavigationSpec(ReservedWords.SHELL),
    ),
    SQL(
        id = "sql",
        extensions = setOf("sql"),
        aliases = setOf("mysql", "postgres", "postgresql", "sqlite"),
        family = CodeLanguageFamily.SQL,
        comments = CommentSyntax.SQL,
        highlighting = Highlighting.Keywords(HighlightKeywords.SQL),
        navigation = NavigationSpec(ReservedWords.SQL, isCaseInsensitive = true),
    ),
    JSON(
        id = "json",
        extensions = setOf("json"),
        highlighting = Highlighting.Json,
        folding = setOf(FoldStyle.BRACKETS),
        formatting = Formatting.JSON,
    ),
    XML(id = "xml", extensions = setOf("xml", "xsd", "xsl", "xslt"), highlighting = Highlighting.Markup),
    HTML(id = "html", extensions = setOf("html", "htm"), highlighting = Highlighting.Markup),
    SVG(id = "svg", extensions = setOf("svg"), highlighting = Highlighting.Markup),
    YAML(
        id = "yaml",
        extensions = setOf("yaml", "yml"),
        comments = CommentSyntax.HASH,
        highlighting = Highlighting.Yaml,
        folding = setOf(FoldStyle.INDENTATION),
    ),
    TOML(
        id = "toml",
        extensions = setOf("toml"),
        comments = CommentSyntax.HASH,
        highlighting = Highlighting.Keywords(HighlightKeywords.TOML),
    ),
    PROPERTIES(id = "properties", extensions = setOf("properties"), highlighting = Highlighting.Properties),
    BATCH(
        id = "bat",
        extensions = setOf("bat", "cmd"),
        aliases = setOf("batch", "batchfile", "dos"),
        highlighting = Highlighting.Batch,
    ),

    // Recognized for file badges and Find Usages families only.
    SCALA(id = "scala", extensions = setOf("scala", "sc"), family = CodeLanguageFamily.JVM),
    GROOVY(id = "groovy", extensions = setOf("groovy"), family = CodeLanguageFamily.JVM),
    GRADLE(id = "gradle", extensions = setOf("gradle"), family = CodeLanguageFamily.JVM),
    DART(id = "dart", extensions = setOf("dart")),
    VUE(id = "vue", extensions = setOf("vue"), family = CodeLanguageFamily.WEB),
    SVELTE(id = "svelte", extensions = setOf("svelte"), family = CodeLanguageFamily.WEB),
    ASTRO(id = "astro", extensions = setOf("astro"), family = CodeLanguageFamily.WEB),
    CSS(id = "css", extensions = setOf("css", "scss", "sass", "less")),
    MARKDOWN(id = "markdown", extensions = setOf("md", "markdown")),
    RESTRUCTURED_TEXT(id = "restructuredtext", extensions = setOf("rst")),
    PLAIN_TEXT(id = "plaintext", extensions = setOf("txt")),
    OBJECTIVE_C(id = "objective-c", extensions = setOf("m", "mm"), family = CodeLanguageFamily.C_FAMILY),
    FSHARP(id = "fsharp", extensions = setOf("fs"), family = CodeLanguageFamily.DOTNET),
    VISUAL_BASIC(id = "vb", extensions = setOf("vb"), family = CodeLanguageFamily.DOTNET),
    RAZOR(id = "razor", extensions = setOf("razor", "cshtml"), family = CodeLanguageFamily.DOTNET),
    ERB(id = "erb", extensions = setOf("erb"), family = CodeLanguageFamily.RUBY),
    ;

    /** True when Go to Definition and Find Usages understand this language. */
    val isNavigable: Boolean get() = navigation != null

    /** True when Format Document can format this language. */
    val isFormattable: Boolean get() = formatting != null

    companion object {
        private val byFileName: Map<String, CodeLanguage> by lazy {
            entries.flatMap { language -> language.fileNames.map { it.lowercase() to language } }.toMap()
        }
        private val byExtension: Map<String, CodeLanguage> by lazy {
            entries.flatMap { language -> language.extensions.map { it.lowercase() to language } }.toMap()
        }
        private val byName: Map<String, CodeLanguage> by lazy {
            entries.flatMap { language ->
                (language.aliases + language.extensions + language.id).map { it.lowercase() to language }
            }.toMap()
        }

        /** The language of [path] from its file name or extension, or null when it isn't recognized. */
        fun fromPath(path: Path): CodeLanguage? = path.fileName?.let { fromFileName(it.toString()) }

        /** The language of [fileName] (no directories), matched case-insensitively. */
        fun fromFileName(fileName: String): CodeLanguage? {
            val name = fileName.lowercase()
            byFileName[name]?.let { return it }
            val extension = name.substringAfterLast('.', missingDelimiterValue = "")
            return if (extension.isEmpty()) null else byExtension[extension]
        }

        /**
         * The language named by [hint]: an id, alias or extension, or a file name. Accepts Markdown fence
         * info such as `go title=main.go`, where only the first word names the language.
         */
        fun resolve(hint: String?): CodeLanguage? {
            val token = hint?.run {
                trim()
                    .lowercase()
                    .substringBefore(' ')
                    .substringBefore('\t')
                    .substringBefore(',')
                    .substringBefore('{')
                    .takeIf { it.isNotEmpty() }
            }
                ?: return null
            return byName[token] ?: fromFileName(token)
        }
    }
}
