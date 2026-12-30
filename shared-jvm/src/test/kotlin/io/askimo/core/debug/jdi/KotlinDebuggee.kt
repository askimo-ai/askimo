/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

/**
 * A Kotlin program that [JdiKotlinDebugSessionTest] runs in its own JVM: the Kotlin compiler copies the bodies of
 * inline functions (`map`, `let`, `forEach`, [doubled]) into [main], and maps them to their own files and lines.
 */
fun main() {
    val names = listOf("a", "bb", "ccc")
    val lengths = names.map { it.length } // @map
    val total = lengths.sum() // @sum
    val label = total.let { "total=$it" } // @let
    names.forEach { name ->
        println(name) // @lambda
    }
    val twice = doubled(total) // @doubled
    println("$label twice=${square(twice)}") // @print
}

private inline fun doubled(value: Int): Int {
    val result = value * 2 // @inlineBody
    return result
}

private fun square(value: Int): Int {
    val squared = value * value // @square
    return squared
}
