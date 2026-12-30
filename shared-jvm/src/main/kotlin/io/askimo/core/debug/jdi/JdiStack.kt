/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import com.sun.jdi.AbsentInformationException
import com.sun.jdi.Location
import com.sun.jdi.NativeMethodException
import com.sun.jdi.StackFrame
import com.sun.jdi.ThreadReference
import io.askimo.core.debug.DebugFrame
import io.askimo.core.debug.DebugSourceResolver
import io.askimo.core.debug.DebugVariable
import java.nio.file.Path

/** What a frame shows: [hasInfo] is false when its class has no local variable names, so only `this` can be listed. */
internal class FrameVariables(val variables: List<DebugVariable>, val hasInfo: Boolean)

/** Reads the stack of a stopped thread into [DebugFrame]s and [DebugVariable]s. */
internal class JdiStack(
    private val sources: DebugSourceResolver,
    private val store: JdiVariableStore,
) {
    /** The innermost [MAX_FRAMES] frames, the one that stopped first. */
    fun frames(thread: ThreadReference): List<DebugFrame> {
        val count = minOf(thread.frameCount(), MAX_FRAMES)
        return thread.frames(0, count).map { frame ->
            val location = frame.location()
            DebugFrame(
                method = location.method().name(),
                className = location.declaringType().name(),
                file = sourceFile(location),
                line = location.lineNumber(),
            )
        }
    }

    /**
     * The workspace file of the code at [location], or null when its class has no source information or no file
     * matches. Code that Kotlin inlined from a library has none, as the workspace doesn't hold the library's sources.
     */
    fun sourceFile(location: Location): Path? = location.mappedSourcePath()?.let(sources::resolve)

    /** True when the class of [location] was compiled from a workspace file, even if the code there was inlined from elsewhere. */
    fun isInWorkspaceClass(location: Location): Boolean = location.classSourcePath()?.let(sources::resolve) != null

    fun variables(frame: StackFrame): FrameVariables {
        val variables = ArrayList<DebugVariable>()
        frame.thisObject()?.let { variables += store.variable("this", it) }
        return try {
            val locals = frame.visibleVariables()
            val values = frame.getValues(locals)
            val location = frame.location()
            val isKotlin = location.classSourcePath()?.endsWith(".kt") == true
            val isInlined = isKotlin && location.inlineCallLine() != null
            for (local in locals) {
                val name = if (isKotlin) shownKotlinName(local.name(), isInlined) ?: continue else local.name()
                variables += store.variable(name, values[local], local.typeName())
            }
            FrameVariables(variables, hasInfo = true)
        } catch (_: AbsentInformationException) {
            FrameVariables(variables, hasInfo = false)
        } catch (_: NativeMethodException) {
            FrameVariables(variables, hasInfo = false)
        }
    }

    /**
     * The name a local is shown by, or null to hide it. Kotlin adds locals of its own: markers of inlined code
     * (`$i$f$map`), the locals of inlined functions (`item$iv`) and of coroutines (`$completion`), and the receivers of
     * lambdas (`$this$apply`, shown as `this@apply`). Inside the inlined body of a function, its own locals are shown
     * without their `$iv`.
     */
    private fun shownKotlinName(name: String, isInlined: Boolean): String? {
        if (name.startsWith(KOTLIN_RECEIVER) && INLINED !in name) return "this@${name.removePrefix(KOTLIN_RECEIVER)}"
        val shown = if (isInlined) name.removeSuffix(INLINED) else name
        return shown.takeUnless { it.startsWith('$') || INLINED in it }
    }

    private companion object {
        const val MAX_FRAMES = 200
        const val KOTLIN_RECEIVER = "\$this$"
        const val INLINED = "\$iv"
    }
}
