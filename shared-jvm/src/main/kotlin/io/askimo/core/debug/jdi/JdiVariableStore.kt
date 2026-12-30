/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import com.sun.jdi.ArrayReference
import com.sun.jdi.BooleanValue
import com.sun.jdi.CharValue
import com.sun.jdi.ClassType
import com.sun.jdi.ObjectReference
import com.sun.jdi.StringReference
import com.sun.jdi.Value
import io.askimo.core.debug.DebugVariable

/**
 * Turns JDI values into [DebugVariable]s and remembers the ones with children until [clear], so that
 * [children] can look them up by id. It never calls a method in the program: `toString()` would run user code.
 */
internal class JdiVariableStore {
    private val expandable = HashMap<Long, Value>()
    private var nextId = 1L

    /** Forgets every id, for when the program moves on from its stop. */
    fun clear() {
        expandable.clear()
    }

    /** [declaredType] names the variable's type when [value] is null, which has no type of its own. */
    fun variable(name: String, value: Value?, declaredType: String? = null): DebugVariable {
        val id = nextId++
        return when (value) {
            null -> DebugVariable(name, declaredType ?: "null", "null", hasChildren = false, id = id)

            is StringReference -> DebugVariable(name, value.type().name(), quoted(value.value()), hasChildren = false, id = id)

            is ArrayReference -> {
                val hasChildren = value.length() > 0
                if (hasChildren) expandable[id] = value
                DebugVariable(name, value.type().name(), arraySummary(value), hasChildren, id)
            }

            is ObjectReference -> objectVariable(name, value, id)

            else -> DebugVariable(name, value.type().name(), primitiveText(value), hasChildren = false, id = id)
        }
    }

    /** The fields of an object or the first [MAX_ELEMENTS] elements of an array; empty for an unknown or stale [id]. */
    fun children(id: Long): List<DebugVariable> = when (val value = expandable[id]) {
        is ArrayReference -> elements(value)
        is ObjectReference -> fields(value)
        else -> emptyList()
    }

    private fun objectVariable(name: String, value: ObjectReference, id: Long): DebugVariable {
        val type = value.type().name()
        if (type in BOXED_TYPES) {
            val boxed = (value.referenceType() as? ClassType)?.fieldByName("value")?.let(value::getValue)
            if (boxed != null) return DebugVariable(name, type, boxedText(boxed), hasChildren = false, id = id)
        }
        val hasChildren = value.referenceType().allFields().any { !it.isStatic }
        if (hasChildren) expandable[id] = value
        return DebugVariable(name, type, "${type.substringAfterLast('.')} (id=${value.uniqueID()})", hasChildren, id)
    }

    private fun boxedText(value: Value): String = primitiveText(value)

    /** Numbers and booleans as Java prints them; a char in single quotes, as JDI's own text has none. */
    private fun primitiveText(value: Value): String = when (value) {
        is CharValue -> "'${escaped(value.value().toString())}'"
        is BooleanValue -> value.value().toString()
        else -> value.toString()
    }

    private fun elements(array: ArrayReference): List<DebugVariable> {
        val shown = minOf(array.length(), MAX_ELEMENTS)
        val children = array.getValues(0, shown).mapIndexed { index, element -> variable("[$index]", element, array.componentTypeName()) }
        val omitted = array.length() - shown
        return if (omitted > 0) children + DebugVariable("…", "", "$omitted more", hasChildren = false, id = nextId++) else children
    }

    private fun fields(value: ObjectReference): List<DebugVariable> {
        val fields = value.referenceType().allFields().filterNot { it.isStatic }.take(MAX_FIELDS)
        val values = value.getValues(fields)
        return fields.map { field -> variable(field.name(), values[field], field.typeName()) }
    }

    private fun ArrayReference.componentTypeName(): String = type().name().removeSuffix("[]")

    private fun arraySummary(array: ArrayReference): String = array.type().name().replaceFirst("[]", "[${array.length()}]")

    private fun quoted(text: String): String {
        val shown = if (text.length > MAX_STRING) text.take(MAX_STRING) else text
        return "\"${escaped(shown)}${if (text.length > MAX_STRING) "…" else ""}\""
    }

    private fun escaped(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")

    private companion object {
        const val MAX_STRING = 200
        const val MAX_ELEMENTS = 100
        const val MAX_FIELDS = 200
        val BOXED_TYPES = setOf(
            "java.lang.Integer",
            "java.lang.Long",
            "java.lang.Short",
            "java.lang.Byte",
            "java.lang.Character",
            "java.lang.Boolean",
            "java.lang.Float",
            "java.lang.Double",
        )
    }
}
