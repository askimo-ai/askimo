/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.run.state

import io.askimo.core.agent.AgentMode
import io.askimo.core.agent.changes.domain.AgentFileChangeKind
import io.askimo.core.agent.changes.service.FileDigests
import io.askimo.core.agent.changes.service.WorkspaceChangeTracker
import io.askimo.core.vcs.diff.LineChangeType
import io.askimo.core.vcs.diff.LineDiff
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.agent.common.state.AgentWorkspaceUserWrites
import io.askimo.ui.agent.run.model.AgentChangeProblem
import io.askimo.ui.agent.run.model.AgentChangeStatus
import io.askimo.ui.agent.run.model.AgentInlineDiff
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@AskimoTestHome
class AgentChangeReviewTest {
    @TempDir
    lateinit var temp: Path

    private lateinit var workspace: File
    private lateinit var review: AgentChangeReview
    private val dirty = mutableSetOf<String>()

    private val documents = object : AgentChangeDocuments {
        override fun hasUnsavedEdits(file: File): Boolean = file.name in dirty

        override suspend fun reload(file: File) = Unit
    }

    @BeforeEach
    fun setUp() {
        workspace = temp.resolve("workspace").toFile().apply { mkdirs() }
        review = AgentChangeReview(workspace, { WorkspaceChangeTracker.create(it) }, documents)
    }

    @AfterEach
    fun tearDown() {
        review.close()
    }

    @Test
    fun `a pending change keeps its first baseline across turns and deny restores it`() = runBlocking {
        file("a.txt").writeText("v1")
        turn(AgentMode.AGENT) { file("a.txt").writeText("v2") }
        turn(AgentMode.AGENT) { file("a.txt").writeText("v3") }

        val entry = review.state.value.entries.single()
        assertEquals(AgentChangeStatus.PENDING, entry.status)
        review.deny("a.txt")

        assertEquals("v1", file("a.txt").readText())
        assertTrue(review.state.value.entries.isEmpty())
    }

    @Test
    fun `a file the agent puts back as it was leaves the review`() = runBlocking {
        file("a.txt").writeText("v1")
        turn(AgentMode.AGENT) { file("a.txt").writeText("v2") }
        turn(AgentMode.AGENT) { file("a.txt").writeText("v1") }

        assertTrue(review.state.value.entries.isEmpty())
    }

    @Test
    fun `autopilot changes can be undone until the next turn starts`() = runBlocking {
        turn(AgentMode.AUTOPILOT) { file("new.txt").writeText("new") }
        val entry = review.state.value.entries.single()
        assertEquals(AgentChangeStatus.AUTO_ACCEPTED, entry.status)
        assertEquals(AgentFileChangeKind.ADDED, entry.kind)

        review.deny("new.txt")
        assertFalse(file("new.txt").exists())

        turn(AgentMode.AUTOPILOT) { file("other.txt").writeText("x") }
        turn(AgentMode.AGENT) {}
        assertTrue(review.state.value.entries.isEmpty())
        assertTrue(file("other.txt").exists())
    }

    @Test
    fun `changes in ask or plan are flagged as unexpected`() = runBlocking {
        turn(AgentMode.PLAN) { file("plan.txt").writeText("x") }

        val entry = review.state.value.entries.single()
        assertTrue(entry.isUnexpected)
        assertEquals(AgentChangeStatus.PENDING, entry.status)
    }

    @Test
    fun `deny is refused while a turn runs and while the file has unsaved edits`() = runBlocking {
        file("a.txt").writeText("v1")
        turn(AgentMode.AGENT) { file("a.txt").writeText("v2") }

        val handle = review.beginTurn()
        review.deny("a.txt")
        assertEquals("v2", file("a.txt").readText())
        review.finishTurn(handle, AgentMode.AGENT)

        dirty += "a.txt"
        review.deny("a.txt")
        assertEquals("v2", file("a.txt").readText())
        assertEquals(AgentChangeProblem.UnsavedEdits("a.txt"), review.state.value.problem)
    }

    @Test
    fun `deny asks before overwriting a file changed after the review, and force overwrites it`() = runBlocking {
        file("a.txt").writeText("v1")
        turn(AgentMode.AGENT) { file("a.txt").writeText("v2") }
        file("a.txt").writeText("mine")

        review.deny("a.txt")
        assertEquals("mine", file("a.txt").readText())
        assertEquals(AgentChangeProblem.ChangedSinceReview("a.txt"), review.state.value.problem)

        review.deny("a.txt", force = true)
        assertEquals("v1", file("a.txt").readText())
        assertNull(review.state.value.problem)
    }

