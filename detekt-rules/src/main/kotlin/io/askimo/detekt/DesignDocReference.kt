/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.detekt

import com.intellij.psi.PsiComment
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.kdoc.psi.api.KDoc
import org.jetbrains.kotlin.psi.KtDeclaration

/**
 * Flags comments and KDoc that point at the private design docs by number: a rule such as `(R11)` or a section such
 * as `(§4.7)`. The design docs are not public, so the numbers mean nothing to someone reading the code. Say what the
 * rule requires instead.
 *
 * **Wrong:** `/** Pushes the branch (R16). */`
 *
 * **Correct:** `/** Pushes the branch to its upstream, or publishes it on `origin`. */`
 *
 * A section sign right after a name or a number cites a public spec and is allowed, as in `CommonMark §4.5` or
 * `RFC 9110 §15`. String literals and code are not checked.
 */
class DesignDocReference(config: Config = Config.empty) :
    Rule(
        config,
        "Comments must not refer to the private design docs' rule or section numbers, such as `R11` or `§4.7`.",
    ) {

    private companion object {
        val RULE_NUMBER = Regex("""\bR\d{1,2}\b""")
        val SECTION_NUMBER = Regex("""§\s?\d+(\.\d+)*""")

        /** What a public spec's section follows: its name, such as `CommonMark`, or its number, as in `RFC 9110`. */
        val SPEC_BEFORE_SECTION = Regex("""(\b\p{Lu}[\w-]*|\d+)\s$""")
    }

    // KDoc is checked through its declaration, so `visitComment` leaves it out and nothing is reported twice.
    override fun visitComment(comment: PsiComment) {
        super.visitComment(comment)
        if (comment !is KDoc) check(comment)
    }

    override fun visitDeclaration(dcl: KtDeclaration) {
        super.visitDeclaration(dcl)
        dcl.docComment?.let(::check)
    }

    private fun check(comment: PsiComment) {
        val text = comment.text
        val rules = RULE_NUMBER.findAll(text).map { it.value }
        val sections = SECTION_NUMBER.findAll(text)
            .filterNot { SPEC_BEFORE_SECTION.containsMatchIn(text.substring(0, it.range.first)) }
            .map { it.value }
        val references = (rules + sections).distinct().toList()
        if (references.isEmpty()) return
        val quoted = references.joinToString { "`$it`" }
        report(
            Finding(
                entity = Entity.from(comment),
                message = "Refers to the private design docs by number ($quoted), which readers of the code can't see. " +
                    "Say what it requires instead.",
            ),
        )
    }
}
