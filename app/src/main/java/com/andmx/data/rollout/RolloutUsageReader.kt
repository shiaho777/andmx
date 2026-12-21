package com.andmx.data.rollout

import com.andmx.llm.TokenUsage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.time.Instant

/**
 * Reads real token usage out of rollout JSONL files.
 *
 * Usage charts used to estimate tokens from message length. The rollout log is
 * the authoritative record: every completed turn writes a `token_usage` event
 * next to the `turn_context` that names the model.
 */
object RolloutUsageReader {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    data class UsageEvent(
        val atMs: Long,
        val model: String,
        val tokens: Long,
        val usage: TokenUsage = TokenUsage(),
    )

    fun read(file: File): List<UsageEvent> {
        if (!file.isFile) return emptyList()
        val events = mutableListOf<UsageEvent>()
        val replay = UsageReplay()
        var model = ""
        file.useLines { lines ->
            for (line in lines) {
                if (!line.contains("turn_context") && !line.contains("token_usage")) continue
                val entry = runCatching { json.parseToJsonElement(line) as? JsonObject }
                    .getOrNull() ?: continue
                when (entry.string("type")) {
                    "turn_context" -> {
                        val payload = entry["payload"] as? JsonObject ?: continue
                        model = payload.string("model")
                    }
                    "event_msg" -> {
                        val payload = entry["payload"] as? JsonObject ?: continue
                        if (payload.string("type") != "token_usage") continue
                        val at = parseTime(entry.string("timestamp")) ?: continue
                        val msg = runCatching { json.decodeFromJsonElement(EventMsg.serializer(), payload) }.getOrNull() ?: continue
                        val delta = replay.accept(msg) ?: continue
                        if (delta.totalTokens > 0) events += UsageEvent(at, model, delta.totalTokens.toLong(), delta)
                    }
                }
            }
        }
        return events
    }

    private fun JsonObject.string(key: String): String =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()

    private fun parseTime(raw: String): Long? =
        runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
}

internal class UsageReplay {
    private val seen = hashSetOf<String>()
    var sum = TokenUsage()
        private set

    fun accept(event: EventMsg): TokenUsage? {
        val id = event.eventId?.takeIf { it.isNotBlank() } ?: event.turnId
        val input = event.inputTokens ?: 0
        val output = event.outputTokens ?: 0
        val usage = TokenUsage(
            input, event.cachedInputTokens ?: 0, output, event.reasoningOutputTokens ?: 0,
            event.totalTokens?.takeIf { it > 0 } ?: (input + output), event.cacheWriteTokens ?: 0,
        )
        if (usage.totalTokens <= 0 || (!id.isNullOrBlank() && !seen.add(id))) return null
        val delta = usage.deltaFrom(if (event.usageScope == "session") sum else TokenUsage())
        sum += delta
        return delta
    }
}
