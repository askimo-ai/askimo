/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.state

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The files the user saved from the editor, with the fingerprint of what was written, so a change the
 * user made during an agent turn isn't reviewed as the agent's. Take a [mark] when the turn starts and
 * read [fingerprintsSince] it when the turn ends.
 */
internal object AgentWorkspaceUserWrites {
    private const val MAX_ENTRIES = 1_000

    private data class Write(val sequence: Long, val fingerprint: String)

    private val sequence = AtomicLong()
    private val writes = ConcurrentHashMap<String, Write>()

    fun mark(): Long = sequence.get()

    fun record(file: File, fingerprint: String) {
        writes[key(file)] = Write(sequence.incrementAndGet(), fingerprint)
        if (writes.size > MAX_ENTRIES) {
            writes.entries.minByOrNull { it.value.sequence }?.let { writes.remove(it.key, it.value) }
        }
    }

    /** Absolute normalized path to fingerprint, for the files saved after [mark]. */
    fun fingerprintsSince(mark: Long): Map<String, String> = writes.entries
        .filter { it.value.sequence > mark }
        .associate { it.key to it.value.fingerprint }

    fun key(file: File): String = file.absoluteFile.normalize().path
}
