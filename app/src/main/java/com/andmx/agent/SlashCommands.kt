package com.andmx.agent

sealed interface SlashResult {
    data object Recover : SlashResult
    data class Route(val args: String) : SlashResult
    data class Rules(val args: String) : SlashResult
    data class Btw(val question: String) : SlashResult
    data object Coordinate : SlashResult
    data object NotCommand : SlashResult
    data object Clear : SlashResult
    data object Help : SlashResult
    data object Status : SlashResult
    data class Compact(val args: String) : SlashResult
    data object Checkpoint : SlashResult
    data object Regenerate : SlashResult
    data object Stop : SlashResult
    data object Tools : SlashResult
    data object Handoff : SlashResult
    data object Export : SlashResult
    data object ExportSession : SlashResult
    data object ImportSession : SlashResult
    data class Fork(val target: String) : SlashResult
    data object Worktree : SlashResult
    data object ForkWorktree : SlashResult
    data class Rewind(val target: String) : SlashResult
    data class Resume(val sessionId: String) : SlashResult
    data object ContinueLatest : SlashResult
    data class Workflows(val args: String) : SlashResult
    data class WorkflowPrompt(val args: String) : SlashResult
    data class Mcp(val args: String) : SlashResult
    data class Plugins(val args: String) : SlashResult
    data class ModelSwitch(val args: String) : SlashResult
    data class Locale(val args: String) : SlashResult
    data class SkillInvoke(val name: String, val task: String) : SlashResult
    data class Expert(val args: String) : SlashResult
    data class Init(val args: String) : SlashResult
    data class Effort(val args: String) : SlashResult
    data object OpenModel : SlashResult
    data object EnterPlan : SlashResult
    data class Goal(val action: GoalAction, val text: String = "") : SlashResult
    data class Unknown(val name: String) : SlashResult
    data class PluginSlash(val name: String, val args: String) : SlashResult
}

enum class GoalAction { SHOW, SET, EDIT, PAUSE, RESUME, CLEAR }

object SlashCommands {

    data class Spec(
        val name: String,
        val desc: String,
        val aliases: List<String> = emptyList(),
        val keywords: List<String> = emptyList(),
    )

