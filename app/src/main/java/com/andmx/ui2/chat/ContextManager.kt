package com.andmx.ui2.chat

import android.content.Context
import android.os.Build
import com.andmx.agent.attempt
import com.andmx.agent.memory.MemorySystem
import com.andmx.agent.plugins.PluginSystem
import com.andmx.agent.runtime.AgentPrompts
import com.andmx.agent.runtime.TodoState
import com.andmx.android.AndroidContextProvider
import com.andmx.exec.files.GuestFs
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.WorkspaceAccess
import com.andmx.workspace.WorkspaceKind
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put

internal class ContextManager(
    private val context: Context,
    private val projectManager: ProjectManager,
    private val access: WorkspaceAccess,
    private val guestFs: GuestFs,
    private val effectiveExecMode: (Long) -> ExecMode,
    private val memorySystem: MemorySystem,
    private val pluginSystem: PluginSystem,
    private val extraToolCount: () -> Int,
) {
    suspend fun buildAgentPromptParts(
        settings: ProviderSettings,
        provider: ProviderDefinition,
    ): Pair<List<String>, String> {
        val gitPath = access.guestCwd()
        val git = attempt {
            com.andmx.workspace.GitBaseline(context).collectWorkspaceGitInfo(gitPath)
        }.getOrNull()
        val host = projectManager.hostPath.value
        val gitStatus = when {
            git == null -> ""
            !git.isRepo -> ""
            host != null && !projectManager.isRemote -> {
                val info = attempt {
                    com.andmx.workspace.GitBaseline(context).collectHostGitInfo(host)
                }.getOrNull()
                when {
                    info == null && git.hasChanges -> "${git.dirtyFileCount} files dirty"
                    info == null -> "clean"
                    info.dirtyFileCount > 0 -> "${info.dirtyFileCount} files dirty"
                    else -> "clean"
                }
            }
            git.hasChanges -> "${git.dirtyFileCount} files dirty"
            else -> "clean"
        }
        val skills = attempt {
            com.andmx.agent.plugins.SkillInstaller(guestFs).listInstalled()
        }.getOrDefault(emptyList())
        val pluginSkills = attempt { pluginSystem.listInvocableSkills() }.getOrDefault(emptyList())
        val skillEntries = buildList {
            skills.forEach { skill ->
                add(
                    AgentPrompts.SkillEntry(
                        name = skill.name,
                        description = skill.description.ifBlank { "Invoke via the Skill tool (slash form /${skill.name})" },
                        path = skill.path,
                    ),
                )
            }
            pluginSkills.forEach { (id, _) ->
                add(
                    AgentPrompts.SkillEntry(
                        name = id,
                        description = "Plugin skill; invoke via the Skill tool",
                        path = "plugin:$id",
                        qualifiedName = "plugin:$id",
                    ),
                )
            }
        }
        val instructionSources = attempt {
            val cwd = access.guestCwd()
            val projectInstructions = ".andmx/AGENTS.md"
            listOf("AGENTS.md", "CLAUDE.md", "CODEX.md", projectInstructions).mapNotNull { name ->
                val doc = attempt { access.readText("$cwd/$name") }.getOrNull()
                if (doc.isNullOrBlank()) {
                    null
                } else {
                    AgentPrompts.InstructionSource(path = "$cwd/$name", content = doc.take(6000))
                }
            }
        }.getOrDefault(emptyList())
        val memory = if (!settings.memoryEnabled) "" else attempt { memorySystem.promptFragment() }.getOrDefault("")
        val extra = buildString {
            appendLine("When a small form would help the user choose options, return an andmx-ui fenced JSON block with a title and fields. Each field has an id, label, and type (text, toggle, or choice). Choice fields also have an options array of strings. The user can review the values in the composer before sending them. Never put credentials in these cards.")
            appendLine("Other andmx-ui cards use title and kind with no fields: checklist with items (1–16 unique strings), chart with items and matching nonnegative numeric values, or table with columns (1–6 strings) and rows (1–24 arrays of strings). No commands, URLs or actions. Limit JSON to 8192 characters.")
            if (extraToolCount() > 0) {
                appendLine("# 扩展工具")
                appendLine("已加载 ${extraToolCount()} 个 MCP/插件工具。名称带服务器前缀时表示来自 MCP。")
            }
        }
        val deviceNote = attempt { AndroidContextProvider(context).environmentNote() }.getOrDefault("")
        val shell = if (access.isRemote) "remote SSH" else "built-in Alpine Linux"
        val shellKind = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), shell in $shell"
        val env = AgentPrompts.SessionEnv(
            cwd = access.guestCwd(),
            isGitRepo = git?.isRepo == true,
            platform = "android",
            shell = "sh",
            osVersion = shellKind,
            modelLabel = provider.name + "/" + settings.model,
            branch = git?.branch.orEmpty(),
            mainBranch = "main",
            gitUser = git?.userName.orEmpty(),
            gitStatus = gitStatus,
            deviceNote = deviceNote,
        )
        val userInstructions = attempt {
            guestFs.readUserInstructions()
        }.getOrNull().orEmpty()
        val replyLanguage = settings.replyLanguage.trim().takeIf { it.isNotEmpty() }
        val languageInstruction = replyLanguage?.let {
            "Use ${kotlinx.serialization.json.JsonPrimitive(it)} as the default language for user-facing replies unless the user asks for a different language."
        }.orEmpty()
        val customInstructions = listOf(settings.customInstructions.trim(), userInstructions.trim(), languageInstruction)
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
        val system = AgentPrompts.assembleBlocks(
            env = env,
            customInstructions = customInstructions,
            persona = settings.persona,
            extra = extra,
            hasSkills = skillEntries.isNotEmpty(),
            memory = memory,
            outputStyleName = settings.outputStyleName,
            outputStylePrompt = settings.outputStylePrompt,
        )
        val metaUser = AgentPrompts.metaUserContext(
            instructionSources = instructionSources,
            skills = skillEntries,
            dateIso = java.time.LocalDate.now().toString(),
        )
        return system to metaUser
    }

    fun todoItemsJson(state: TodoState): String? {
        val items = state.items.value
        if (items.isEmpty()) return null
        return buildJsonArray {
            items.forEach { item ->
                addJsonObject {
                    put("content", item.content)
                    put("status", item.status)
                    put("priority", item.priority)
                }
            }
        }.toString()
    }

    suspend fun buildWorkspaceContext(conversationId: Long): String {
        val kind = projectManager.workspaceKind.value
        val workspaceLine = when (kind) {
            WorkspaceKind.REMOTE -> {
                val spec = projectManager.currentRemoteSpec()
                "当前工作区为远程 SSH：${spec?.workspaceUri ?: projectManager.hostPath.value.orEmpty()}。所有 shell/文件/git 工具都在远端执行。"
            }
            WorkspaceKind.LOCAL -> {
                val host = projectManager.hostPath.value
                if (host.isNullOrBlank()) {
                    "当前尚未选择本地项目；默认工作目录为 /root。"
                } else {
                    "当前工作区为本地项目：$host（沙箱内映射为 ${projectManager.guestMountPath}）。"
                }
            }
        }
        val agents = attempt { access.loadAgentsMdFragment() }.getOrDefault("")
        return buildString {
            appendLine("# 当前工作区")
            appendLine(workspaceLine)
            appendLine("工作目录：${access.guestCwd()}")
            appendLine("执行模式：${effectiveExecMode(conversationId).label}")
            appendLine("优先工具：Read / Write / Edit / Bash / Grep / Glob / WebFetch / WebSearch / TodoWrite / Agent / Task / TaskOutput / TaskStop / Skill / AskUserQuestion / EnterPlanMode / ExitPlanMode。")
            appendLine("复杂可并行子任务用 Agent 或 Task；后台任务用 TaskOutput 读结果、TaskStop 停止。")
            appendLine("搜索代码用 grep/glob，不要用 python 整文件 dump。")
            appendLine("改文件前先读再写；提交前用 git status/diff 自检。")
            if (agents.isNotBlank()) {
                appendLine()
                append(agents.trimEnd())
            }
        }
    }
}
