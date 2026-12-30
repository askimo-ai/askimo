/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.navigation

import io.askimo.core.language.CodeLanguage
import io.askimo.core.search.workspace.WorkspaceSearchOffsets

/**
 * Text heuristics that tell whether a match of a symbol declares it. They look only at the
 * match's line, split into the text [before][isDeclaration] and after the symbol, so they can
 * be wrong; the results are labelled as text matches.
 */
internal object DeclarationPatterns {
    private fun interface Rule {
        fun matches(symbol: String, before: String, after: String): Boolean
    }

    private fun rule(before: String, after: String? = null, ignoreCase: Boolean = false): Rule {
        val options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        val beforeRegex = Regex(before, options)
        val afterRegex = after?.let { Regex(it, options) }
        return Rule { _, b, a -> beforeRegex.containsMatchIn(b) && (afterRegex == null || afterRegex.containsMatchIn(a)) }
    }

    private fun Rule.forSymbols(pattern: Regex): Rule = Rule { symbol, b, a -> pattern.matches(symbol) && matches(symbol, b, a) }

    private val UPPER_CASE = Regex("""[A-Z][A-Z0-9_]*""")
    private val CAPITALIZED = Regex("""[A-Z]\w*""")

    // `for (x in xs)`, `for x in xs`, `for (i, x) in`, `for (const x of xs)`.
    private val FOR_LOOP = rule(
        """\bfor\s*\(?\s*(?:\(\s*)?(?:(?:const|let|var|val|mut)\s+)?(?:[\w$]+\s*,\s*)*$""",
        """^\s*(?:,|\)|:(?!:)|\bin\b|\bof\b)""",
    )

    // Enum entries such as `RED,` or `RED("red"),` alone on their line.
    private val ENUM_ENTRY_UPPER = rule("""^\s*$""", """^\s*(?:\(.*\))?\s*(?:\{\s*)?[,;]?\s*(?://.*)?$""").forSymbols(UPPER_CASE)

    // Enum entries such as `Red,` or `Red = 1,`; the trailing comma keeps calls out.
    private val ENUM_ENTRY_COMMA = rule("""^\s*$""", """^\s*(?:=\s*[^=,;][^,;]*)?,\s*(?://.*)?$""").forSymbols(CAPITALIZED)

    private const val KOTLIN_MODIFIERS =
        """(?:(?:public|private|protected|internal|override|open|abstract|final|sealed|data|enum|annotation|inner|""" +
            """inline|value|companion|lateinit|const|suspend|tailrec|operator|infix|external|expect|actual|vararg|""" +
            """noinline|crossinline|reified)\s+)*"""

    private val KOTLIN = listOf(
        rule("""\b(?:class|interface|object|typealias)\s+$"""),
        // `fun foo`, `fun <T> List<T>.foo`, `val foo`, `val String.foo`.
        rule("""\b(?:fun|val|var)\s+(?:<[^>]*>\s*)?(?:[\w<>?,.*\s]+\.)?$"""),
        // Parameters and constructor properties: `(foo: Int`, `, val foo: Int`, or one per line.
        rule("""(?:^|[(,])\s*$KOTLIN_MODIFIERS(?:(?:val|var)\s+)?$""", """^\s*:(?!:)"""),
        rule("""\b(?:val|var)\s*\(\s*(?:\w+\s*(?::\s*[\w<>?.]+\s*)?,\s*)*$""", """^\s*(?:[,)]|:(?!:))"""),
        // Lambda parameters: `{ foo ->`, `{ a, foo ->`, `{ (a, b) ->`.
        rule("""\{\s*\(?\s*(?:\w+\s*(?::\s*[^,]+)?,\s*)*$""", """^\s*(?::[^-]*)?(?:,[^{}]*)?\)?\s*->"""),
        FOR_LOOP,
        ENUM_ENTRY_UPPER,
        ENUM_ENTRY_COMMA,
    )

