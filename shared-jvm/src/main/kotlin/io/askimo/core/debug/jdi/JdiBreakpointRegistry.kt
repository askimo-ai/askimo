/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import com.sun.jdi.AbsentInformationException
import com.sun.jdi.ArrayType
import com.sun.jdi.ClassNotPreparedException
import com.sun.jdi.Location
import com.sun.jdi.ReferenceType
import com.sun.jdi.VirtualMachine
import com.sun.jdi.request.BreakpointRequest
import com.sun.jdi.request.ClassPrepareRequest
import com.sun.jdi.request.EventRequest
import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.debug.DebugSourceResolver
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.name

/**
 * Keeps the breakpoints requested by the user set in a running program. A breakpoint is set in every loaded class
 * of its file, and in classes of that file as they load, at the exact line only: a line with no code stays
 * [BreakpointStatus.UNVERIFIED] rather than moving, because the next line with code may belong to another class
 * of the file. Not thread-safe; the session calls it with its lock held.
 *
 * Kotlin copies the body of an inline function into each class that calls it, and maps the copy back to the
 * function's file and lines. A class is therefore looked at for every file it maps code to, so that a breakpoint in
 * an inline function stops in each copy. Code mapped to files the workspace doesn't have, such as the inline functions
 * of the Kotlin library, never gets a breakpoint.
 */
internal class JdiBreakpointRegistry(
    private val vm: VirtualMachine,
    private val sources: DebugSourceResolver,
) {
    private val loadedBySourceName = HashMap<String, MutableList<ReferenceType>>()
    private val prepareRequests = HashMap<String, ClassPrepareRequest>()
    private val locationRequests = HashMap<Location, BreakpointRequest>()
    private var requested: List<Breakpoint> = emptyList()

    /** The status of every requested breakpoint, as of the last change. */
    var statuses: Map<Breakpoint, BreakpointStatus> = emptyMap()
        private set

    /** Sets exactly [breakpoints] in the program, adding and removing whatever differs from before. */
    fun update(breakpoints: List<Breakpoint>) {
        requested = breakpoints.distinct()
        synchronize()
    }

    /** A class finished loading; sets the breakpoints that belong in it. Classes of files nobody asked about are ignored. */
    fun classPrepared(type: ReferenceType) {
        var isNew = false
        for (sourceName in sourceNamesOf(type)) {
            val loaded = loadedBySourceName[sourceName] ?: continue
            // A type can be listed by `watch` and again by its own prepare event.
            if (type !in loaded) {
                loaded += type
                isNew = true
            }
        }
        if (isNew) synchronize()
    }

    private fun synchronize() {
        val names = requested.mapTo(HashSet()) { it.path.name }
        for (name in prepareRequests.keys.toList().filter { it !in names }) {
            prepareRequests.remove(name)?.let(vm.eventRequestManager()::deleteEventRequest)
            loadedBySourceName.remove(name)
        }
        names.filter { it !in prepareRequests }.forEach(::watch)

        val wanted = LinkedHashSet<Location>()
        val newStatuses = LinkedHashMap<Breakpoint, BreakpointStatus>()
        for (breakpoint in requested) {
            val found = locationsOf(breakpoint)
            newStatuses[breakpoint] = if (found.isEmpty()) BreakpointStatus.UNVERIFIED else BreakpointStatus.VERIFIED
            wanted += found
        }

        val manager = vm.eventRequestManager()
        for (location in locationRequests.keys.toList().filter { it !in wanted }) {
            locationRequests.remove(location)?.let(manager::deleteEventRequest)
        }
        for (location in wanted.filter { it !in locationRequests }) {
            locationRequests[location] = manager.createBreakpointRequest(location).apply {
                setSuspendPolicy(EventRequest.SUSPEND_ALL)
                enable()
            }
        }
        statuses = newStatuses
    }

    /** Starts listening for classes of the file called [sourceName] and collects the ones that are loaded already. */
    private fun watch(sourceName: String) {
        // The filter also matches the files a Kotlin class maps inlined code to.
        prepareRequests[sourceName] = vm.eventRequestManager().createClassPrepareRequest().apply {
            addSourceNameFilter(sourceName)
            setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD)
            enable()
        }
        loadedBySourceName[sourceName] = vm.allClasses()
            .filter { it !is ArrayType && it.isPrepared && !isPlatformClass(it.name()) && sourceName in sourceNamesOf(it) }
            .toMutableList()
    }

    private fun locationsOf(breakpoint: Breakpoint): List<Location> {
        val file = breakpoint.path.toAbsolutePath().normalize()
        val sourceName = breakpoint.path.name
        return loadedBySourceName[sourceName].orEmpty()
            .flatMap { lineLocations(it, sourceName, breakpoint.line) }
            .filter { isIn(it, file) }
    }

    /**
     * One location per method and place in it: a line that the compiler spreads over several places (a `for` header)
     * stops once, while each inlined copy of a line stops on its own.
     */
    private fun lineLocations(type: ReferenceType, sourceName: String, line: Int): List<Location> = try {
        type.locationsOfLine(type.defaultStratum(), sourceName, line)
            .groupBy { it.method() to it.lineNumber(JAVA_STRATUM) }
            .values.map { locations -> locations.minBy { it.codeIndex() } }
    } catch (_: AbsentInformationException) {
        emptyList()
    } catch (_: ClassNotPreparedException) {
        emptyList()
    }

    /** By the path under its source root, or else as the workspace file the resolver finds for that path. */
    private fun isIn(location: Location, file: Path): Boolean {
        val sourcePath = location.mappedSourcePath() ?: return false
        val text = file.invariantSeparatorsPathString
        return text == sourcePath || text.endsWith("/$sourcePath") || sources.resolve(sourcePath)?.toAbsolutePath()?.normalize() == file
    }

    private fun sourceNamesOf(type: ReferenceType): List<String> = try {
        type.sourceNames(type.defaultStratum())
    } catch (_: AbsentInformationException) {
        emptyList()
    }

    private fun isPlatformClass(name: String): Boolean = PLATFORM_PREFIXES.any(name::startsWith)

    private companion object {
        val PLATFORM_PREFIXES = listOf("java.", "javax.", "jdk.", "sun.", "com.sun.")
    }
}
