package com.andmx.llm

import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.wire.AdapterFactory
import com.andmx.llm.wire.WireAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Provider-agnostic chat interface so the agent loop can be tested with fakes
 * and swapped between backends.
 *
 * The provider (base URL, key, protocol) is bound when the client is built, not
 * passed per call — so the interface deals only in request payloads.
 */
interface LlmApi {
    val managesRetries: Boolean get() = false
    suspend fun chat(request: ChatRequest): Result<ApiMessage>

    fun chatStream(request: ChatRequest): Flow<LlmStreamEvent> = flow {
        chat(request)
            .onSuccess { msg ->
                msg.content?.takeIf { it.isNotEmpty() }?.let { emit(LlmStreamEvent.Content(it)) }
                emit(LlmStreamEvent.Completed(msg))
            }
            .onFailure { throw it }
    }
}

/**
 * HTTP chat client that delegates all protocol specifics to a [WireAdapter].
 *
 * The adapter is chosen from [ProviderDefinition.kind] at construction; this
 * class then owns only the transport: retries, headers, token tracking, and the
 * SSE read loop. Mirrors Codex's model_client (x-codex-installation-id,
 * exponential backoff, rate-limit awareness).
 *
 * Retry policy mirrors the AI-SDK layer: HTTP 408/409/429 and 5xx are
 * retryable, everything else fails fast; a server `retry-after` /
 * `retry-after-ms` header overrides exponential backoff (capped at 60s);
 * 429 always backs off instead of hammering.
 *
 * @param def      the bound provider definition (URL/key/headers/retry policy)
 * @param tracker  optional token-usage recorder
 * @param adapter  the wire adapter; defaults to one selected from [def].kind
 */
