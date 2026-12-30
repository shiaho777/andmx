package com.andmx.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A conversation, scoped to a project working directory (guest absolute path,
 * e.g. /root/my-app). Mirrors Codex's project → conversation hierarchy where
 * a project is the user-chosen cwd (typically a git repo root).
 */
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val project: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val goalText: String = "",
    val goalPhase: String = "",
    val goalStartedAt: Long = 0L,
    val goalUpdatedAt: Long = 0L,
    val goalNote: String = "",
    val goalTokenBudget: Int = 0,
    val goalTokensUsed: Int = 0,
    val workPaneTab: String = "TERMINAL",
    val workPaneVisible: Boolean = true,
    val terminalDockVisible: Boolean = false,
    val terminalDockTall: Boolean = false,
    val selectedFilePath: String = "",
    val selectedDiffPath: String = "",
    val browserUrl: String = "",
    val fileCurrentGuestPath: String = "/",
    val fileViewingGuestPath: String = "",

    // ── v7: Rollout + thread metadata (mirrors Codex threads table) ──
    /** Path to the rollout JSONL file for full session replay. */
    val rolloutPath: String = "",
    /** Sandbox policy at session creation: "read-only" | "workspace-write" | "danger-full-access". */
    val sandboxPolicy: String = "",
    /** Model used for this conversation. */
    val model: String = "",
    /** Reasoning effort setting. */
    val reasoningEffort: String = "",
    /** Memory mode: "enabled" | "disabled". */
    val memoryMode: String = "enabled",
    /** First user message (for preview without joining messages table). */
    val firstUserMessage: String = "",
    /** Whether the conversation is archived. */
    val archived: Boolean = false,
    /** Session ID from the rollout writer. */
    val sessionId: String = "",
    /** Whether the conversation is pinned to the top of the sidebar. */
    val pinned: Boolean = false,
    /** Custom task group id (empty = no custom group, grouped by project instead). */
    val groupId: String = "",
    /** 未发出的排队输入（JSON 字符串数组），进程重启后供 PendingCommandRecoveryBanner 恢复。 */
    val pendingQueueJson: String = "",
    /** 会话级审批授权（JSON 数组），进程重启后恢复到 PermissionService。 */
    val permissionGrantsJson: String = "",
    /** 用户尚未打开这次更新时非空。归档要求它为空。 */
    val unreadAt: Long? = null,
    /** idle | running | completed | failed。归档只收 completed。 */
    val taskStatus: String = "idle",
    val worktreePath: String = "",
    val dispatchJson: String = "",
    val pendingTools: String = "",
    val taskNotes: String = "",
)

@Entity(tableName = "task_groups")
data class TaskGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** Color key: gray/red/orange/yellow/green/blue/purple */
    val color: String = "blue",
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId"), Index("requestId", unique = true), Index("versionKey")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    /** "user" | "assistant" | "tool" | "approval" */
    val role: String,
    val content: String,
    /** for tool messages: the tool name; null otherwise */
    val toolName: String? = null,
    /** Original JSON arguments for tool messages, used to restore source/file links. */
    val toolArgs: String = "",
    /** Whether a persisted tool message represents a failed tool call. */
    val toolError: Boolean = false,
    /** Snapshot for approval messages: ToolRisk enum name at the time of the prompt. */
    val approvalRisk: String = "",
    /** Snapshot for approval messages: user-facing approval mode label at the time of the prompt. */
    val approvalModeLabel: String = "",
    /** Snapshot for approval messages: user-facing risk explanation at the time of the prompt. */
    val approvalRiskDescription: String = "",
    val imageUrlsJson: String = "",
    val videosJson: String = "",
    val requestId: String? = null,
    val versionKey: String? = null,
    /** 上游 assistant-feedback：0 无, 1 赞, -1 踩。 */
    val feedback: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

// ── v7: Thread goals (mirrors Codex thread_goals table) ──

@Entity(
    tableName = "thread_goals",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId")],
)
data class ThreadGoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val goalId: String,
    val objective: String,
    /** active | paused | blocked | usage_limited | budget_limited | complete */
    val status: String = "active",
    val tokenBudget: Int? = null,
    val tokensUsed: Int = 0,
    val timeUsedSeconds: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

// ── v7: Thread spawn edges (sub-agent relationship graph) ──

@Entity(
    tableName = "thread_spawn_edges",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["parentConversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["childConversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("parentConversationId"), Index("childConversationId")],
)
data class ThreadSpawnEdgeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val parentConversationId: Long,
    val childConversationId: Long,
    /** pending | running | completed | failed */
    val status: String = "pending",
    val createdAtMs: Long = System.currentTimeMillis(),
)

// ── v7: Logs table (mirrors Codex logs table with FTS) ──

@Entity(
    tableName = "logs",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId"), Index("ts")],
)
data class LogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val ts: Long,
    val tsNanos: Int = 0,
    val processUuid: String? = null,
    val estimatedBytes: Int = 0,
    val content: String,
    /** "info" | "warn" | "error" | "debug" | "trace" */
    val level: String = "info",
)

// ── v14: Scheduled automations ──

