package com.andmx.collaboration

import com.andmx.workspace.RemoteWorkspaceSpec
import org.junit.Assert.*
import org.junit.Test

class AssignmentTest {
    private val host = RemoteWorkspaceSpec(host = "fixture", username = "dev", password = "never-in-board", remotePath = "/repo")
    private val remote = AgentTarget.from(host, "fixed", "Codex")
    private val local = AgentTarget(location = "phone", project = "/local", backend = "AndMX")

    @Test fun targetBindsProjectIdentityAndHostKeyWithoutCopyingCredentials() {
        assertTrue(remote.matches(host, "fixed"))
        assertFalse(remote.matches(host, "changed"))
        assertFalse(remote.matches(host.copy(remotePath = "/elsewhere"), "fixed"))
        assertFalse(remote.matches(host.copy(host = "another"), "fixed"))
        assertFalse(remote.matches(host.copy(username = "another"), "fixed"))
        val task = assignments(remote, null, "test", false, false).single()
        val raw = wire.encodeToString(Assignment.serializer(), task)
        assertFalse(raw.contains(host.password))
        assertEquals(task, wire.decodeFromString<Assignment>(raw))
    }

    @Test fun dependentReviewNeedsSuccessAndNoOpenQuestions() {
        val (work, review) = assignments(remote, local, "test", false, false)
        assertFalse(review.unlocked(listOf(work)))
        val done = work.copy(snapshot = AgentSnapshot(phase = "done", text = "verified"))
        assertFalse(review.unlocked(listOf(done.copy(question = "pending"))))
        assertTrue(review.unlocked(listOf(done)))
        assertTrue(done.handoff().contains(work.id))
        assertTrue(done.handoff().contains("verified"))
    }

    @Test fun independentReviewUsesUniqueWorktreesAndNoSharedHistory() {
        val (a, b) = assignments(remote, remote, "test", true, false)
        assertTrue(a.isolated && b.isolated && a.unlocked(emptyList()) && b.unlocked(emptyList()))
        assertNotEquals(a.id, b.id)
        assertEquals(a.group, b.group)
        assertTrue(runCatching { assignments(remote.copy(resume = "old"), local, "test", true, false) }.isFailure)
    }
}
