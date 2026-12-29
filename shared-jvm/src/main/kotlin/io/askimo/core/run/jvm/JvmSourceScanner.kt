/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.run.jvm

internal enum class JvmTypeKind {
    CLASS,
    INTERFACE,
    ENUM,
    RECORD,
    OBJECT,
    ANNOTATION,
}

/** A class, interface, enum, record, Kotlin object or annotation type, with what it declares. */
internal data class JvmTypeDecl(
    val name: String,
    val kind: JvmTypeKind,
    val modifiers: Set<String>,
    /** Simple names, e.g. `Test` for `@org.junit.jupiter.api.Test`. */
    val annotations: Set<String>,
    /** Every name in the header after the type's own name, including keywords such as `extends`. */
    val headerNames: Set<String>,
    val range: IntRange,
    val nameOffset: Int,
    val types: List<JvmTypeDecl>,
    val functions: List<JvmFunctionDecl>,
)

/** A method or function. Fields, properties, constructors and initializers are skipped. */
internal data class JvmFunctionDecl(
    val name: String,
    val modifiers: Set<String>,
    val annotations: Set<String>,
    /** Java only: the token before the name, such as `void`, or `]` for an array type. */
    val returnType: String?,
    /** Each parameter as its tokens' text, e.g. `[String, [, ], args]`. */
    val parameters: List<List<String>>,
    /** Kotlin only: the function is an extension, such as `fun String.main()`. */
    val hasReceiver: Boolean,
    val range: IntRange,
    val nameOffset: Int,
)

internal data class JvmOutline(
    val packageName: String,
    /** The value of Kotlin's `@file:JvmName`. */
    val jvmName: String?,
    val types: List<JvmTypeDecl>,
    val functions: List<JvmFunctionDecl>,
)

/**
 * Reads the outline of a Java or Kotlin file: its package, types and functions, with their source ranges.
 * It is not a full parser. It reads declarations and skips every body, initializer and argument list as a
 * balanced block, so it stays fast and never fails on broken code.
 */
