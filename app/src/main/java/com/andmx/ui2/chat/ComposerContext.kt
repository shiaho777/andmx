package com.andmx.ui2.chat

import com.andmx.agent.plugins.SkillInstaller
import com.andmx.ui2.settings.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class ComposerContext(
    private val _skills: StateFlow<List<SkillInstaller.InstalledSkill>>,
) {
    /** 输入区上下文 chips（@ / # 等）。 */
    private val referenceDrafts = mutableMapOf<Long, List<ContextChip>>()
    private val attachmentDrafts = mutableMapOf<Long, androidx.compose.runtime.MutableState<List<Attachment>>>()
    internal fun attachmentDraft(id: Long) = attachmentDrafts.getOrPut(id) {
        androidx.compose.runtime.mutableStateOf(emptyList())
    }

    private val _contextChips = MutableStateFlow<List<ContextChip>>(emptyList())
    val contextChips: StateFlow<List<ContextChip>> = _contextChips.asStateFlow()
    fun buildMessageWithContext(text: String, attachments: List<Attachment> = emptyList()): String {
        val chips = _contextChips.value
        if (chips.isEmpty() && attachments.isEmpty()) return text
        val mentions = buildString {
            chips.forEach { chip ->
                when (chip.kind) {
                    ContextChipKind.SKILL -> {
                        val name = chip.label.removePrefix("$").ifBlank {
                            chip.payload.substringAfterLast('/').ifBlank { chip.id.removePrefix("skill:") }
                        }
                        val path = chip.payload
                        if (path.isNotBlank() && path != name && path.contains('/')) {
                            append("[$" + name + "](" + path + ") ")
                        } else {
                            append("$" + name + " ")
                        }
                    }
                    ContextChipKind.COMMAND -> {
                        val cmd = chip.payload.ifBlank { "/${chip.label}" }
                        append(if (cmd.startsWith("/")) "$cmd " else "/$cmd ")
                    }
                    ContextChipKind.FILE -> append("@${chip.payload} ")
                    ContextChipKind.CONVERSATION -> append("${chip.label} ")
                    ContextChipKind.ATTACHMENT -> append("${chip.label} ")
                    ContextChipKind.MESSAGE -> append("<quote id=\"${chip.id}\">${chip.payload}</quote> ")
                    ContextChipKind.PASTE -> append("<paste>${chip.payload}</paste> ")
                    ContextChipKind.AGENT -> append("@agent:${chip.payload} ")
                }
            }
        }.trim()
        val extra = buildString {
            val files = chips.filter { it.kind == ContextChipKind.FILE }
            val convs = chips.filter { it.kind == ContextChipKind.CONVERSATION }
            val selMsgs = chips.filter { it.kind == ContextChipKind.MESSAGE }
            val pastes = chips.filter { it.kind == ContextChipKind.PASTE }
            val agents = chips.filter { it.kind == ContextChipKind.AGENT }
            if (files.isNotEmpty() || convs.isNotEmpty() || selMsgs.isNotEmpty() ||
                pastes.isNotEmpty() || agents.isNotEmpty() || attachments.isNotEmpty()
            ) {
                val body = buildString {
                    appendLine("[上下文]")
                    files.forEach { appendLine("- 文件: ${it.payload}") }
                    convs.forEach { appendLine("- 关联会话: ${it.label} (id=${it.payload})") }
                    selMsgs.forEach { appendLine("- 对话引用: ${it.label}") }
                    pastes.forEach { appendLine("- ${it.label}") }
                    agents.forEach { appendLine("- 子代理: ${it.payload}") }
                    attachments.forEach { appendLine("- 附件: ${it.name}") }
                }.trimEnd()
                appendLine()
                appendLine(
                    com.andmx.agent.SystemReminder.wrap(
                        com.andmx.agent.SystemReminder.Source.PROMPT_ATTACHMENT,
                        body,
                    ).trimEnd(),
                )
            }
        }
        return buildString {
            if (mentions.isNotEmpty()) append(mentions)
            if (text.isNotBlank()) {
                if (mentions.isNotEmpty()) append(' ')
                append(text)
            }
            append(extra)
        }.trim()
    }

    // ── 上下文 chips ───────────────────────────────────────────────────────

    fun addContextChip(chip: ContextChip) {
        if (_contextChips.value.any { it.id == chip.id }) return
        _contextChips.value = _contextChips.value + chip
    }

    fun removeContextChip(id: String) {
        _contextChips.value = _contextChips.value.filterNot { it.id == id }
    }

    fun addFileContext(path: String) {
        val label = path.substringAfterLast('/').ifBlank { path }
        addContextChip(
            ContextChip(
                id = "file:$path",
                kind = ContextChipKind.FILE,
                label = "@$label",
                payload = path,
            ),
        )
    }

    /**
     * 对话引用：把一条消息引用到输入框。
     * 超限返回拒绝原因（单条 8k / 最多 8 条 / 总计 16k），由 UI 提示。
     */
    fun addMessageSelection(messageId: Long, role: String, content: String): String? {
        val id = "msg:$messageId"
        val result = MessageSelections.validate(_contextChips.value, content, id)
        if (result is MessageSelections.AddResult.Rejected) return result.reason
        val typeLabel = if (role == "user") tr("用户消息") else tr("助手消息")
        addContextChip(
            ContextChip(
                id = id,
                kind = ContextChipKind.MESSAGE,
                label = "$typeLabel #${messageId}",
                payload = content,
            ),
        )
        return null
    }

    /** @ 提及子代理：消息内联 @agent:<name>。 */
    fun addAgentContext(name: String) {
        val bare = name.trim().removePrefix("@")
        if (bare.isBlank()) return
        addContextChip(
            ContextChip(
                id = "agent:$bare",
                kind = ContextChipKind.AGENT,
                label = bare,
                payload = bare,
            ),
        )
    }

    /** 长文本粘贴转附件 chip。 */
    fun addPastedText(content: String) {
        if (content.isBlank()) return
        addContextChip(
            ContextChip(
                id = "paste:${java.util.UUID.randomUUID()}",
                kind = ContextChipKind.PASTE,
                label = "粘贴文本 ${content.length} 字符",
                payload = content,
            ),
        )
    }

    fun addConversationContext(pick: ConversationPick) {
        addContextChip(
            ContextChip(
                id = "conv:${pick.id}",
                kind = ContextChipKind.CONVERSATION,
                label = "#${pick.title}",
                payload = pick.id.toString(),
            ),
        )
    }

    fun addSkillContext(skill: SkillInstaller.InstalledSkill) {
        addSkillByName(skill.name, skill.path)
    }

    fun addSkillByName(name: String, path: String) {
        val bare = name.trim().removePrefix("$").removePrefix("/")
        if (bare.isBlank()) return
        addContextChip(
            ContextChip(
                id = "skill:$bare",
                kind = ContextChipKind.SKILL,
                label = bare,
                payload = path.ifBlank { bare },
            ),
        )
    }

    fun addCommandByName(name: String, payload: String = "") {
        val raw = name.trim().let { if (it.startsWith("/")) it else "/$it" }
        val bare = raw.removePrefix("/")
        if (bare.isBlank()) return
        val skill = _skills.value.firstOrNull { it.name.equals(bare, ignoreCase = true) }
        if (skill != null) {
            addSkillByName(skill.name, skill.path)
            return
        }
        addContextChip(
            ContextChip(
                id = "cmd:$bare",
                kind = ContextChipKind.COMMAND,
                label = bare,
                payload = payload.ifBlank { raw },
            ),
        )
    }

    fun switchDraft(oldId: Long, id: Long) {
        if (_contextChips.value.isNotEmpty()) referenceDrafts[oldId] = _contextChips.value
        _contextChips.value = referenceDrafts.remove(id).orEmpty()
        if (attachmentDrafts[oldId]?.value.isNullOrEmpty()) attachmentDrafts.remove(oldId)
    }

    fun clear() { _contextChips.value = emptyList() }
}