@Entity(
    tableName = "cron_automations",
    indices = [Index("conversationId"), Index("nextRunAt")],
)
data class CronAutomationEntity(
    @PrimaryKey val id: String,
    /** Bound conversation — the scheduled prompt runs as a turn in it. */
    val conversationId: Long,
    val title: String,
    val prompt: String,
    /** 5-field carrier cron (display + calendar slots when no interval rule). */
    val cronExpr: String,
    /** IntervalUnit name + interval for "every N units" rules; empty = plain cron. */
    val intervalUnit: String = "",
    val interval: Int = 0,
    val anchorAt: Long = 0L,
    val enabled: Boolean = true,
    val recurring: Boolean = true,
    val maxRuns: Int = 0,
    val runCount: Int = 0,
    val nextRunAt: Long = 0L,
    val lastRunAt: Long = 0L,
    /** active | completed | failed */
    val lifecycleStatus: String = "active",
    val model: String = "",
    val kind: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "workflow_definitions")
data class WorkflowDefinitionEntity(
    @PrimaryKey val id: String,
    val version: String,
    val kind: String,
    val title: String,
    val description: String = "",
    val enabled: Boolean = true,
    val source: String = "user",
    val definitionJson: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "workflow_runs",
    indices = [Index("conversationId"), Index("status"), Index("updatedAtMs")],
)
data class WorkflowRunEntity(
    @PrimaryKey val runId: String,
    val conversationId: Long,
    val definitionId: String,
    val kind: String,
    val task: String,
    val status: String,
    val cwd: String,
    val snapshotJson: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "workflow_events",
    indices = [Index("runId"), Index(value = ["runId", "seq"], unique = true)],
)
data class WorkflowEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: String,
    val seq: Long,
    val type: String,
    val phase: String = "",
    val nodeId: String = "",
    val message: String = "",
    val payloadJson: String = "",
    val timestamp: String,
)

/** Durable dynamic-workflow journal snapshots (one row per run). */
@Entity(tableName = "workflow_journals")
data class WorkflowJournalEntity(
    @PrimaryKey val runId: String,
    val json: String,
    val updatedAt: Long = System.currentTimeMillis(),
)

/** Durable dynamic-workflow actor conversations (one row per actor session). */
@Entity(tableName = "workflow_actor_messages", indices = [Index("runId")])
data class WorkflowActorMessageEntity(
    @PrimaryKey val sessionId: String,
    val runId: String,
    val messagesJson: String,
    val updatedAt: Long = System.currentTimeMillis(),
)

// ── v8: Model providers (mirrors Codex model_providers) ──

/**
 * A persisted model provider. Multiple rows coexist; the one with
 * [isPrimary] = true is the active provider. Complex fields (httpHeaders,
 * models) are stored as JSON columns.
 */
/**
 * Per-conversation file changes recorded before the agent overwrites a file.
 * The originals are persisted so rewind works after process death and never
 * crosses conversation boundaries.
 */
@Entity(
    tableName = "workspace_changes",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId")],
)
data class WorkspaceChangeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val path: String,
    val oldContent: String?,
    val newContent: String?,
    val timestamp: Long,
    val promptId: Long,
    val peer: String?,
    val pending: Boolean,
)

@Entity(tableName = "automation_runs", indices = [Index("automationId")])
data class AutomationRunEntity(
    @PrimaryKey val id: String,
    val automationId: String,
    val conversationId: Long,
    val scheduledAt: Long,
    val state: String,
    val finishedAt: Long? = null,
)

@Entity(
    tableName = "discovered_tools",
    primaryKeys = ["conversationId", "toolName"],
    indices = [Index("conversationId")],
)
data class DiscoveredToolEntity(
    val conversationId: Long,
    val toolName: String,
    val discoveredAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "background_tasks",
    indices = [Index("conversationId"), Index("status")],
)
data class BackgroundTaskEntity(
    @PrimaryKey val id: String,
    val conversationId: Long,
    val command: String,
    val cwd: String,
    val status: String,
    val outputPath: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val exitCode: Int? = null,
)

@Entity(tableName = "providers", indices = [Index("isPrimary")])
data class ProviderEntity(
    /** Stable id: "openai" for presets, a UUID for user-created providers. */
    @PrimaryKey val id: String,
    val name: String,
    /** ProviderKind.name: OPENAI | OPENAI_RESPONSES | ANTHROPIC */
    val kind: String,
    val baseUrl: String,
    val apiKey: String,
    val apiKeyRequired: Boolean,
    val enabled: Boolean,
    /** "builtin" | "custom" */
    val source: String,
    val requestMaxRetries: Int,
    val streamMaxRetries: Int,
    val streamIdleTimeoutMs: Long,
    /** JSON-serialized Map<String,String>. */
    val httpHeadersJson: String,
    /** JSON-serialized Map<String, ModelDefinition>. */
    val modelsJson: String,
    /** JSON-serialized ClaudeModelMapping, or "" when never configured. */
    val claudeMappingJson: String = "",
    /** Whether this is the currently-selected provider. */
    val isPrimary: Boolean,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "agent_state",
    primaryKeys = ["conversationId", "slot"],
    foreignKeys = [ForeignKey(entity = ConversationEntity::class, parentColumns = ["id"],
        childColumns = ["conversationId"], onDelete = ForeignKey.CASCADE)],
)
data class AgentStateEntity(val conversationId: Long, val slot: String, val payload: String)
