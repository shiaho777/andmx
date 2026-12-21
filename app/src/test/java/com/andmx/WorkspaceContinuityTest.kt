package com.andmx

import com.andmx.data.DiagnosticText
import com.andmx.exec.ProcessResult
import com.andmx.term.RemotePane
import com.andmx.workspace.RemoteHealth
import org.junit.Assert.*
import org.junit.Test

class WorkspaceContinuityTest {
    @Test fun capabilityProbeDoesNotInferWriteOrExportFromReadAccess() {
        val probe = RemoteHealth.parse("login banner\nANDMX_CAP:workspace\nANDMX_CAP:files\n", 23)
        assertTrue(probe.files)
        assertFalse(probe.export || probe.upload || probe.shell || probe.tmux || probe.checking)
        assertEquals(23L, probe.elapsedMs)
        assertThrows(IllegalArgumentException::class.java) { RemoteHealth.parse("ANDMX_CAP:files", 100) }
    }

    @Test fun snapshotUsesExactSessionAndNeverCreatesANewOne() {
        val id = "3b293240-446c-49ac-a8a2-ea4458a56901"
        assertNotEquals(RemotePane.storageKey("ssh://example/work", "old"), RemotePane.storageKey("ssh://example/work", "new"))
        val command = RemotePane.snapshot(id)
        assertTrue(command.contains("=andmx-$id"))
        assertFalse(command.contains("new-session"))
        assertThrows(IllegalArgumentException::class.java) { RemotePane.snapshot("x; echo injected") }
        val live = RemotePane.read(ProcessResult(0, "ANDMX_PANE:0:\n\u001b[2Jold output\n", "", 0))
        assertFalse(live.ended)
        assertTrue(live.text.contains("old output"))
        assertFalse(live.text.contains('\u001b'))
        val dead = RemotePane.read(ProcessResult(0, "ANDMX_PANE:1:24\nstopped", "", 0))
        assertTrue(dead.ended)
        assertEquals(24, dead.exit)
        assertNull(RemotePane.read(ProcessResult(73, "", "", 0)).exit)
        assertThrows(IllegalStateException::class.java) { RemotePane.read(ProcessResult(-1, "", "", 0, "timeout")) }
    }

    @Test fun sensitiveConfigAndNestedCredentialValuesStayOutOfDiagnostics() {
        val result = DiagnosticText.clean("""{"ok":true,"items":[{"apiKey":"fake-one","env":{"CUSTOM":"fake-two"}}],"url":"https://a.test/?sig=fake-three&n=2"}""")
        assertTrue("fake-" !in result)
        assertTrue("n=2" in result && "\"ok\":true" in result)
        assertFalse(DiagnosticText.clean("""{"method":"ext.setSecret","params":{"value":"fake-token"}}""").contains("fake-token"))
        assertFalse(DiagnosticText.clean("rpc {\"settings\":{\"extra\":\"fake-token\"}}").contains("fake-token"))
        assertFalse(DiagnosticText.clean("passphrase=\"line1\nfake-key\nline3\"").contains("fake-key"))
        assertFalse(DiagnosticText.clean("-----BEGIN PRIVATE KEY-----\nfake-key\nanother").contains("fake-key"))
    }
}
