/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import io.askimo.core.debug.DebugPort
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.tools.ToolProvider
import kotlin.io.path.extension
import kotlin.test.fail

/** A running JVM that waits for a debugger, started by [JdiTestWorkspace.launch]. */
internal class Debuggee(val process: Process, val port: Int) {
    private val captured = StringBuffer()
    private val reader = Thread { process.inputStream.bufferedReader().forEachLine { captured.append(it).append('\n') } }
        .apply {
            isDaemon = true
            start()
        }

    /** Everything the program and its JVM printed so far. */
    val output: String get() = captured.toString()

    /** Waits for the JVM's debug agent to listen, for a client that connects only once, unlike the debugger. */
    fun awaitListening() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(LISTEN_TIMEOUT_SECONDS)
        while (LISTENING !in output) {
            if (!process.isAlive || System.nanoTime() > deadline) fail("The program doesn't listen for a debugger.\n$output")
            Thread.sleep(POLL_MILLIS)
        }
    }

    /** Waits for the JVM to exit and its output reader to finish, then returns the exit code. */
    fun awaitExit(): Int {
        if (!process.waitFor(EXIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) fail("The program didn't end.\n$output")
        reader.join(JOIN_MILLIS)
        return process.exitValue()
    }

    fun destroy() {
        process.destroyForcibly()
        // Windows can keep the temporary classes locked until the JVM actually exits.
        awaitExit()
    }

    private companion object {
        const val LISTENING = "Listening for transport dt_socket"
        const val LISTEN_TIMEOUT_SECONDS = 60L
        const val POLL_MILLIS = 20L
        const val EXIT_TIMEOUT_SECONDS = 60L
        const val JOIN_MILLIS = 5_000L
    }
}

/** Source files in a temporary directory, compiled with the JDK's own compiler and launched with a JDWP agent. */
internal class JdiTestWorkspace(private val root: Path) {
    /** The workspace the debugger resolves sources in. Files outside it, under `lib`, play the part of a library. */
    val sources: Path = root.resolve("workspace")
    private val library: Path = root.resolve("lib")
    private val classes: Path = root.resolve("classes")
    private val launched = ArrayList<Debuggee>()

    fun source(relative: String, text: String): Path = write(sources.resolve(relative), text)

    fun librarySource(relative: String, text: String): Path = write(library.resolve(relative), text)

    /** [withVariableNames] false leaves out the local variable table, as a plain `javac` without `-g` does. */
    fun compile(withVariableNames: Boolean = true) {
        Files.createDirectories(classes)
        val files = listOf(sources, library).filter(Files::isDirectory).flatMap { directory ->
            Files.walk(directory).use { stream -> stream.filter { it.extension == "java" }.map(Path::toString).toList() }
        }
        val compiler = ToolProvider.getSystemJavaCompiler() ?: fail("This test needs a JDK.")
        val errors = ByteArrayOutputStream()
        val options = listOfNotNull("-g".takeIf { withVariableNames }, "-d", classes.toString()) + files
        val status = compiler.run(null, null, PrintStream(errors), *options.toTypedArray())
        if (status != 0) fail("Could not compile the test program:\n$errors")
    }

    /** Starts [mainClass] on [port], held back until a debugger connects. */
    fun launch(mainClass: String, port: Int = DebugPort.free()): Debuggee {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val agent = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$port"
        val process = ProcessBuilder(java, agent, "-cp", classes.toString(), mainClass).redirectErrorStream(true).start()
        return Debuggee(process, port).also { launched += it }
    }

    fun cleanUp() {
        launched.forEach(Debuggee::destroy)
    }

    private fun write(file: Path, text: String): Path {
        Files.createDirectories(file.parent)
        return Files.writeString(file, text)
    }

    companion object {
        /** The 1-based line of [file] that holds `// @marker`. */
        fun lineOf(file: Path, marker: String): Int {
            val index = Files.readAllLines(file).indexOfFirst { it.contains("// @$marker") }
            if (index < 0) fail("No marker @$marker in $file")
            return index + 1
        }
    }
}
