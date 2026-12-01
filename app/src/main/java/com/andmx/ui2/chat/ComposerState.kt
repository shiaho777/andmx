package com.andmx.ui2.chat

import com.andmx.llm.provider.ModelDefinition
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.provider.ReasoningConfig
import com.andmx.ui2.settings.tr

enum class ExecMode(
    val id: String,
    val collaboration: com.andmx.agent.permission.CollaborationMode,
    private val labelText: String,
    private val descriptionText: String,
) {
    BUILD(
        id = "build",
        collaboration = com.andmx.agent.permission.CollaborationMode.BUILD,
        labelText = "变更前确认",
        descriptionText = "改文件或执行命令前先确认",
    ),
    EDIT(
        id = "edit",
        collaboration = com.andmx.agent.permission.CollaborationMode.EDIT,
        labelText = "编辑",
        descriptionText = "工作区文件编辑直接应用，其它副作用仍要确认",
    ),
    PLAN(
        id = "plan",
        collaboration = com.andmx.agent.permission.CollaborationMode.PLAN,
        labelText = "计划模式",
        descriptionText = "先制定计划，确认后开始编辑",
    ),
    YOLO(
        id = "yolo",
        collaboration = com.andmx.agent.permission.CollaborationMode.YOLO,
        labelText = "完全访问",
        descriptionText = "减少操作确认次数",
    ),
    GUARDED(
        id = "guarded",
        collaboration = com.andmx.agent.permission.CollaborationMode.GUARDED,
        labelText = "自主模式",
        descriptionText = "遇到有风险的操作时询问",
    ),
    AUTO(
        id = "auto",
        collaboration = com.andmx.agent.permission.CollaborationMode.AUTO,
        labelText = "自动",
        descriptionText = "低/中风险直接执行，高风险与破坏性操作仍要确认",
    );

    val label: String get() = tr(labelText)
    val description: String get() = tr(descriptionText)

    fun nextPermission(): ExecMode = permissionOptions[(permissionOptions.indexOf(this) + 1) % permissionOptions.size]

    companion object {
        val permissionOptions = listOf(BUILD, GUARDED, YOLO)

        fun from(stored: String): ExecMode {
            val mode = com.andmx.agent.permission.CollaborationMode.fromWire(stored)
            return when (mode) {
                com.andmx.agent.permission.CollaborationMode.EDIT -> BUILD
                com.andmx.agent.permission.CollaborationMode.AUTO -> GUARDED
                else -> entries.first { it.collaboration == mode }
            }
        }
    }
}

internal data class ActiveExecutionMode(
    val conversationId: Long,
    val permission: ExecMode,
    val planEnabled: Boolean,
)

fun requiresYoloConfirmation(current: ExecMode, target: ExecMode): Boolean =
    target == ExecMode.YOLO && current != ExecMode.YOLO

/** 输入框上方的上下文 chip（@ 文件 / # 会话 等）。 */
data class ContextChip(
    val id: String,
    val kind: ContextChipKind,
    val label: String,
    val payload: String,
)

enum class ContextChipKind {
    FILE,       // @path
    CONVERSATION, // #id
    COMMAND,    // /cmd
    SKILL,      // $skill
    ATTACHMENT, // 附件
    MESSAGE,    // 对话引用（ZCode chat.selections 对齐）
    PASTE,      // 长文本粘贴转附件（ZCode paste-as-attachment 对齐）
    AGENT,      // @ 提及的子代理（ZCode @agents 对齐）
}

/** 粘贴转附件阈值：单次插入超过该字符数的长文本收进 chip 而非塞进输入框。 */
const val PASTE_AS_CHIP_MIN_CHARS = 800

/**
 * 提取一次输入变化中插入的片段（最长公共前后缀）。返回 null 表示非插入或太短。
 * ZCode 对齐：粘贴大段文本转附件 chip，保持输入框可读。
 */
data class PastedSegment(val text: String, val start: Int, val endExclusive: Int)