    // C family: `Type name`, `Type *name`, `Type<T> name`, `[Attr] public Type name`, `void Type::name`.
    private const val TYPED_TOKEN = """(?:[@\w][\w:<>\[\]?,.]*|<[^<>]*>|\[[^\]]*\])"""
    private val TYPED_SEGMENT = Regex("""^\s*(?:$TYPED_TOKEN(?:\s+|\s*[*&^]+\s*))+$""")
    private val TYPED_AFTER = Regex("""^\s*(?:\(|=(?!=)|;|,|\)|\[|:(?!:)|\{|$)""")
    private val QUALIFIER = Regex("""(?:[\w<>]+::)+$""")
    private val WORD = Regex("""[A-Za-z_]\w*""")
    private val NON_TYPE_WORDS = setOf(
        "return", "new", "throw", "throws", "else", "case", "default", "goto", "delete", "sizeof", "typeof", "await",
        "yield", "in", "is", "as", "instanceof", "import", "package", "co_return", "co_await",
        "co_yield", "assert", "do", "extends", "implements", "operator", "typedef", "break", "continue",
    )
    private val TYPE_KEYWORDS_NEEDING_NAME = setOf("class", "interface", "enum", "struct", "union", "record", "namespace")
    private val MODIFIERS = setOf(
        "public", "private", "protected", "internal", "static", "final", "abstract", "virtual", "override", "sealed",
        "partial", "explicit", "inline", "constexpr", "extern", "unsafe", "readonly", "const", "volatile",
        "synchronized", "native", "transient", "strictfp", "async", "friend", "mutable", "out", "ref", "params",
    )

    private val TYPED = Rule { _, before, after -> TYPED_AFTER.containsMatchIn(after) && endsWithTypeSegment(before) }

    private fun endsWithTypeSegment(before: String): Boolean {
        val segment = QUALIFIER.replace(before.substring(before.indexOfLast { it in "(,;{}" } + 1), "")
        if (!TYPED_SEGMENT.matches(segment)) return false
        val words = WORD.findAll(segment).map { it.value }.toList()
        return words.isNotEmpty() &&
            words.none { it in NON_TYPE_WORDS } &&
            words.last() !in TYPE_KEYWORDS_NEEDING_NAME &&
            !words.all { it in MODIFIERS }
    }

    private val JAVA = listOf(
        rule("""(?:\b(?:class|interface|enum|record)|@interface)\s+$"""),
        TYPED,
        // Lambda parameters: `foo ->`, `(a, foo) ->`.
        rule("""(?:^|[(,=?:]|->)\s*\(?\s*(?:\w+\s*,\s*)*$""", """^\s*(?:,\s*\w+\s*)*\)?\s*->"""),
        ENUM_ENTRY_UPPER,
        ENUM_ENTRY_COMMA,
    )

    private val C_FAMILY = listOf(
        rule(
            """\b(?:struct|class|union|enum(?:\s+(?:class|struct))?|namespace|concept)\s+(?:[A-Z_][A-Z0-9_]*\s+)?$""",
            """^\s*(?:\{|:(?!:)|final\b|$)""",
        ),
        rule("""^\s*#\s*define\s+$"""),
        TYPED,
        rule("""\btypedef\b.*$""", """^\s*(?:;|\)|\[)"""),
        // `typedef struct { ... } Name;`
        rule("""^\s*\}\s*$""", """^\s*[;,]"""),
        rule("""\busing\s+$""", """^\s*="""),
        ENUM_ENTRY_UPPER,
        ENUM_ENTRY_COMMA,
    )

    private val CSHARP = listOf(
        rule("""\b(?:class|struct|interface|enum|record(?:\s+(?:class|struct))?|namespace|delegate\s+[\w<>\[\]?.]+)\s+$"""),
        TYPED,
        rule("""\busing\s+$""", """^\s*="""),
        // Lambda parameters: `foo =>`, `(a, foo) =>`.
        rule("""(?:^|[(,=?:]|=>)\s*\(?\s*(?:\w+\s*,\s*)*$""", """^\s*(?:,\s*\w+\s*)*\)?\s*=>"""),
        ENUM_ENTRY_COMMA,
    )

    private val GO = listOf(
        rule("""\bfunc\s+(?:\([^)]*\)\s*)?$"""),
        rule("""\b(?:type|var|const)\s+$"""),
        // `foo := `, `a, foo := `, `if foo, err := `.
        rule("""(?:^|\b(?:for|if|switch|select)\s+)\s*(?:\w+\s*,\s*)*$""", """^\s*(?:,\s*\w+\s*)*:="""),
        // Struct fields, `var (...)` entries, and parameters on their own line: `Name Type`.
        rule("""^\s*(?:\w+\s*,\s*)*$""", """^(?:\s*,\s*\w+)*\s+[*\[\].\w]"""),
        // A constant alone on its line or `= iota` in a `const (...)` block.
        rule("""^\s*$""", """^\s*(?:=\s*iota\b.*)?(?://.*)?$"""),
        // Parameters and receivers: `func (r *T) M(a, foo int)`.
        rule("""\bfunc\b.*[(,]\s*$""", """^(?:\s*,\s*\w+)*\s+[*\[\].\w]"""),
    )

