package com.andmx

import com.andmx.data.DiagnosticText
import com.andmx.workspace.RemoteHealth
import org.junit.Assert.*
import org.junit.Test

class WorkspaceContinuityTest {
    @Test fun capabilityProbeDoesNotInferWriteOrExportFromReadAccess() {
        val probe = RemoteHealth.parse("login banner\nANDMX_CAP:workspace\nANDMX_CAP:files\n", 23)
        assertTrue(probe.files)
        assertFalse(probe.export || probe.upload || probe.checking)
        assertEquals(23L, probe.elapsedMs)
        assertThrows(IllegalArgumentException::class.java) { RemoteHealth.parse("ANDMX_CAP:files", 100) }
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
