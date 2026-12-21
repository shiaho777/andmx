package com.andmx.collaboration

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.workspace.*
import androidx.core.content.FileProvider
import com.andmx.data.AndmxDatabase
import com.andmx.data.ConversationEntity
import com.andmx.ui2.chat.ProjectImport
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SshAgentTest {
    @Test fun verifiedRemoteSurvivesDisconnectAndApprovesOnlyOnce() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val project = args.getString("fixturePath")
        assumeTrue(project != null)
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = RemoteWorkspaceStore(ctx)
        val spec = RemoteWorkspaceSpec(host = "127.0.0.1", username = "test", port = args.getString("fixturePort")!!.toInt(),
            password = "fixture", authMethod = "PASSWORD", remotePath = project!!)
        val prefs = ctx.getSharedPreferences("ssh_host_keys", Context.MODE_PRIVATE)
        assumeTrue(!prefs.contains(spec.endpoint))
        val previous = store.activeRemoteId.value
        val priorHome = store.sessionHome.value
        try {
            val challenge = store.connect(spec)
            val proof = requireNotNull(challenge.proof) { challenge.message }
            assertEquals(args.getString("fixturePin"), proof.fingerprint)
            assertFalse(challenge.ok)
            store.trust(spec, proof)
            val connected = store.connect(spec)
            assertTrue(connected.message, connected.ok)
            val manager = ProjectManager(ctx)
            val local = manager.hostPath.value
            val oldRemote = manager.currentRemoteSpec()
            val source = File.createTempFile("ssh-test", ".bin", ctx.cacheDir)
            val dao = AndmxDatabase.get(ctx).dao()
            val owner = dao.insertConversation(ConversationEntity(project = spec.workspaceUri, title = "SSH transfer"))
            try {
                manager.selectRemoteProject(spec)
                val features = RemoteHealth.inspect(ctx, spec)
                assertTrue(features.files && features.tmux && features.upload && features.export && features.python)
                val pane = com.andmx.term.TerminalSession(ctx, remote = spec, restoredId = java.util.UUID.randomUUID().toString())
                try {
                    pane.write("stale\n")
                    pane.start()
                    withTimeout(15000) { while (!pane.state.value.running) delay(50) }
                    assertEquals("last output before disconnect", pane.state.value.snapshot)
                    assertTrue(pane.screen.contains("active shell"))
                    manager.clearProject()
                    pane.write("wrong-project\n")
                    manager.selectRemoteProject(spec)
                    pane.write("fresh\n")
                    withTimeout(15000) { while (pane.state.value.running) delay(50) }
                    assertFalse(pane.state.value.ended)
                } finally {
                    pane.destroy()
                }
                source.writeBytes(ByteArray(65536) { it.toByte() })
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", source)
                val plan = ProjectImport.inspect(ctx, owner, uri, "payload.bin")
                plan.transfer(ctx)
                assertTrue(runCatching { plan.transfer(ctx) }.isFailure)
            } finally {
                when {
                    oldRemote != null -> manager.selectRemoteProject(oldRemote)
                    local != null -> manager.selectProject(local)
                    else -> manager.clearProject()
                }
                dao.deleteConversation(owner)
                source.delete()
            }
            val link = AgentLink(ctx)
            val target = AgentTarget.from(connected.spec!!, proof.fingerprint, "fixture-acp")
            assertTrue("fixture-acp" in link.probe(target).available)
            var task = assignments(target, null, "check", false, false).single()
            suspend fun until(predicate: (AgentSnapshot) -> Boolean) = withTimeout(20000) {
                while (!predicate(task.snapshot)) {
                    delay(180)
                    link.request(task, "status")?.let { task = task.copy(snapshot = it) }
                }
            }
            link.request(task, "prepare")
            until { it.phase == "ready" }
            link.request(task, "send")
            DeviceSsh.close(spec.id)
            until { it.approvals.isNotEmpty() }
            val approval = task.snapshot.approvals.single()
            assertEquals("part", task.snapshot.text)
            assertEquals("yes", approval.choices.single().id)
            link.request(task, "answer", "yes", approval.id)
            until { it.phase == "done" }
            assertEquals("part ok", task.snapshot.text)
            DeviceSsh.close(spec.id)
            prefs.edit().putString(spec.endpoint, "changed").commit()
            assertFalse(store.connect(spec).ok)
        } finally {
            store.delete(spec.id)
            store.setActive(previous)
            ctx.getSharedPreferences("andmx_remote_workspace", Context.MODE_PRIVATE).edit().putString("session_home", priorHome).commit()
            prefs.edit().remove(spec.endpoint).commit()
        }
        Unit
    }
}
