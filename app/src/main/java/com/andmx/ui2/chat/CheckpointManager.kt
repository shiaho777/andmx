package com.andmx.ui2.chat

import com.andmx.agent.attempt
import com.andmx.workspace.WorkspaceAccess
import kotlinx.serialization.json.jsonPrimitive

internal class CheckpointManager(
    private val sessionControl: SessionControl,
    private val workspace: WorkspaceCoordinator,
    private val access: WorkspaceAccess,
    private val persistence: ConversationPersistence,
) {
    suspend fun rewind(id: Long, path: String?, prompt: Long): ChatController.RewindResult = workspace.runInTaskWorkspace(id) {
        check(!sessionControl.isTurnRunning(id)) { "任务正在运行，无法还原文件" }
        val (count, unsafe) = com.andmx.workspace.ChangeTracker.rewind(id, com.andmx.workspace.TrackedFiles(access), path, prompt)
        ChatController.RewindResult(count, unsafe.size, unsafe)
    }

    suspend fun noteConversationRewind(conversationId: Long, userText: String) {
        val events = persistence.sessionEventStore.read(conversationId)
        val checkpoint = events.lastOrNull { event ->
            event.type == com.andmx.data.session.SessionEventType.USER_MESSAGE &&
                event.payload["text"]?.let { attempt { it.jsonPrimitive.content }.getOrNull() } == userText
        }?.sequenceNumber ?: return
        val trace = persistence.sessionTraces.computeIfAbsent(conversationId) {
            java.util.UUID.randomUUID().toString()
        }
        persistence.sessionEventStore.rewind(conversationId, trace, checkpoint)
    }
}
