/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.cli.recipes

import dev.langchain4j.agent.tool.Tool
import io.askimo.core.logging.logger
import io.askimo.tools.fs.LocalFsTools
import io.askimo.tools.git.GitTools
import java.lang.reflect.Method
import kotlin.collections.get
import kotlin.reflect.full.declaredFunctions
import kotlin.reflect.jvm.javaMethod

class ToolRegistry private constructor(
    private val annotated: Map<String, Pair<Any, Method>>,
) {
    private val log = logger<ToolRegistry>()
    fun invoke(
        name: String,
        args: Any?,
    ): Any? {
        val (target, m) =
            annotated[name]
                ?: error("Tool not found or not allowed: $name. Available: ${annotated.keys.sorted()}")
        m.isAccessible = true

        return when (args) {
            null -> m.invoke(target)
            is Array<*> -> m.invoke(target, *args)
            is List<*> -> invokeList(target, m, args)
            is Map<*, *> -> invokeMap(target, m, args)
            else -> m.invoke(target, args)
        }
    }

    private fun invokeList(target: Any, method: Method, args: List<*>): Any? {
        val params = method.parameters
        if (params.size == 1 && params[0].type.isAssignableFrom(List::class.java)) {
            return method.invoke(target, args)
        }
        val callArgs = Array<Any?>(params.size) { i -> coerce(args.getOrNull(i), params[i].type) }
        return method.invoke(target, *callArgs)
    }

    private fun invokeMap(target: Any, method: Method, args: Map<*, *>): Any? {
        val kFunction = target::class.declaredFunctions.find { it.javaMethod == method }
        requireNotNull(kFunction) {
            "Could not find Kotlin function for ${method.name}. " +
                "Ensure the method is compiled with Kotlin and metadata is preserved."
        }
        val callArgs = Array<Any?>(kFunction.parameters.size - 1) { null }
        kFunction.parameters.drop(1).forEachIndexed { i, kParam ->
            val paramName = kParam.name
                ?: error("Parameter name is null for parameter at index $i in ${method.name}")
            val raw = args[paramName]
            log.debug("Resolving parameter '$paramName' with value: ${raw ?: "<none>"}")
            callArgs[i] = coerce(raw, method.parameters[i].type)
        }
        return method.invoke(target, *callArgs)
    }

    private fun coerce(value: Any?, targetType: Class<*>): Any? {
        if (value == null) {
            return when (targetType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Double::class.javaPrimitiveType -> 0.0
                Float::class.javaPrimitiveType -> 0.0f
                else -> null
            }
        }
        return when (targetType) {
            String::class.java -> value.toString()
            Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType -> coerceBoolean(value)
            Int::class.javaPrimitiveType, Int::class.javaObjectType -> coerceInt(value)
            Long::class.javaPrimitiveType, Long::class.javaObjectType -> coerceLong(value)
            Double::class.javaPrimitiveType, Double::class.javaObjectType -> coerceDouble(value)
            Float::class.javaPrimitiveType, Float::class.javaObjectType -> coerceFloat(value)
            else -> value
        }
    }

    private fun coerceBoolean(value: Any): Boolean = when (value) {
        is Boolean -> value
        is String -> value.equals("true", ignoreCase = true)
        else -> false
    }

    private fun coerceInt(value: Any): Int = when (value) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: 0
        else -> 0
    }

    private fun coerceLong(value: Any): Long = when (value) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: 0L
        else -> 0L
    }

    private fun coerceDouble(value: Any): Double = when (value) {
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull() ?: 0.0
        else -> 0.0
    }

    private fun coerceFloat(value: Any): Float = when (value) {
        is Number -> value.toFloat()
        is String -> value.toFloatOrNull() ?: 0.0f
        else -> 0.0f
    }

    fun keys(): Set<String> = annotated.keys

    companion object {
        fun from(
            providers: List<Any>,
            allow: Set<String>? = null,
        ): ToolRegistry {
            val map = mutableMapOf<String, Pair<Any, Method>>()
            providers.forEach { p ->
                for (m in p.javaClass.declaredMethods) {
                    val ann = m.getAnnotation(Tool::class.java) ?: continue
                    // Use explicit name if provided; otherwise fall back to method name
                    val toolName = ann.name.ifBlank { m.name }
                    if (allow == null || toolName in allow) map[toolName] = p to m
                }
            }
            return ToolRegistry(map)
        }

        /**
         * Create a registry with built-in providers used by Askimo (GitTools, IoTools).
         */
        fun defaults(allow: Set<String>? = null): ToolRegistry = from(
            providers =
            listOf(
                GitTools(),
                LocalFsTools,
            ),
            allow = allow,
        )
    }
}
