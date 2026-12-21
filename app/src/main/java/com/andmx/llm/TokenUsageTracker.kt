package com.andmx.llm

import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Token usage statistics for a single turn or accumulated across a session.
 * Mirrors Codex's TokenUsage struct.
 */
data class TokenUsage(
    val inputTokens: Int = 0,
    val cachedInputTokens: Int = 0,
    val outputTokens: Int = 0,
    val reasoningOutputTokens: Int = 0,
    val totalTokens: Int = 0,
    val cacheWriteTokens: Int = 0,
) {
    operator fun plus(other: TokenUsage): TokenUsage = TokenUsage(
        inputTokens = inputTokens + other.inputTokens,
        cachedInputTokens = cachedInputTokens + other.cachedInputTokens,
        outputTokens = outputTokens + other.outputTokens,
        reasoningOutputTokens = reasoningOutputTokens + other.reasoningOutputTokens,
        totalTokens = totalTokens + other.totalTokens,
        cacheWriteTokens = cacheWriteTokens + other.cacheWriteTokens,
    )

    fun deltaFrom(old: TokenUsage) = TokenUsage(
        (inputTokens - old.inputTokens).coerceAtLeast(0),
        (cachedInputTokens - old.cachedInputTokens).coerceAtLeast(0),
        (outputTokens - old.outputTokens).coerceAtLeast(0),
        (reasoningOutputTokens - old.reasoningOutputTokens).coerceAtLeast(0),
        (totalTokens - old.totalTokens).coerceAtLeast(0),
        (cacheWriteTokens - old.cacheWriteTokens).coerceAtLeast(0),
    )
}

/**
 * Rate limit information parsed from response headers.
 * Mirrors Codex's RateLimitStatusDetails.
 */
data class RateLimitStatus(
    val remaining: Int? = null,
    val limit: Int? = null,
    val resetAt: Long? = null,
    val limitReached: Boolean = false,
)

/**
 * Tracks token usage and rate limit status across turns.
 * Exposes a [StateFlow] for UI observation.
 */
class TokenUsageTracker {
    private val _sessionUsage = MutableStateFlow(TokenUsage())
    val sessionUsage: StateFlow<TokenUsage> = _sessionUsage.asStateFlow()

    private val _rateLimit = MutableStateFlow(RateLimitStatus())
    val rateLimit: StateFlow<RateLimitStatus> = _rateLimit.asStateFlow()

    private val _lastTurnUsage = MutableStateFlow(TokenUsage())
    val lastTurnUsage: StateFlow<TokenUsage> = _lastTurnUsage.asStateFlow()

    /** Record usage from a completed turn. */
    @Synchronized
    fun recordTurn(usage: TokenUsage) {
        _lastTurnUsage.value = usage
        _sessionUsage.value = _sessionUsage.value + usage
    }

    /** Update rate limit info from response headers. */
    fun updateRateLimit(status: RateLimitStatus) {
        _rateLimit.value = status
    }

    /** Reset session-level tracking (new conversation). */
    @Synchronized
    fun reset() {
        _sessionUsage.value = TokenUsage()
        _lastTurnUsage.value = TokenUsage()
        _rateLimit.value = RateLimitStatus()
    }

    @Synchronized
    fun restore(input: Int, output: Int, cached: Int = 0, total: Int = 0, written: Int = 0) {
        val usage = TokenUsage(
            inputTokens = input.coerceAtLeast(0),
            cacheWriteTokens = written.coerceAtLeast(0),
            cachedInputTokens = cached.coerceAtLeast(0),
            outputTokens = output.coerceAtLeast(0),
            totalTokens = if (total > 0) total else (input + output).coerceAtLeast(0),
        )
        _sessionUsage.value = usage
        _lastTurnUsage.value = TokenUsage()
    }

    /** Whether rate limit is critically low (< 10%). */
    fun isRateLimitCritical(): Boolean {
        val rl = _rateLimit.value
        val limit = rl.limit ?: return false
        val remaining = rl.remaining ?: return false
        return limit > 0 && remaining.toDouble() / limit < 0.1
    }

    /** Parse token usage from a JSON response object (usage field). */
    companion object {
        fun parseUsage(obj: kotlinx.serialization.json.JsonObject): TokenUsage {
            fun JsonObject.count(key: String) = (get(key) as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0)
            val details = (obj["prompt_tokens_details"] ?: obj["input_tokens_details"]) as? JsonObject
            val read = obj.count("cache_read_input_tokens")
            val written = obj.count("cache_creation_input_tokens")
            val cached = read ?: details?.count("cached_tokens") ?: obj.count("cached_input_tokens") ?: 0
            val input = obj.count("prompt_tokens") ?: ((obj.count("input_tokens") ?: 0) + (read ?: 0) + (written ?: 0))
            val output = obj.count("completion_tokens") ?: obj.count("output_tokens") ?: 0
            val outputDetails = (obj["completion_tokens_details"] ?: obj["output_tokens_details"]) as? JsonObject
            val reasoning = outputDetails?.count("reasoning_tokens") ?: obj.count("reasoning_output_tokens") ?: 0
            val total = obj.count("total_tokens")?.takeIf { it > 0 } ?: (input + output)
            return TokenUsage(input, cached, output, reasoning, total, written ?: details?.count("cache_write_tokens") ?: 0)
        }

        fun parseRateLimit(headers: java.net.HttpURLConnection): RateLimitStatus {
            fun header(name: String): Int? = headers.getHeaderField(name)?.toIntOrNull()
            val remaining = header("x-ratelimit-remaining-requests") ?: header("x-ratelimit-remaining-tokens")
            val limit = header("x-ratelimit-limit-requests") ?: header("x-ratelimit-limit-tokens")
            val resetStr = headers.getHeaderField("x-ratelimit-reset-requests")
                ?: headers.getHeaderField("x-ratelimit-reset-tokens")
            val resetAt = resetStr?.let { parseResetTime(it) }
            val reached = remaining != null && remaining == 0
            return RateLimitStatus(remaining, limit, resetAt, reached)
        }

        private fun parseResetTime(value: String): Long? {
            // OpenAI uses formats like "1s", "500ms", "1m30s"
            val numRegex = Regex("(\\d+)([smh])")
            var totalMs = 0L
            for (match in numRegex.findAll(value)) {
                val n = match.groupValues[1].toLong()
                totalMs += when (match.groupValues[2]) {
                    "s" -> n * 1000
                    "m" -> n * 60_000
                    "h" -> n * 3_600_000
                    else -> n
                }
            }
            return if (totalMs > 0) System.currentTimeMillis() + totalMs else null
        }
    }
}
