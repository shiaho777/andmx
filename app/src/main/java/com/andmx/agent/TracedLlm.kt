package com.andmx.agent

import com.andmx.llm.ApiMessage
import com.andmx.llm.ChatRequest
import com.andmx.llm.LlmApi
import com.andmx.llm.LlmClient
import com.andmx.llm.LlmStreamEvent
import com.andmx.llm.TokenUsage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * LlmApi 装饰器：把每次 LLM 调用记录进 [ModelCallTrace]，
 * 来源由构造时的 [source] 标注（主会话/压缩/子智能体）。
 * 用量来自流内 [LlmStreamEvent.UsageUpdate]（chat 无流式 usage 时记 0）。
 */
class TracedLlm(
    delegate: LlmApi,
    private val source: ModelCallTrace.Source,
) : LlmApi {

    private val delegate: LlmApi = if (delegate is TracedLlm) delegate.delegate else delegate

    override val managesRetries get() = delegate.managesRetries

    override suspend fun chat(request: ChatRequest): Result<ApiMessage> {
        val startedAt = System.currentTimeMillis()
        var attempts = 1
        var omitted = 0
        val result = if (delegate is LlmClient) delegate.measuredChat(request) {
            when (it) {
                is LlmStreamEvent.Retry -> attempts++
                is LlmStreamEvent.MediaOmitted -> omitted = it.count
                else -> Unit
            }
        } else delegate.chat(request)
        val message = result.getOrNull()
        val usage = message?.tokenUsage ?: TokenUsage()
        ModelCallTrace.record(
            source, request.model, usage.inputTokens, usage.cachedInputTokens, usage.outputTokens,
            message?.let(::finishOf) ?: ModelCallTrace.Finish.ERROR, inputPreview(request),
            message?.let(::outputPreview) ?: result.exceptionOrNull()?.javaClass?.simpleName.orEmpty(),
            System.currentTimeMillis() - startedAt, attempts = attempts, omitted = omitted,
        )
        return result
    }

    override fun chatStream(request: ChatRequest): Flow<LlmStreamEvent> = flow {
        val startedAt = System.currentTimeMillis()
        var usage = TokenUsage()
        var finalMessage: ApiMessage? = null
        var attempts = 1
        var omitted = 0
        var first = 0L
        try {
            delegate.chatStream(request).collect { ev ->
                when (ev) {
                    is LlmStreamEvent.Retry -> attempts++
                    is LlmStreamEvent.MediaOmitted -> omitted = ev.count
                    is LlmStreamEvent.UsageUpdate -> usage = ev.usage
                    is LlmStreamEvent.Completed -> finalMessage = ev.message
                    else -> if (first == 0L) first = System.currentTimeMillis() - startedAt
                }
                emit(ev)
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            ModelCallTrace.record(
                source, request.model, usage.inputTokens, usage.cachedInputTokens, usage.outputTokens,
                ModelCallTrace.Finish.ERROR, inputPreview(request), failure.javaClass.simpleName,
                System.currentTimeMillis() - startedAt, attempts = attempts, omitted = omitted, firstMs = first,
            )
            throw failure
        }
        finalMessage?.let { msg ->
            ModelCallTrace.record(
                source, request.model, usage.inputTokens, usage.cachedInputTokens, usage.outputTokens,
                finishOf(msg), inputPreview(request), outputPreview(msg), System.currentTimeMillis() - startedAt,
                attempts = attempts, omitted = omitted, firstMs = first,
            )
        }
    }

    private fun finishOf(msg: ApiMessage): ModelCallTrace.Finish = when {
        msg.finishReason == "length" -> ModelCallTrace.Finish.LENGTH
        msg.finishReason == "content_filter" -> ModelCallTrace.Finish.CONTENT_FILTER
        msg.toolCalls.isNullOrEmpty() -> ModelCallTrace.Finish.STOP
        else -> ModelCallTrace.Finish.TOOL_CALLS
    }

    private fun inputPreview(request: ChatRequest): String {
        if (source == ModelCallTrace.Source.SIDE) return ""
        val last = request.messages.lastOrNull { it.role != "system" }
        val body = last?.content ?: last?.toolCalls?.joinToString("\n") { call ->
            "${call.function.name} ${DeviceInputPrivacy.record(call).function.arguments}"
        } ?: ""
        return "[${request.messages.size} 条消息]\n$body"
    }

    private fun outputPreview(msg: ApiMessage): String =
        if (source == ModelCallTrace.Source.SIDE) "" else msg.content ?: msg.toolCalls?.joinToString("\n") { call ->
            "${call.function.name} ${DeviceInputPrivacy.record(call).function.arguments}"
        } ?: ""
}