internal class JvmSourceScanner private constructor(
    private val tokens: List<JvmToken>,
    private val isKotlin: Boolean,
) {
    private var i = 0
    private var packageName = ""
    private var jvmName: String? = null

    private class Body {
        val types = mutableListOf<JvmTypeDecl>()
        val functions = mutableListOf<JvmFunctionDecl>()
    }

    /** What has been read of the member being declared: its annotations, modifiers and, in Java, its type. */
    private class Member {
        var start = -1
        val modifiers = mutableSetOf<String>()
        val annotations = mutableSetOf<String>()
        var typeTokens = 0
        var hasAssignment = false

        fun begin(offset: Int) {
            if (start < 0) start = offset
        }

        fun clear() {
            start = -1
            modifiers.clear()
            annotations.clear()
            typeTokens = 0
            hasAssignment = false
        }
    }

    private fun parseFile(): JvmOutline {
        val body = parseBody()
        return JvmOutline(packageName, jvmName, body.types, body.functions)
    }

    /** Reads members until the `}` that closes this body, which it consumes, or the end of the file. */
    private fun parseBody(): Body {
        val body = Body()
        val member = Member()
        while (i < tokens.size) {
            val token = tokens[i]
            if (token.isSymbol('}')) {
                i++
                return body
            }
            readMemberToken(token, member, body)
        }
        return body
    }

    private fun readMemberToken(token: JvmToken, member: Member, body: Body) {
        when {
            token.isSymbol('@') -> readAnnotation(member, body)

            token.isSymbol('{') -> {
                skipBalanced('{', '}')
                member.clear()
            }

            token.isSymbol('(') -> skipBalanced('(', ')')

            token.isSymbol(';') || token.isSymbol(',') -> {
                i++
                member.clear()
            }

            token.isSymbol('=') -> {
                member.hasAssignment = true
                i++
            }

            token.type == JvmTokenType.IDENT && !token.isQuoted -> readWord(token, member, body)

            else -> {
                if (token.type == JvmTokenType.IDENT) member.typeTokens++
                i++
            }
        }
    }

    private fun readWord(token: JvmToken, member: Member, body: Body) {
        val word = token.text
        when {
            word == "package" || word == "import" -> {
                readQualifiedHeader(word)
                member.clear()
            }

            isTypeKeyword(token) -> readType(member, body, annotationType = false)

            isKotlin && word == "fun" -> readKotlinFunctionOrInterface(member, body)

            isKotlin && word in KOTLIN_SKIPPED_MEMBERS -> {
                i++
                skipKotlinExpression(token.end)
                member.clear()
            }

            word in (if (isKotlin) KOTLIN_MODIFIERS else JAVA_MODIFIERS) -> {
                member.begin(token.start)
                member.modifiers += word
                i++
            }

            isKotlin -> {
                // Kotlin declarations start with a keyword, so any other name ends the current one.
                member.clear()
                i++
            }

            peekSymbol(i + 1, '(') && !member.hasAssignment && member.typeTokens > 0 -> readJavaMethod(member, body)

            else -> {
                member.begin(token.start)
                member.typeTokens++
                i++
            }
        }
    }

    private fun isTypeKeyword(token: JvmToken): Boolean {
        val previous = tokens.getOrNull(i - 1)
        if (previous != null && (previous.isSymbol('.') || previous.isSymbol(':'))) return false
        return when (token.text) {
            "class", "interface" -> true
            "enum", "record" -> !isKotlin && tokens.getOrNull(i + 1)?.type == JvmTokenType.IDENT
            "object" -> isKotlin
            else -> false
        }
    }

    private fun readQualifiedHeader(keyword: String) {
        i++
        val parts = mutableListOf<String>()
        var hasMore = tokens.getOrNull(i)?.type == JvmTokenType.IDENT
        while (hasMore) {
            parts += tokens[i].text
            i++
            hasMore = peekSymbol(i, '.') && tokens.getOrNull(i + 1)?.type == JvmTokenType.IDENT
            if (hasMore) i++
        }
        if (peekSymbol(i, '.') && peekSymbol(i + 1, '*')) i += 2
        if (tokens.getOrNull(i)?.isWord("as") == true) i += 2
        if (peekSymbol(i, ';')) i++
        if (keyword == "package") packageName = parts.joinToString(".")
    }

    private fun readAnnotation(member: Member, body: Body) {
        val at = tokens[i]
        if (!isKotlin && tokens.getOrNull(i + 1)?.isWord("interface") == true) {
            member.begin(at.start)
            i++
            readType(member, body, annotationType = true)
            return
        }
        i++
        var target: String? = null
        val first = tokens.getOrNull(i)
        if (isKotlin && first?.type == JvmTokenType.IDENT && first.text in USE_SITE_TARGETS && peekSymbol(i + 1, ':')) {
            target = first.text
            i += 2
        }
        if (peekSymbol(i, '[')) {
            skipBalanced('[', ']')
            return
        }
        val name = readAnnotationName()
        if (peekSymbol(i, '<')) skipAngle()
        if (peekSymbol(i, '(')) {
            if (target == "file" && name == "JvmName") {
                jvmName = tokens.getOrNull(i + 1)?.takeIf { it.type == JvmTokenType.STRING }?.text
            }
            skipBalanced('(', ')')
        }
        if (name != null && target != "file") {
            member.begin(at.start)
            member.annotations += name
        }
    }

    /** Reads `a.b.Name` and returns its last part. */
    private fun readAnnotationName(): String? {
        var name: String? = null
        while (i < tokens.size && tokens[i].type == JvmTokenType.IDENT) {
            name = tokens[i].text
            i++
            if (peekSymbol(i, '.') && tokens.getOrNull(i + 1)?.type == JvmTokenType.IDENT) i++ else break
        }
        return name
    }

    private fun readKotlinFunctionOrInterface(member: Member, body: Body) {
        if (tokens.getOrNull(i + 1)?.isWord("interface") == true) {
            member.begin(tokens[i].start)
            i++
            readType(member, body, annotationType = false)
        } else {
            readKotlinFunction(member, body)
        }
    }

    private fun readType(member: Member, body: Body, annotationType: Boolean) {
        val keyword = tokens[i]
        val kind = typeKind(keyword.text, member, annotationType)
        member.begin(keyword.start)
        i++
        val nameToken = tokens.getOrNull(i)
        val name: String
        val nameOffset: Int
        when {
            nameToken?.type == JvmTokenType.IDENT && !nameToken.isWord("constructor") -> {
                name = nameToken.text
                nameOffset = nameToken.start
                i++
            }

            kind == JvmTypeKind.OBJECT && "companion" in member.modifiers -> {
                name = "Companion"
                nameOffset = keyword.start
            }

            else -> {
                // An object expression such as `object : Runnable { … }`, not a declaration.
                member.clear()
                return
            }
        }
        val headerNames = mutableSetOf<String>()
        val (end, members) = readTypeHeaderAndBody(headerNames)
        body.types += JvmTypeDecl(
            name = name,
            kind = kind,
            modifiers = member.modifiers.toSet(),
            annotations = member.annotations.toSet(),
            headerNames = headerNames,
            range = member.start..end,
            nameOffset = nameOffset,
            types = members?.types.orEmpty(),
            functions = members?.functions.orEmpty(),
        )
        member.clear()
    }

    /** Reads a type's header, collecting its names, and then its body if it has one. Returns where the type ends and its members. */
    private fun readTypeHeaderAndBody(headerNames: MutableSet<String>): Pair<Int, Body?> {
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token.isSymbol('{') -> {
                    i++
                    val members = parseBody()
                    return tokens[i - 1].end to members
                }

                token.isSymbol(';') || token.isSymbol('}') -> return tokens[i - 1].end to null

                isKotlin && token.isLineStart && isKotlinMemberStart(token) -> return tokens[i - 1].end to null

                token.isSymbol('(') -> skipBalanced('(', ')')

                token.isSymbol('<') -> skipAngle()

                else -> {
                    if (token.type == JvmTokenType.IDENT) headerNames += token.text
                    i++
                }
            }
        }
        return tokens[i - 1].end to null
    }

    private fun typeKind(keyword: String, member: Member, annotationType: Boolean): JvmTypeKind = when {
        annotationType || "annotation" in member.modifiers -> JvmTypeKind.ANNOTATION
        keyword == "interface" -> JvmTypeKind.INTERFACE
        keyword == "enum" || "enum" in member.modifiers -> JvmTypeKind.ENUM
        keyword == "record" -> JvmTypeKind.RECORD
        keyword == "object" -> JvmTypeKind.OBJECT
        else -> JvmTypeKind.CLASS
    }

    private fun readJavaMethod(member: Member, body: Body) {
        val nameToken = tokens[i]
        member.begin(nameToken.start)
        val returnType = tokens.getOrNull(i - 1)?.text
        i++
        val parameters = readParameters()
        val end = skipJavaMethodRest()
        body.functions += JvmFunctionDecl(
            name = nameToken.text,
            modifiers = member.modifiers.toSet(),
            annotations = member.annotations.toSet(),
            returnType = returnType,
            parameters = parameters,
            hasReceiver = false,
            range = member.start..end,
            nameOffset = nameToken.start,
        )
        member.clear()
    }

    /** Moves past a Java method's `throws` clause and body, or its `;`; returns where the method ends. */
    private fun skipJavaMethodRest(): Int {
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token.isSymbol('}') -> return tokens[i - 1].end

                token.isSymbol(';') -> {
                    i++
                    return token.end
                }

                token.isSymbol('{') -> {
                    skipBalanced('{', '}')
                    return tokens[i - 1].end
                }

                token.isSymbol('(') -> skipBalanced('(', ')')

                else -> i++
            }
        }
        return tokens[i - 1].end
    }

    private fun readKotlinFunction(member: Member, body: Body) {
        member.begin(tokens[i].start)
        i++
        if (peekSymbol(i, '<')) skipAngle()
        var nameToken: JvmToken? = null
        var hasReceiver = false
        while (i < tokens.size && tokens[i].type == JvmTokenType.IDENT) {
            nameToken = tokens[i]
            i++
            if (peekSymbol(i, '<')) skipAngle()
            if (peekSymbol(i, '?')) i++
            if (!peekSymbol(i, '.')) break
            hasReceiver = true
            i++
        }
        if (nameToken == null || !peekSymbol(i, '(')) {
            member.clear()
            return
        }
        val parameters = readParameters()
        val end = skipKotlinFunctionRest()
        body.functions += JvmFunctionDecl(
            name = nameToken.text,
            modifiers = member.modifiers.toSet(),
            annotations = member.annotations.toSet(),
            returnType = null,
            parameters = parameters,
            hasReceiver = hasReceiver,
            range = member.start..end,
            nameOffset = nameToken.start,
        )
        member.clear()
    }

    /** Moves past a Kotlin function's return type and body, if it has one; returns where the function ends. */
    private fun skipKotlinFunctionRest(): Int {
        var end = tokens[i - 1].end
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token.isSymbol('{') -> {
                    skipBalanced('{', '}')
                    return tokens[i - 1].end
                }

                token.isSymbol('=') -> {
                    i++
                    return skipKotlinExpression(token.end)
                }

                token.isSymbol(';') -> {
                    i++
                    return token.end
                }

                token.isSymbol('}') || (token.isLineStart && isKotlinMemberStart(token)) -> return end

                token.isSymbol('(') -> skipBalanced('(', ')')

                else -> i++
            }
            end = tokens[i - 1].end
        }
        return end
    }

    /**
     * Moves past a Kotlin expression or property, which has no terminator: it ends at a `;`, at the `}` closing
     * its parent, or at the next line starting a declaration. Returns where it ends.
     */
    private fun skipKotlinExpression(startEnd: Int): Int {
        var end = startEnd
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token.isSymbol('}') || (token.isLineStart && isKotlinMemberStart(token)) -> return end

                token.isSymbol(';') -> {
                    i++
                    return token.end
                }

                token.isSymbol('{') -> skipBalanced('{', '}')

                token.isSymbol('(') -> skipBalanced('(', ')')

                token.isSymbol('[') -> skipBalanced('[', ']')

                else -> i++
            }
            end = tokens[i - 1].end
        }
        return end
    }

    /** Reads `(…)` and splits it into parameters at top-level commas. */
    private fun readParameters(): List<List<String>> {
        val parameters = mutableListOf<List<String>>()
        val current = mutableListOf<String>()
        var depth = 0
        var angleDepth = 0
        while (i < tokens.size) {
            val token = tokens[i]
            i++
            when {
                token.isSymbol('(') || token.isSymbol('[') || token.isSymbol('{') -> depth++
                token.isSymbol(')') || token.isSymbol(']') || token.isSymbol('}') -> depth--
                token.isSymbol('<') -> angleDepth++
                token.isSymbol('>') && angleDepth > 0 && !isArrow(i - 1) -> angleDepth--
            }
            if (depth == 0) break
            if (depth == 1 && angleDepth == 0 && token.isSymbol(',')) {
                parameters += current.toList()
                current.clear()
            } else if (depth > 1 || !token.isSymbol('(')) {
                current += token.text
            }
        }
        if (current.isNotEmpty()) parameters += current.toList()
        return parameters
    }

    private fun skipBalanced(open: Char, close: Char) {
        var depth = 0
        while (i < tokens.size) {
            val token = tokens[i]
            i++
            if (token.isSymbol(open)) {
                depth++
            } else if (token.isSymbol(close)) {
                depth--
                if (depth == 0) return
            }
        }
    }

    /** Skips `<…>` type arguments or parameters. Stops early at tokens that can't be in a type, in case `<` was a comparison. */
    private fun skipAngle() {
        var depth = 0
        while (i < tokens.size) {
            val token = tokens[i]
            when {
                token.isSymbol('{') || token.isSymbol('}') || token.isSymbol(';') || token.isSymbol('=') -> return

                token.isSymbol('(') -> {
                    skipBalanced('(', ')')
                    continue
                }

                token.isSymbol('<') -> depth++

                token.isSymbol('>') && !isArrow(i) -> depth--
            }
            i++
            if (depth == 0) return
        }
    }

    /** Whether the `>` at [index] is part of a Kotlin `->`. */
    private fun isArrow(index: Int): Boolean {
        val previous = tokens.getOrNull(index - 1) ?: return false
        return previous.isSymbol('-') && previous.end == tokens[index].start
    }

    private fun peekSymbol(index: Int, symbol: Char): Boolean = tokens.getOrNull(index)?.isSymbol(symbol) == true

    private fun isKotlinMemberStart(token: JvmToken): Boolean = token.isSymbol('@') || (token.type == JvmTokenType.IDENT && !token.isQuoted && token.text in KOTLIN_MEMBER_START)

    companion object {
        fun scan(text: String, isKotlin: Boolean): JvmOutline = JvmSourceScanner(JvmTokenizer(text, isKotlin).tokenize(), isKotlin).parseFile()

        private val JAVA_MODIFIERS = setOf(
            "public", "protected", "private", "static", "final", "abstract", "synchronized", "native",
            "transient", "volatile", "strictfp", "default", "sealed", "non",
        )

        private val KOTLIN_MODIFIERS = setOf(
            "public", "protected", "private", "internal", "open", "final", "abstract", "sealed", "override",
            "data", "enum", "annotation", "companion", "inner", "value", "inline", "suspend", "operator", "infix",
            "tailrec", "external", "expect", "actual", "lateinit", "const",
        )

        private val KOTLIN_SKIPPED_MEMBERS = setOf("val", "var", "typealias")

        private val KOTLIN_MEMBER_START = KOTLIN_MODIFIERS + KOTLIN_SKIPPED_MEMBERS + setOf(
            "fun",
            "class",
            "object",
            "interface",
            "init",
            "constructor",
        )

        private val USE_SITE_TARGETS = setOf(
            "file", "property", "field", "get", "set", "receiver", "param", "setparam", "delegate", "all",
        )
    }
}