    private val PYTHON = listOf(
        rule("""\b(?:def|class)\s+$"""),
        // `foo = `, `a, foo = `, `self.foo = `, `foo: int = `.
        rule(
            """^\s*(?:(?:self\.)?\w+\s*,\s*)*(?:self\.)?$""",
            """^\s*(?:,\s*(?:self\.)?\w+\s*)*(?::[^=]+)?=(?!=)""",
        ),
        // `foo: int` without a value, as in dataclasses.
        rule("""^\s*(?:self\.)?$""", """^\s*:\s*[^\s=]"""),
        rule("""\bdef\s+\w+\s*\((?:[^)]*,)?\s*\*{0,2}$""", """^\s*[:,=)]"""),
        rule("""\blambda\s+(?:\w+\s*,\s*)*\*{0,2}$""", """^\s*[,:=]"""),
        // `with x as foo`, `except E as foo`, `import x as foo`.
        rule("""\bas\s+$"""),
        FOR_LOOP,
    )

    private const val JS_MODIFIERS =
        """(?:(?:export|default|declare|public|private|protected|static|async|readonly|abstract|override|accessor|get|set)\s+|\*\s*)*"""

    private val JAVASCRIPT = listOf(
        rule("""\bfunction\b\s*\*?\s*$"""),
        rule("""\b(?:class|interface|type|enum|namespace|module)\s+$"""),
        rule("""\b(?:const|let|var)\s+$"""),
        // Destructuring: `const { a, foo } =`, `let [foo] =`.
        rule("""\b(?:const|let|var)\s*[{\[][^=]*$"""),
        // Methods: `foo(a, b) {`, `async foo() {`, `get foo() {`.
        rule("""^\s*$JS_MODIFIERS#?$""", """^\s*[?!]?\s*(?:<[^>]*>)?\s*\([^()]*\)\s*(?::\s*[^={;]+)?\s*\{\s*$"""),
        // TypeScript method signatures: `foo(a: string): void;`.
        rule("""^\s*$JS_MODIFIERS$""", """^\s*[?!]?\s*(?:<[^>]*>)?\s*\([^()]*\)\s*:\s*[^=;{]+;?\s*$"""),
        // Properties, typed parameters, and object keys: `foo: string`, `(a, foo?: number`, `{ foo: 1 }`.
        rule("""(?:^|[{,(])\s*$JS_MODIFIERS#?$""", """^\s*[?!]?\s*:(?!:)"""),
        // Class fields with a modifier: `private foo = 1`.
        rule(
            """^\s*(?:(?:public|private|protected|static|readonly|declare|override|accessor)\s+)+#?$""",
            """^\s*[?!]?\s*(?::[^=]+)?=(?![=>])""",
        ),
        rule("""\bfunction\b[^(]*\((?:[^)]*,)?\s*(?:\.\.\.)?$""", """^\s*[,)=:?]"""),
        // Arrow function parameters: `foo => `, `(a, foo) => `.
        rule("""(?:^|[(,=:?]|=>|\breturn)\s*(?:async\s+)?$""", """^\s*=>"""),
        rule("""\((?:[^()]*,)?\s*(?:\.\.\.)?$""", """^[^()]*\)\s*(?::[^=()]*)?=>"""),
        rule("""\bcatch\s*\(\s*$"""),
        ENUM_ENTRY_COMMA,
    )

