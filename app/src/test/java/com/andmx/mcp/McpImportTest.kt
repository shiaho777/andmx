package com.andmx.mcp

import com.andmx.ui2.settings.pages.McpEntry
import com.andmx.ui2.settings.pages.toEntry
import org.junit.Assert.*
import org.junit.Test

class McpImportTest {
    @Test fun tomlVariablesRemainUnresolvedAndImportsStayInactive() {
        val rows = McpImport.parse("""
            [mcp_servers.local]
            command = "node"
            args = ["hello world", "", "a;b"]
            env_vars = ["API_TOKEN"]
            [mcp_servers.web]
            url = "https://example.org/mcp"
            bearer_token_env_var = "USER_KEY"
        """.trimIndent(), emptySet())
        val local = requireNotNull(rows.single { it.name == "local" }.config)
        assertEquals(listOf("API_TOKEN"), McpImport.missing(local))
        val stored = local.toEntry().copy(enabled = false).toLine()
        assertTrue(McpServerConfig.parse(stored).isEmpty())
        val restored = McpEntry.parse(stored).single()
        assertFalse(restored.enabled)
        assertTrue(restored.direct)
        assertEquals(listOf("hello world", "", "a;b"), restored.toConfig().args)
        assertEquals(listOf("USER_KEY"), McpImport.missing(requireNotNull(rows.single { it.name == "web" }.config)))
    }

    @Test fun blocksConflictsAndUnsupportedRestrictionsWithoutEchoingValues() {
        val rows = McpImport.parse("""{"mcpServers":{
            "existing":{"command":"node"},
            "bad":{"type":"http","url":"file:///etc"},
            "limited":{"command":"app","disabled_tools":["a"]},
            "web":{"url":"https://example.org/mcp","headers":{"X-Key":"secret-value"}},
            "noargs":{"command":"local"}
        }}""", setOf("Existing"))
        assertEquals(listOf("web","noargs"), rows.filter { it.selectable }.map { it.name })
        assertFalse(rows.flatMap { it.warnings }.joinToString().contains("secret-value"))
        assertTrue(rows.last().config!!.direct)
    }
}