    val list = listOf(
        Spec("/clear", "开始新对话", aliases = listOf("/new"), keywords = listOf("新建", "清空", "reset")),
        Spec("/compact", "压缩当前上下文", aliases = listOf("/compress", "/summarize"), keywords = listOf("压缩", "摘要")),
        Spec("/coordinate", "跨项目协调、分配和复用任务", keywords = listOf("协作", "看板")),
        Spec("/rules", "管理本任务的约束、纠正和待确认问题", keywords = listOf("约定", "约束")),
        Spec("/btw", "临时提问，不改变当前任务", keywords = listOf("提问", "临时")),
        Spec("/goal", "查看或设置会话目标", aliases = listOf("/target", "/objective"), keywords = listOf("目标")),
        Spec("/stop", "停止当前任务", aliases = listOf("/cancel"), keywords = listOf("停止", "取消")),
        Spec("/model", "选择模型", keywords = listOf("模型")),
        Spec("/settings", "打开设置", keywords = listOf("设置")),
        Spec("/status", "显示会话状态", keywords = listOf("状态")),
        Spec("/help", "显示可用命令", aliases = listOf("/?"), keywords = listOf("帮助")),
        Spec("/plan", "进入计划模式", aliases = listOf("/readonly", "/read"), keywords = listOf("只读", "sandbox")),
        Spec("/tools", "显示工具能力", aliases = listOf("/capabilities"), keywords = listOf("工具")),
        Spec("/recover", "核对已完成的工具记录并接续中断任务"),
        Spec("/route", "查看或设置按任务选择模型", keywords = listOf("路由", "模型")),
        Spec("/handoff", "生成交接摘要", aliases = listOf("/summary"), keywords = listOf("交接")),
        Spec("/export", "导出当前对话", keywords = listOf("导出")),
        Spec("/export-session", "分享可导入的对话文本文件", keywords = listOf("导出", "会话")),
        Spec("/import-session", "从文件导入对话并继续", keywords = listOf("导入", "会话")),
        Spec("/regen", "重新生成上一轮回复", aliases = listOf("/retry", "/regenerate"), keywords = listOf("重试")),
        Spec("/checkpoint", "生成交接检查点", aliases = listOf("/handoff-checkpoint"), keywords = listOf("检查点")),
        Spec("/fork", "分叉当前对话为新会话", aliases = listOf("/branch"), keywords = listOf("分叉", "分支")),
        Spec("/fork-worktree", "分叉到独立 Worktree 并带上未提交改动", keywords = listOf("分叉", "工作树")),
        Spec("/worktree", "在独立 Git Worktree 中开始新任务", keywords = listOf("分支", "并行")),
        Spec("/rewind", "回滚到某个检查点（对话+文件改动）", aliases = listOf("/rollback"), keywords = listOf("回滚", "回退")),
        Spec("/resume", "恢复历史会话", aliases = listOf("/sessions"), keywords = listOf("恢复", "历史")),
        Spec("/continue", "恢复最近的会话", keywords = listOf("继续", "continue")),
        // 上游 3.14.3：/workflow 是内置 prompt 命令（创作入口），保留字；/workflows 仍查看定义与运行。
        Spec("/workflow", "设计并启动动态工作流", keywords = listOf("工作流", "workflow", "dwf")),
        Spec("/workflows", "查看工作流定义与运行", aliases = listOf("/dwf"), keywords = listOf("工作流", "workflow", "dwf")),
        Spec("/expert", "启动或管理专家工作流", keywords = listOf("专家", "expert")),
        Spec("/skill", "列出或手动调用技能", keywords = listOf("技能", "skill")),
        Spec("/init", "生成或更新 AGENTS.md 项目指令文件", aliases = listOf("/AGENTS"), keywords = listOf("初始化", "agents.md", "指令")),
        Spec("/effort", "查看或设置推理强度", aliases = listOf("/variant"), keywords = listOf("推理", "effort", "思考")),
        Spec("/mcp", "查看 MCP 服务器与工具状态", keywords = listOf("mcp", "服务器")),
        Spec("/plugins", "打开插件管理页", aliases = listOf("/plugin"), keywords = listOf("插件", "plugin")),
        Spec("/locale", "查看或设置界面语言", aliases = listOf("/language"), keywords = listOf("语言", "locale")),
    )

    fun suggestionQuery(text: String): String? = when (text.firstOrNull()) {
        '/' -> text
        '、', '／' -> "/" + text.drop(1)
        else -> null
    }

    fun suggestions(
        query: String,
        limit: Int = 12,
        extras: List<Spec> = emptyList(),
    ): List<Spec> {
        val trimmed = query.trimStart()
        if (!trimmed.startsWith("/")) return emptyList()
        val rawQuery = trimmed.substringBefore(' ')
        val q = rawQuery.lowercase()
        val needle = q.removePrefix("/")
        val pool = (list + extras).distinctBy { it.name.lowercase() }
        if (needle.isBlank()) return pool.take(limit)
        return pool.mapIndexedNotNull { index, spec ->
            spec.matchScore(q, needle)?.let { score -> Triple(spec, score, index) }
        }
            .sortedWith(compareBy<Triple<Spec, Int, Int>> { it.second }.thenBy { it.third })
            .take(limit)
            .map { it.first }
    }

    fun complete(spec: Spec): String = "${spec.name} "

    private fun Spec.matchScore(query: String, needle: String): Int? {
        val aliasesLower = aliases.map { it.lowercase() }
        val nameLower = name.lowercase()
        val searchable = listOf(name, desc) + aliases + keywords
        return when {
            nameLower == query -> 0
            aliasesLower.any { it == query } -> 1
            nameLower.startsWith(query) -> 2
            aliasesLower.any { it.startsWith(query) } -> 3
            searchable.any { it.lowercase().contains(needle) } -> 4
            else -> null
        }
    }