    private val RUST = listOf(
        rule("""\b(?:fn|struct|enum|trait|type|mod|union|macro_rules!)\s+$"""),
        rule("""\b(?:const|static)\s+(?:mut\s+)?$""", """^\s*:"""),
        rule("""\blet\s+(?:mut\s+)?(?:\(\s*(?:(?:mut\s+)?\w+\s*,\s*)*(?:mut\s+)?)?$"""),
        // `if let Some(foo) =`, `while let Ok(foo) =`.
        rule("""\blet\s+[\w:]+\s*\((?:[^()]*,)?\s*(?:(?:mut|ref)\s+)*$"""),
        // Struct fields and parameters on their own line: `pub foo: Type`.
        rule("""^\s*(?:pub(?:\([^)]*\))?\s+)?(?:mut\s+)?$""", """^\s*:(?!:)"""),
        rule("""\bfn\b.*[(,]\s*(?:mut\s+|&\s*(?:mut\s+)?)?$""", """^\s*:(?!:)"""),
        // Closure parameters: `|a, foo|`.
        rule("""\|(?:[^|]*,)?\s*(?:mut\s+)?$""", """^\s*(?::[^|,]*)?[,|]"""),
        FOR_LOOP,
        // Enum variants: `Foo,`, `Foo(i32),`, `Foo { x: i32 },`.
        rule("""^\s*$""", """^\s*(?:\([^)]*\)|\{[^}]*\})?\s*(?:=\s*[^,]+)?,\s*(?://.*)?$""").forSymbols(CAPITALIZED),
    )

    private val RUBY = listOf(
        rule("""\bdef\s+(?:self\.)?$"""),
        rule("""\b(?:class|module)\s+(?:[\w:]+::)?$"""),
        rule("""\battr_(?:reader|writer|accessor)\b.*:$"""),
        rule("""\b(?:alias_method|define_method)\s*\(?\s*:$"""),
        rule("""\balias\s+$"""),
        // `foo = `, `a, foo = `, `@foo ||= `.
        rule("""^\s*(?:[\w@$]+\s*,\s*)*$""", """^\s*(?:,\s*[\w@$]+\s*)*(?:\|\||&&)?=(?![=~>])"""),
        rule("""\bdef\s+(?:self\.)?[\w?!=]+\s*\(?(?:[^)]*,)?\s*[*&]{0,2}$""", """^\s*(?:[,)=:]|$)"""),
        // Block parameters: `|a, foo|`.
        rule("""\|(?:[^|]*,)?\s*[*&]?$""", """^\s*[,|]"""),
        FOR_LOOP,
    )

    private val PHP = listOf(
        rule("""\bfunction\s+&?$"""),
        rule("""\b(?:class|interface|trait|enum)\s+$"""),
        rule("""\bconst\s+(?:\w+\s+)?$"""),
        // Properties: `private ?Foo $bar`.
        rule("""\b(?:public|private|protected|var|static|readonly)\b[\w\s?|\\]*\s\$?$"""),
        rule("""\b(?:function|fn)\b[^(]*\((?:[^)]*,)?\s*(?:[?\w\\|]+\s+)?&?(?:\.\.\.)?\$?$""", """^\s*[,)=]"""),
        // Assignments at the start of a line: `$foo = `.
        rule("""^\s*\$?$""", """^\s*=(?![=>])"""),
        rule("""\bas\s+(?:&?\$\w+\s*=>\s*)?&?\$?$"""),
        rule("""\bdefine\s*\(\s*['"]$"""),
        rule("""\bcatch\s*\([\w\\|\s]+\s\$?$"""),
        ENUM_ENTRY_COMMA,
    )

    private val SWIFT = listOf(
        rule("""\b(?:func|class|struct|enum|protocol|typealias|actor|associatedtype|let|var|case)\s+$"""),
        rule("""\bcase\s+(?:\w+\s*(?:\([^)]*\))?\s*,\s*)+$"""),
        rule("""\b(?:let|var)\s*\((?:\s*\w+\s*,)*\s*$"""),
        // Parameters: `func f(foo: Int`, `func f(_ foo: Int`, `init(with foo: Int`.
        rule("""\b(?:func|init|subscript)\b[^(]*\((?:[^)]*,)?\s*(?:\w+\s+)?$""", """^\s*:"""),
        // Closure parameters: `{ foo in`, `{ (a, foo) in`.
        rule("""\{\s*\(?(?:\w+\s*,\s*)*$""", """^\s*(?:,\s*\w+\s*)*\)?\s*(?:->\s*[^{]+)?\s*in\b"""),
        FOR_LOOP,
    )

