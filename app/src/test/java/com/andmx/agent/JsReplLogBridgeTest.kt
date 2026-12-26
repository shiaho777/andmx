package com.andmx.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JsReplLogBridgeTest {
    @Test
    fun bridgeCollectsAndDrainsLines() {
        val bridge = JsReplRuntime.LogBridge()
        bridge.log("first")
        bridge.log("second")
        assertEquals(listOf("first", "second"), bridge.drain())
        assertTrue(bridge.drain().isEmpty())
    }
}