fun extractPastedSegment(old: String, new: String, minChars: Int = PASTE_AS_CHIP_MIN_CHARS): PastedSegment? {
    if (new.length - old.length < minChars) return null
    var pre = 0
    while (pre < old.length && pre < new.length && old[pre] == new[pre]) pre++
    var suf = 0
    while (suf < old.length - pre && old[old.length - 1 - suf] == new[new.length - 1 - suf]) suf++
    val seg = new.substring(pre, new.length - suf)
    return if (seg.length >= minChars) PastedSegment(seg, pre, new.length - suf) else null
}

/**
 * 对话引用上限（ZCode chat.selections.limit 对齐）：
 * 单条 ≤ 8,000 字符、最多 8 条、总计 ≤ 16,000 字符。
 */
object MessageSelections {
    const val MAX_SINGLE_CHARS = 8_000
    const val MAX_COUNT = 8
    const val MAX_TOTAL_CHARS = 16_000

    sealed class AddResult {
        data object Ok : AddResult()
        data class Rejected(val reason: String) : AddResult()
    }

    /** 校验能否把一条消息引用加入 [current]；重复 id 视为已存在直接放行。 */
    fun validate(current: List<ContextChip>, content: String, id: String): AddResult = when {
        current.any { it.id == id } -> AddResult.Ok
        current.count { it.kind == ContextChipKind.MESSAGE } >= MAX_COUNT ->
            AddResult.Rejected("最多可添加 $MAX_COUNT 条对话引用。")
        content.length > MAX_SINGLE_CHARS -> AddResult.Rejected(tr("单条引用最多 8,000 个字符。"))
        current.filter { it.kind == ContextChipKind.MESSAGE }.sumOf { it.payload.length } + content.length >
            MAX_TOTAL_CHARS -> AddResult.Rejected(tr("对话引用总计最多 16,000 个字符。"))
        else -> AddResult.Ok
    }
}

/**
 * 思考级别选项。展示层对标 ZCode Thought Level；
 * [wireValue] 写入 [com.andmx.settings.ProviderSettings.reasoningEffort]。
 */
data class ThoughtOption(
    val wireValue: String,
    val label: String,
)

private val THOUGHT_OFF = setOf("off", "disabled", "none")

fun isThoughtOff(value: String): Boolean = value.trim().lowercase() in THOUGHT_OFF

fun thoughtOptionsFor(reasoning: ReasoningConfig?): List<ThoughtOption> =
    reasoning?.selectableLevels.orEmpty().map { ThoughtOption(it, effortLabel(it)) }

internal fun effortLabel(level: String): String = when (level.lowercase()) {
    "", "off", "disabled", "none" -> tr("关闭")
    "enabled", "on" -> tr("开启")
    "minimal", "min" -> tr("最低")
    "low" -> tr("低")
    "medium", "med" -> tr("中")
    "high" -> tr("高")
    "xhigh", "extra_high" -> tr("超高")
    "max" -> tr("最高")
    else -> level.replaceFirstChar { it.uppercase() }
}

fun thoughtLabel(effort: String, options: List<ThoughtOption>): String =
    options.firstOrNull { it.wireValue.equals(effort, ignoreCase = true) }?.label ?: effortLabel(effort)

/** 模型选择器行。 */
data class ModelPick(
    val providerId: String,
    val providerName: String,
    val modelId: String,
    val displayName: String,
)

fun flattenModels(providers: List<ProviderDefinition>): List<ModelPick> =
    providers.filter { it.enabled }.flatMap { p ->
        p.models.keys.map { mid ->
            val def = p.models[mid]
            ModelPick(
                providerId = p.id,
                providerName = p.name,
                modelId = mid,
                displayName = def?.displayName?.takeIf { it.isNotBlank() } ?: mid,
            )
        }
    }

fun resolveModelMeta(
    providers: List<ProviderDefinition>,
    providerId: String,
    modelId: String,
): ModelDefinition? =
    providers.firstOrNull { it.id == providerId }?.models?.get(modelId)
        ?: providers.firstOrNull { it.models.containsKey(modelId) }?.models?.get(modelId)