    @Test
    fun `a file the user saves from the editor during a turn is not reviewed`() = runBlocking {
        turn(AgentMode.AGENT) {
            file("mine.txt").writeText("typed")
            AgentWorkspaceUserWrites.record(file("mine.txt"), FileDigests.of(file("mine.txt").toPath())!!)
            file("agent.txt").writeText("agent")
        }

        assertEquals(listOf("agent.txt"), review.state.value.entries.map { it.path })
    }

    @Test
    fun `a running turn's changes are listed before it finishes and follow the files`() = runBlocking {
        file("a.txt").writeText("v1")
        val handle = review.beginTurn()

        file("a.txt").writeText("v2")
        file("new.txt").writeText("new")
        review.refresh(handle, AgentMode.AGENT)
        assertEquals(listOf("a.txt", "new.txt"), review.state.value.entries.map { it.path })
        assertTrue(review.state.value.isTurnRunning)

        file("new.txt").delete()
        review.refresh(handle, AgentMode.AGENT)
        assertEquals(listOf("a.txt"), review.state.value.entries.map { it.path })

        review.finishTurn(handle, AgentMode.AGENT)
        assertEquals(listOf("a.txt"), review.state.value.entries.map { it.path })
        assertFalse(review.state.value.isTurnRunning)
    }

    @Test
    fun `a file accepted while the turn runs comes back only when the agent changes it again`() = runBlocking {
        val handle = review.beginTurn()
        file("a.txt").writeText("v1")
        review.refresh(handle, AgentMode.AGENT)
        review.accept("a.txt")

        review.refresh(handle, AgentMode.AGENT)
        assertTrue(review.state.value.entries.isEmpty())

        file("a.txt").writeText("v2")
        review.finishTurn(handle, AgentMode.AGENT)
        assertEquals(listOf("a.txt"), review.state.value.entries.map { it.path })
    }

    @Test
    fun `a deny queued while the turn runs puts the file back when the turn ends, with the agent's last write`() = runBlocking {
        file("a.txt").writeText("v1")
        file("b.txt").writeText("keep")
        val handle = review.beginTurn()
        file("a.txt").writeText("v2")
        file("b.txt").writeText("agent")
        review.refresh(handle, AgentMode.AGENT)

        assertTrue(review.denyAfterTurn("a.txt"))
        review.accept("a.txt")
        assertTrue(review.state.value.isDenying("a.txt"))
        assertEquals("v2", file("a.txt").readText())

        file("a.txt").writeText("v3")
        review.finishTurn(handle, AgentMode.AGENT)

        assertEquals("v1", file("a.txt").readText())
        assertEquals("agent", file("b.txt").readText())
        assertEquals(listOf("b.txt"), review.state.value.entries.map { it.path })
        assertTrue(review.state.value.denyAfterTurn.isEmpty())
    }

    @Test
    fun `deny all queued while the turn runs puts back files the agent writes after it`() = runBlocking {
        file("a.txt").writeText("v1")
        val handle = review.beginTurn()
        file("a.txt").writeText("v2")
        review.refresh(handle, AgentMode.AGENT)

        assertTrue(review.denyAfterTurn(null))
        file("late.txt").writeText("late")
        review.finishTurn(handle, AgentMode.AGENT)

        assertEquals("v1", file("a.txt").readText())
        assertFalse(file("late.txt").exists())
        assertTrue(review.state.value.entries.isEmpty())
        assertFalse(review.state.value.isDenyAllAfterTurn)
        assertFalse(review.denyAfterTurn(null), "nothing to queue once no turn runs")
    }

    @Test
    fun `a new conversation during a turn stops listing that turn's changes`() = runBlocking {
        val handle = review.beginTurn()
        file("old.txt").writeText("x")
        review.refresh(handle, AgentMode.AGENT)
        assertEquals(listOf("old.txt"), review.state.value.entries.map { it.path })

        review.startConversation(this).join()
        review.refresh(handle, AgentMode.AGENT)
        assertTrue(review.state.value.entries.isEmpty())
    }

    @Test
    fun `the watch lists changes after an agent tool call`() = runBlocking {
        val handle = review.beginTurn()
        val watch = review.watch(handle, this) { AgentMode.AGENT }
        file("live.txt").writeText("x")
        watch.onActivity()

        withTimeout(15_000) {
            while (review.state.value.entries.isEmpty()) delay(100)
        }
        watch.stop()
        review.finishTurn(handle, AgentMode.AGENT)
        assertEquals(listOf("live.txt"), review.state.value.entries.map { it.path })
    }

    @Test
    fun `a new conversation forgets pending changes and leaves them on disk`() = runBlocking {
        file("a.txt").writeText("v1")
        turn(AgentMode.AGENT) { file("a.txt").writeText("v2") }

        review.startConversation(this)
        turn(AgentMode.AGENT) { file("b.txt").writeText("b") }

        assertEquals(listOf("b.txt"), review.state.value.entries.map { it.path })
        assertEquals("v2", file("a.txt").readText())
    }