class LlmClient(
    private val def: ProviderDefinition,
    private val tracker: TokenUsageTracker? = null,
    private val adapter: WireAdapter = AdapterFactory.forKind(def.kind),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false },
    private val installationId: String = UUID.randomUUID().toString(),
) : LlmApi {

    override val managesRetries = true

    override suspend fun chat(request: ChatRequest) = measuredChat(request) {}

    internal suspend fun measuredChat(
        request: ChatRequest, notify: suspend (LlmStreamEvent) -> Unit,
    ): Result<ApiMessage> = withContext(Dispatchers.IO) {
        try {
            Result.success(send(request, def.requestMaxRetries, notify, ::doChat))
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    private suspend fun <T> send(
        original: ChatRequest,
        retries: Int,
        notify: suspend (LlmStreamEvent) -> Unit,
        perform: suspend (ChatRequest) -> T,
        committed: () -> Boolean = { false },
    ): T {
        var request = RequestImages.project(original)
        var reduced = false
        val start = System.nanoTime()
        val limit = retries.coerceIn(0, 10)
        var attempt = 0
        while (true) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (request !== original) {
                val omitted = original.messages.sumOf { it.imageUrls?.size ?: 0 } - request.messages.sumOf { it.imageUrls?.size ?: 0 }
                notify(LlmStreamEvent.MediaOmitted(omitted))
            }
            try {
                return perform(request)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (committed() || attempt >= limit) throw failure
                val wait = when {
                    failure is HttpStatusException && failure.statusCode == 413 && !reduced -> {
                        val smaller = RequestImages.project(request, reduced = true)
                        if (smaller === request) throw failure
                        reduced = true
                        request = smaller
                        0L
                    }
                    failure is RetryableHttpException || failure is RateLimitException ||
                        failure is java.io.IOException && failure !is javax.net.ssl.SSLException -> retryDelayMs(failure, attempt)
                    else -> throw failure
                }
                if ((System.nanoTime() - start) / 1_000_000 + wait > 60_000) throw failure
                notify(LlmStreamEvent.Retry(++attempt, limit, wait))
                delay(wait)
            }
        }
    }

    private fun doChat(request: ChatRequest): ApiMessage {
        val body = VideoAttachments.requestBody(request.copy(stream = false), def) { adapter.encodeRequest(it, def) }
        val text = doPost(body, stream = false)
        val message = adapter.parseResponse(text)
        val usage = adapter.extractUsage(text)?.let(TokenUsageTracker::parseUsage) ?: return message
        tracker?.recordTurn(usage)
        return message.copy(tokenUsage = usage)
    }

    override fun chatStream(request: ChatRequest): Flow<LlmStreamEvent> = flow {
        var failure: Throwable? = null
        emitAll(stream(request).catch { failure = it }.flowOn(Dispatchers.IO))
        failure?.let { throw it }
    }

    private fun stream(request: ChatRequest): Flow<LlmStreamEvent> = flow {
        var started = false
        send(request, def.streamMaxRetries, { emit(it) }, { projected ->
            doChatStream(projected).collect {
                started = true
                emit(it)
            }
        }, { started })
    }

    private fun retryDelayMs(t: Throwable, attempt: Int): Long {
        val exponential = (1000L shl attempt).coerceAtMost(10_000)
        val server = when (t) {
            is RetryableHttpException -> t.retryAfterMs
            is RateLimitException -> t.retryAfterMs
            else -> null
        } ?: return exponential
        return when {
            server < 0 -> exponential
            else -> server.coerceAtMost(60_001)
        }
    }

    private fun doChatStream(request: ChatRequest): Flow<LlmStreamEvent> = flow {
        val body = VideoAttachments.requestBody(request.copy(stream = true), def) { adapter.encodeRequest(it, def) }
        val conn = openConnection(body, stream = true)
        val code = conn.responseCode
        tracker?.updateRateLimit(TokenUsageTracker.parseRateLimit(conn))

        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
            val retryAfterMs = conn.getHeaderField("retry-after-ms")
            val retryAfter = conn.getHeaderField("retry-after")
            conn.disconnect()
            throw if (retryAfterMs != null) {
                httpErrorFor(code, err.take(500), retryAfterMs, headerNameMs = true)
            } else {
                httpErrorFor(code, err.take(500), retryAfter)
            }
        }

        try {
            conn.inputStream.bufferedReader().use { reader ->
                var snapshot = JsonObject(emptyMap())
                val message = adapter.parseStream(
                    lines = reader.lineSequence(),
                    onContent = { delta -> emit(LlmStreamEvent.Content(delta)) },
                    onReasoning = { delta -> emit(LlmStreamEvent.Reasoning(delta)) },
                    onToolCall = { index, id, name, argDelta ->
                        emit(LlmStreamEvent.ToolCallDelta(index, id, name, argDelta))
                    },
                    onUsage = { usage -> snapshot = JsonObject(snapshot + usage) },
                )
                if (snapshot.isNotEmpty()) {
                    val parsed = TokenUsageTracker.parseUsage(snapshot)
                    tracker?.recordTurn(parsed)
                    emit(LlmStreamEvent.UsageUpdate(parsed))
                }
                emit(LlmStreamEvent.Completed(message))
            }
        } finally {
            conn.disconnect()
        }
    }

    /** POST [body] and return the response text (non-streaming). */
    private fun doPost(body: VideoRequestBody, stream: Boolean): String {
        val conn = openConnection(body, stream)
        val code = conn.responseCode
        tracker?.updateRateLimit(TokenUsageTracker.parseRateLimit(conn))
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
        val retryAfterMsHeader = if (code in 200..299) null else conn.getHeaderField("retry-after-ms")
        val retryAfterHeader = if (code in 200..299) null else conn.getHeaderField("retry-after")
        conn.disconnect()
        if (code !in 200..299) {
            throw if (retryAfterMsHeader != null) {
                httpErrorFor(code, text.take(500), retryAfterMsHeader, headerNameMs = true)
            } else {
                httpErrorFor(code, text.take(500), retryAfterHeader)
            }
        }
        return text
    }

    /** Build and open the HTTP connection with all protocol/provider headers. */
    private fun openConnection(body: VideoRequestBody, stream: Boolean): HttpURLConnection {
        val url = URL(adapter.endpointUrl(def.baseUrl))
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = def.streamIdleTimeoutMs.coerceAtLeast(30_000).toInt()
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (stream) setRequestProperty("Accept", "text/event-stream")
            // Auth (protocol-specific header name)
            adapter.authHeader(def.apiKey)?.let { (k, v) -> setRequestProperty(k, v) }
            // Protocol-fixed headers (e.g. anthropic-version)
            adapter.extraHeaders().forEach { (k, v) -> setRequestProperty(k, v) }
            // Codex-style tracing headers
            setRequestProperty("x-client-request-id", UUID.randomUUID().toString())
            setRequestProperty("x-codex-installation-id", installationId)
            // Provider-specific custom headers
            def.httpHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            body.streamingLength?.let { setFixedLengthStreamingMode(it) }
            try {
                outputStream.use(body::writeTo)
            } catch (failure: Exception) {
                disconnect()
                throw failure
            }
        }
    }

    private fun httpErrorFor(code: Int, body: String, retryAfterHeader: String?, headerNameMs: Boolean = false): Throwable {
        val retryAfterMs = parseRetryAfterMs(retryAfterHeader, headerNameMs)
        return when {
            code == 429 -> {
                val e = RateLimitException(body)
                if (retryAfterMs != null) e.retryAfterMs = retryAfterMs
                e
            }
            isRetryableStatus(code) -> RetryableHttpException(code, body, retryAfterMs)
            else -> HttpStatusException(code, body)
        }
    }

    companion object {
        /**
         * AI-SDK retryable statuses: 408 request timeout, 409 conflict,
         * 429 rate limited, and all 5xx server errors. Other 4xx are
         * deterministic request errors — retrying them wastes quota.
         */
        fun isRetryableStatus(code: Int): Boolean =
            code == 408 || code == 409 || code == 429 || code in 500..599

        /** Parse a retry hint into milliseconds. [headerNameMs] distinguishes
         *  `retry-after-ms` (already ms) from `retry-after` (seconds or HTTP-date). */
        fun parseRetryAfterMs(rawHeader: String?, headerNameMs: Boolean = false): Long? {
            val raw = rawHeader?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
            val numeric = raw.toDoubleOrNull()
            if (numeric != null && numeric.isFinite()) {
                return when {
                    headerNameMs -> numeric.toLong()
                    numeric > 10_000 -> numeric.toLong()
                    else -> (numeric * 1000).toLong()
                }
            }
            val at = runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull() ?: return null
            return (at - System.currentTimeMillis()).coerceAtLeast(0)
        }
    }
}

/**
 * Transport error whose HTTP class suggests retrying (408/409/429/5xx), carrying
 * the server's retry-after hint when present.
 */
class RetryableHttpException(
    val statusCode: Int,
    message: String,
    val retryAfterMs: Long? = null,
) : RuntimeException("HTTP $statusCode: $message")

/** Thrown when the API returns 429 Too Many Requests. */
class RateLimitException(message: String) : RuntimeException(message) {
    /** Server-provided retry hint parsed from `retry-after(-ms)`, if any. */
    var retryAfterMs: Long? = null
}

/**
 * A non-retryable HTTP status (any 4xx/5xx outside the retryable set).
 *
 * Carries the status code as a field rather than only inside the message so
 * callers can classify the failure — see [classifyConnectionFailure].
 */
class HttpStatusException(
    val statusCode: Int,
    message: String,
) : RuntimeException("HTTP $statusCode: $message")
