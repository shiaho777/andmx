package com.andmx.llm.provider

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelProfilesTest {
    private val json = Json.parseToJsonElement(
        """
        {
          "profiles": [
            {"context":200000, "output":32000, "tools":true, "text":true, "image":false},
            {"model":".*glm-5\\.3.*", "context":1000000, "output":128000, "image":false, "reasoning":["low","high","max"]}
          ]
        }
        """.trimIndent(),
    ).let { it as kotlinx.serialization.json.JsonObject }

    @Test
    fun specificGlmRuleOverridesDefaultWindowAndOutput() {
        val match = ModelProfiles.resolve(json, "GLM-5.3", "anthropic-messages", null)
        assertTrue(match.specific)
        assertEquals(1_000_000, match.contextWindow)
        assertEquals(128_000, match.maxOutputTokens)
        assertEquals(listOf("low", "high", "max"), match.reasoning?.effortLevels)
        assertFalse(match.inputModalities.contains("image"))
    }

    @Test
    fun unknownIdKeepsCatchAllDefaults() {
        val match = ModelProfiles.resolve(json, "my-custom-model", null, null)
        assertFalse(match.specific)
        assertEquals(200_000, match.contextWindow)
        assertEquals(32_000, match.maxOutputTokens)
        assertTrue(match.supportsToolCall)
    }
}