    fun parse(text: String): SlashResult {
        val t = text.trim()
        if (!t.startsWith("/")) return SlashResult.NotCommand
        return when (t.substringBefore(' ').lowercase()) {
            "/clear", "/new" -> SlashResult.Clear
            "/compact", "/compress", "/summarize" ->
                SlashResult.Compact(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/checkpoint", "/handoff-checkpoint" -> SlashResult.Checkpoint
            "/regen", "/retry", "/regenerate" -> SlashResult.Regenerate
            "/stop", "/cancel" -> SlashResult.Stop
            "/plan", "/readonly", "/read" -> SlashResult.EnterPlan
            "/model" -> SlashResult.ModelSwitch(
                t.substringAfter(' ', missingDelimiterValue = "").trim(),
            )
            "/settings" -> SlashResult.OpenModel
            "/status" -> SlashResult.Status
            "/tools", "/capabilities" -> SlashResult.Tools
            "/coordinate" -> SlashResult.Coordinate
            "/recover" -> SlashResult.Recover
            "/route" -> SlashResult.Route(t.substringAfter(' ', "").trim())
            "/rules" -> SlashResult.Rules(t.substringAfter(' ', "").trim())
            "/btw" -> SlashResult.Btw(t.substringAfter(' ', "").trim())
            "/goal", "/target", "/objective" -> parseGoal(t)
            "/handoff", "/summary" -> SlashResult.Handoff
            "/export" -> SlashResult.Export
            "/export-session" -> SlashResult.ExportSession
            "/import-session" -> SlashResult.ImportSession
            "/fork", "/branch" ->
                SlashResult.Fork(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/worktree" -> SlashResult.Worktree
            "/fork-worktree" -> SlashResult.ForkWorktree
            "/rewind", "/rollback" ->
                SlashResult.Rewind(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/resume", "/sessions" ->
                SlashResult.Resume(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/continue" -> SlashResult.ContinueLatest
            "/workflow" ->
                SlashResult.WorkflowPrompt(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/workflows", "/dwf" ->
                SlashResult.Workflows(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/expert" -> SlashResult.Expert(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/skill" -> {
                val rest = t.substringAfter(' ', missingDelimiterValue = "").trim()
                SlashResult.SkillInvoke(
                    name = rest.substringBefore(' ').trim(),
                    task = rest.substringAfter(' ', missingDelimiterValue = "").trim(),
                )
            }
            "/init", "/agents" -> SlashResult.Init(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/effort", "/variant" -> SlashResult.Effort(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/mcp" -> SlashResult.Mcp(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/plugins", "/plugin" ->
                SlashResult.Plugins(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/locale", "/language" -> SlashResult.Locale(t.substringAfter(' ', missingDelimiterValue = "").trim())
            "/help", "/?" -> SlashResult.Help
            else -> SlashResult.Unknown(t.substringBefore(' '))
        }
    }

    private fun parseGoal(text: String): SlashResult.Goal {
        val args = text.substringAfter(' ', missingDelimiterValue = "").trim()
        if (args.isBlank()) return SlashResult.Goal(GoalAction.SHOW)
        val first = args.substringBefore(' ').lowercase()
        return when (first) {
            "pause", "paused", "stop", "暂停" -> SlashResult.Goal(GoalAction.PAUSE)
            "resume", "continue", "run", "恢复", "继续" -> SlashResult.Goal(GoalAction.RESUME)
            "clear", "delete", "reset", "清除", "删除", "重置" -> SlashResult.Goal(GoalAction.CLEAR)
            "replace", "edit", "change", "修改", "编辑" -> {
                val rest = args.substringAfter(' ', "").trim()
                SlashResult.Goal(if (rest.isBlank()) GoalAction.SHOW else GoalAction.EDIT, rest)
            }
            "show", "status", "view", "查看", "状态" -> SlashResult.Goal(GoalAction.SHOW)
            else -> SlashResult.Goal(GoalAction.SET, args)
        }
    }
}
