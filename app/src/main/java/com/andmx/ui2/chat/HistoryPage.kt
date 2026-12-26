package com.andmx.ui2.chat

import com.andmx.agent.attempt
import com.andmx.data.HistoryRow
import com.andmx.ui2.settings.tr

internal data class HistoryPage(
    val messages: List<ChatMessage>,
    val tools: List<ToolCall>,
    val agents: List<SubAgentItem>,
    val reasonings: List<ReasoningItem>,
)

internal fun historyPage(history: List<HistoryRow>): HistoryPage {
    val msgs = mutableListOf<ChatMessage>()
    val tools = mutableListOf<ToolCall>()
    val subItems = mutableListOf<SubAgentItem>()
    val reasonings = mutableListOf<ReasoningItem>()
    for (msg in history.asReversed()) {
        when (msg.role) {
            "user" -> msgs += ChatMessage(
                id = msg.id,
                role = "user",
                content = msg.content,
                sortKey = msg.createdAt,
                createdAt = msg.createdAt,
                imageUrls = decodeImageUrls(msg.imageUrlsJson).orEmpty(),
            )
            "assistant" -> msgs += ChatMessage(
                id = msg.id,
                role = "assistant",
                content = msg.content,
                sortKey = msg.createdAt,
                isProcess = false,
                createdAt = msg.createdAt,
                completedAt = msg.createdAt,
                feedback = msg.feedback,
            )
            "tool" -> {
                tools += ToolCall(
                    id = "hist-${msg.id}",
                    name = msg.toolName ?: "tool",
                    args = com.andmx.agent.DeviceInputPrivacy.preview(msg.toolName, msg.toolArgs),
                    output = if (msg.toolName == "computer" && msg.content.startsWith("已输入文本:")) tr("已输入文本") else msg.content,
                    deferredOutputId = msg.id.takeIf { msg.deferred && msg.toolName != "computer" },
                    isRunning = false,
                    isError = msg.toolError,
                    sortKey = msg.createdAt,
                    imageUrls = decodeImageUrls(msg.imageUrlsJson),
                )
                if (msg.toolName in setOf("spawn_agent", "multi_agent", "Agent", "Task", "TaskOutput", "TaskStop")) {
                    val task = attempt {
                        val el = kotlinx.serialization.json.Json.parseToJsonElement(msg.toolArgs)
                        (el as? kotlinx.serialization.json.JsonObject)
                            ?.get("task")
                            ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                    }.getOrNull().orEmpty().ifBlank { msg.toolName ?: tr("子代理") }
                    subItems += SubAgentItem(
                        id = "hist-sub-${msg.id}",
                        task = task,
                        state = if (msg.toolError) "FAILED" else "COMPLETED",
                        result = msg.content,
                        sortKey = msg.createdAt,
                    )
                }
            }
            "reasoning" -> reasonings += ReasoningItem(
                id = "hist-think-${msg.id}",
                content = msg.content,
                isStreaming = false,
                sortKey = msg.createdAt,
            )
            "compact" -> msgs += ChatMessage(
                id = msg.id,
                role = "compact",
                content = msg.content,
                sortKey = msg.createdAt,
                createdAt = msg.createdAt,
                completedAt = msg.createdAt,
            )
        }
    }
    return HistoryPage(msgs, tools, subItems, reasonings)
}

private fun decodeImageUrls(json: String): List<String>? {
    if (json.isBlank()) return null
    return attempt {
        (kotlinx.serialization.json.Json.parseToJsonElement(json)
            as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            ?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