    @Test
    fun `a turn still running when a new conversation starts adds nothing to it`() = runBlocking {
        val handle = review.beginTurn()
        file("old.txt").writeText("x")
        review.startConversation(this).join()
        review.finishTurn(handle, AgentMode.AGENT)

        assertTrue(review.state.value.entries.isEmpty())
        assertFalse(review.state.value.isTurnRunning)
    }

    @Test
    fun `accepting and finishing turns at the same time loses no entry`() = runBlocking {
        repeat(REPEATS) { round ->
            val names = (0 until FILES).map { "f$round-$it.txt" }
            turn(AgentMode.AGENT) { names.forEach { file(it).writeText("x") } }
            val handle = review.beginTurn()
            file("late-$round.txt").writeText("x")
            listOf(
                async { review.finishTurn(handle, AgentMode.AGENT) },
                async { names.take(FILES / 2).forEach { review.accept(it) } },
            ).awaitAll()

            val paths = review.state.value.entries.map { it.path }.toSet()
            assertTrue(names.drop(FILES / 2).all { it in paths })
            assertTrue("late-$round.txt" in paths)
            assertTrue(names.take(FILES / 2).none { it in paths })
            review.acceptAll()
        }
    }

    @Test
    fun `the inline diff compares the baseline with the editor's text and counts the lines`() = runBlocking {
        file("a.txt").writeText("one\ntwo\nthree\n")
        file("bin.dat").writeBytes(byteArrayOf(1, 0, 2))
        turn(AgentMode.AGENT) {
            file("a.txt").writeText("one\n2\nthree\nfour\n")
            file("bin.dat").writeBytes(byteArrayOf(1, 0, 3))
        }

        val onDisk = review.inlineDiff("a.txt") as AgentInlineDiff.Ready
        assertEquals(listOf(LineChangeType.MODIFIED, LineChangeType.ADDED), onDisk.hunks.map { it.change.type })
        assertEquals(listOf("two"), onDisk.hunks.first().removedLines)
        assertEquals(2 to 1, onDisk.added to onDisk.removed)

        val unsaved = review.inlineDiff("a.txt", currentText = "one\ntwo\nthree\n") as AgentInlineDiff.Ready
        assertTrue(unsaved.hunks.isEmpty())
        assertEquals(AgentInlineDiff.Binary, review.inlineDiff("bin.dat"))
        assertEquals(AgentInlineDiff.Unavailable, review.inlineDiff("not-reviewed.txt"))
    }

    @Test
    fun `keeping a part hides it in the editor, and keeping the last part accepts the file`() = runBlocking {
        file("a.txt").writeText("a\nb\nc\nd\n")
        turn(AgentMode.AGENT) { file("a.txt").writeText("A\nb\nc\nD\n") }
        val text = file("a.txt").readText()
        val (first, second) = (review.inlineDiff("a.txt", text) as AgentInlineDiff.Ready).hunks

        review.keepHunk("a.txt", first, text)
        assertEquals(listOf(second), (review.inlineDiff("a.txt", text) as AgentInlineDiff.Ready).hunks)
        assertEquals(listOf("a.txt"), review.state.value.entries.map { it.path })

        review.keepHunk("a.txt", second, text)
        assertTrue(review.state.value.entries.isEmpty())
        assertEquals("A\nb\nc\nD\n", file("a.txt").readText())
    }

    @Test
    fun `after a part is undone in the editor, deny needs no overwrite, and undoing all of it leaves the review`() = runBlocking {
        file("a.txt").writeText("a\nb\nc\nd\n")
        file("b.txt").writeText("x\n")
        turn(AgentMode.AGENT) {
            file("a.txt").writeText("A\nb\nc\nD\n")
            file("b.txt").writeText("y\n")
        }
        val hunk = (review.inlineDiff("a.txt") as AgentInlineDiff.Ready).hunks.first()
        file("a.txt").writeText(LineDiff.undoHunk(file("a.txt").readText(), hunk))

        review.settle("a.txt")
        review.deny("a.txt")
        assertNull(review.state.value.problem)
        assertEquals("a\nb\nc\nd\n", file("a.txt").readText())

        file("b.txt").writeText("x\n")
        review.settle("b.txt")
        assertTrue(review.state.value.entries.isEmpty())
    }

    private suspend fun turn(mode: AgentMode, agent: () -> Unit) {
        val handle = review.beginTurn()
        agent()
        review.finishTurn(handle, mode)
    }

    private fun file(name: String) = File(workspace, name)

    private companion object {
        const val REPEATS = 3
        const val FILES = 6
    }
}
