/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug.jdi

import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Sits between a debugger and a program that waits for it with suspend=y, and plays the program's start as a slow
 * machine can. The program suspends itself for its start event only after the debugger has connected, so a resume that
 * the debugger sends before that event can reach the program first and change nothing. The relay hands the start event
 * to the debugger [holdMillis] late, and answers every resume sent before it without passing it on.
 */
internal class LateStartRelay(private val programPort: Int, private val holdMillis: Long) : AutoCloseable {
    private val server = ServerSocket(0, 1, LOOPBACK)
    private val lock = Any()

    // Guarded by `lock`, which every write to the debugger holds too.
    private val sockets = ArrayList<Socket>()
    private var isStartDelivered = false

    val port: Int = server.localPort

    init {
        thread(name = "jdwp-relay-$port", isDaemon = true) { relay() }
    }

    override fun close() {
        server.close()
        closeSockets()
    }

    private fun relay() = pump {
        val debugger = server.accept().also(::keep)
        val program = Socket(LOOPBACK, programPort).also(::keep)
        val toDebugger = debugger.getOutputStream()
        thread(name = "jdwp-relay-$port-commands", isDaemon = true) {
            pump { forwardCommands(DataInputStream(debugger.getInputStream()), program.getOutputStream(), toDebugger) }
        }
        forwardEvents(DataInputStream(program.getInputStream()), toDebugger)
    }

    private fun forwardCommands(input: DataInputStream, toProgram: OutputStream, toDebugger: OutputStream) {
        toProgram.write(input.readHandshake())
        while (true) {
            val packet = input.readPacket()
            val isAnswered = packet.isResume() && synchronized(lock) {
                if (!isStartDelivered) toDebugger.write(packet.emptyReply())
                !isStartDelivered
            }
            if (!isAnswered) toProgram.write(packet)
        }
    }

    private fun forwardEvents(input: DataInputStream, toDebugger: OutputStream) {
        val handshake = input.readHandshake()
        synchronized(lock) { toDebugger.write(handshake) }
        while (true) {
            val packet = input.readPacket()
            if (packet.isStartEvent()) {
                thread(name = "jdwp-relay-$port-start", isDaemon = true) { pump { deliverLate(packet, toDebugger) } }
            } else {
                synchronized(lock) { toDebugger.write(packet) }
            }
        }
    }

    private fun deliverLate(start: ByteArray, toDebugger: OutputStream) {
        Thread.sleep(holdMillis)
        synchronized(lock) {
            isStartDelivered = true
            toDebugger.write(start)
        }
    }

    private fun keep(socket: Socket) = synchronized(lock) { sockets += socket }

    private fun closeSockets() = synchronized(lock) { sockets.forEach(Socket::close) }

    /** Runs [block] until either side goes away, and then closes both. */
    private fun pump(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
            closeSockets()
        }
    }

    private companion object {
        val LOOPBACK: InetAddress = InetAddress.getByName("127.0.0.1")

        // "JDWP-Handshake", which each side sends once before its packets.
        const val HANDSHAKE_LENGTH = 14

        // A packet's header: length (4 bytes), id (4), flags (1), then a command's set and number or a reply's error code.
        const val ID = 4
        const val FLAGS = 8
        const val COMMAND_SET = 9
        const val COMMAND = 10
        const val HEADER_LENGTH = 11
        const val REPLY_FLAG = 0x80

        // An Event.Composite's data: suspend policy (1 byte), number of events (4), then the first event's kind.
        const val FIRST_EVENT_KIND = 16

        const val VIRTUAL_MACHINE = 1
        const val RESUME = 9
        const val EVENT = 64
        const val COMPOSITE = 100
        const val VM_START = 90

        fun DataInputStream.readHandshake() = ByteArray(HANDSHAKE_LENGTH).also(::readFully)

        fun DataInputStream.readPacket(): ByteArray {
            val length = readInt()
            val packet = ByteArray(length)
            ByteBuffer.wrap(packet).putInt(length)
            readFully(packet, Int.SIZE_BYTES, length - Int.SIZE_BYTES)
            return packet
        }

        fun ByteArray.isCommand(set: Int, command: Int) = this[FLAGS].toInt() and REPLY_FLAG == 0 && this[COMMAND_SET].toInt() == set && this[COMMAND].toInt() == command

        fun ByteArray.isResume() = isCommand(VIRTUAL_MACHINE, RESUME)

        fun ByteArray.isStartEvent() = isCommand(EVENT, COMPOSITE) && this[FIRST_EVENT_KIND].toInt() == VM_START

        /** The reply to this command, without an error and without data, as VirtualMachine.Resume gets it. */
        fun ByteArray.emptyReply(): ByteArray = ByteBuffer.allocate(HEADER_LENGTH)
            .putInt(HEADER_LENGTH)
            .putInt(ByteBuffer.wrap(this).getInt(ID))
            .put(REPLY_FLAG.toByte())
            .putShort(0)
            .array()
    }
}