    private val SHELL = listOf(
        rule(
            """^\s*(?:export\s+|local\s+|readonly\s+|declare\s+(?:-\w+\s+)*|typeset\s+(?:-\w+\s+)*)?$""",
            """^=""",
        ),
        rule("""\bfunction\s+$"""),
        rule("""^\s*$""", """^\s*\(\s*\)"""),
        rule("""\bfor\s+$""", """^\s+in\b"""),
        rule("""\bread\b(?:\s+-\w+)*(?:\s+\w+)*\s+$"""),
        rule("""\balias\s+$""", """^="""),
    )

    private val SQL = listOf(
        rule(
            """\bcreate\s+(?:or\s+replace\s+)?(?:(?:temp|temporary|global|local|unlogged|materialized|unique|recursive)\s+)*""" +
                """(?:table|view|function|procedure|index|trigger|type|sequence|schema|domain|database|macro)\s+""" +
                """(?:if\s+not\s+exists\s+)?(?:[\w"`\[\]]+\.)?["`\[]?$""",
            ignoreCase = true,
        ),
        // Common table expressions: `WITH foo AS (`, `, foo AS (`.
        rule(
            """(?:\bwith\s+(?:recursive\s+)?|^\s*,\s*|\)\s*,\s*)$""",
            """^["`\]]?\s*(?:\([^)]*\)\s*)?as\s*(?:not\s+)?(?:materialized\s+)?\(""",
            ignoreCase = true,
        ),
    )

    /**
     * The rules for [language]. Every entry is listed, so a new language must decide here whether
     * it has declaration rules; navigable languages must have some.
     */
    private fun rulesFor(language: CodeLanguage): List<Rule> = when (language) {
        CodeLanguage.KOTLIN -> KOTLIN

        CodeLanguage.JAVA -> JAVA

        CodeLanguage.JAVASCRIPT, CodeLanguage.TYPESCRIPT -> JAVASCRIPT

        CodeLanguage.PYTHON -> PYTHON

        CodeLanguage.GO -> GO

        CodeLanguage.RUST -> RUST

        CodeLanguage.C, CodeLanguage.CPP -> C_FAMILY

        CodeLanguage.CSHARP -> CSHARP

        CodeLanguage.RUBY -> RUBY

        CodeLanguage.PHP -> PHP

        CodeLanguage.SWIFT -> SWIFT

        CodeLanguage.SHELL -> SHELL

        CodeLanguage.SQL -> SQL

        CodeLanguage.JSON, CodeLanguage.XML, CodeLanguage.HTML, CodeLanguage.SVG, CodeLanguage.YAML,
        CodeLanguage.TOML, CodeLanguage.PROPERTIES, CodeLanguage.BATCH, CodeLanguage.SCALA, CodeLanguage.GROOVY,
        CodeLanguage.GRADLE, CodeLanguage.DART, CodeLanguage.VUE, CodeLanguage.SVELTE, CodeLanguage.ASTRO,
        CodeLanguage.CSS, CodeLanguage.MARKDOWN, CodeLanguage.RESTRUCTURED_TEXT, CodeLanguage.PLAIN_TEXT,
        CodeLanguage.OBJECTIVE_C, CodeLanguage.FSHARP, CodeLanguage.VISUAL_BASIC, CodeLanguage.RAZOR,
        CodeLanguage.ERB,
        -> emptyList()
    }

    /** True when [language] has declaration rules. */
    fun hasRules(language: CodeLanguage): Boolean = rulesFor(language).isNotEmpty()

    /** True when the line `before + symbol + after` likely declares [symbol] in [language]. */
    fun isDeclaration(language: CodeLanguage?, symbol: String, before: String, after: String): Boolean {
        val rules = rulesFor(language ?: return false)
        val trimmedAfter = after.trimEnd()
        return rules.any { it.matches(symbol, before, trimmedAfter) }
    }

    /** [isDeclaration] for [symbol] inside [text], split at the line that holds it. */
    fun isDeclaration(language: CodeLanguage?, text: CharSequence, symbol: CodeSymbol): Boolean {
        val lineStart = maxOf(text.lastIndexOf('\n', symbol.start - 1) + 1, WorkspaceSearchOffsets.leadingBomLength(text))
        val lineEnd = text.indexOf('\n', symbol.end).takeIf { it >= 0 } ?: text.length
        return isDeclaration(language, symbol.name, text.substring(lineStart, symbol.start), text.substring(symbol.end, lineEnd))
    }
}
