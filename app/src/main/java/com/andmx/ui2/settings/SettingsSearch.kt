package com.andmx.ui2.settings

/**
 * 设置首页搜索：标题、副标题、分组名与枚举名都参与匹配。
 * 纯函数，便于 JVM 回归测试。
 */
internal fun filterSettingsGroups(
    query: String,
    groups: List<Pair<String, List<SettingsPage>>>,
    descriptions: Map<SettingsPage, String>,
    translate: (String) -> String = ::tr,
): List<Pair<String, List<SettingsPage>>> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return groups
    return groups.map { (title, items) ->
        val groupHit = translate(title).lowercase().contains(needle)
        title to items.filter { item ->
            groupHit ||
                (item == SettingsPage.APPEARANCE && "misans 外观 主题 浅色 深色 跟随系统 导入字体 字号 font dark light system theme".contains(needle)) ||
                item.name.lowercase().contains(needle) ||
                translate(item.title).lowercase().contains(needle) ||
                translate(descriptions[item].orEmpty()).lowercase().contains(needle)
        }
    }.filter { it.second.isNotEmpty() }
}

internal val settingsHome = listOf(
    "基础设置" to listOf(SettingsPage.GENERAL, SettingsPage.APPEARANCE, SettingsPage.MODEL, SettingsPage.AI),
    "" to listOf(SettingsPage.EXTENSIONS, SettingsPage.AUTOMATIONS, SettingsPage.WORKSPACE, SettingsPage.HELP),
)

internal fun settingsSections(page: SettingsPage, slim: Boolean) = when (page) {
    SettingsPage.GENERAL -> listOf("输入与交互" to listOf(SettingsPage.CHAT, SettingsPage.SHORTCUTS))
    SettingsPage.APPEARANCE -> listOf("" to listOf(SettingsPage.CODE_PREVIEW))
    SettingsPage.AI -> listOf("" to listOf(SettingsPage.PERSONALIZATION, SettingsPage.MEMORY, SettingsPage.SUBAGENT))
    SettingsPage.EXTENSIONS -> listOf(
        "" to listOfNotNull(SettingsPage.MCP, SettingsPage.SKILLS.takeUnless { slim },
            SettingsPage.PLUGIN.takeUnless { slim }, SettingsPage.COMMAND),
    )
    SettingsPage.AUTOMATIONS -> listOf("" to listOf(SettingsPage.HOOKS))
    SettingsPage.WORKSPACE -> listOf(
        "项目文件" to listOf(SettingsPage.WORKSPACE_SEARCH, SettingsPage.INDEX),
        "" to listOf(SettingsPage.TOOLS),
    )
    SettingsPage.TOOLS -> listOf(
        "" to listOf(SettingsPage.BROWSER, SettingsPage.PRIVACY),
        "高级" to listOf(SettingsPage.COMPUTER),
    )
    SettingsPage.INSIGHTS -> listOf(
        "" to listOf(SettingsPage.USAGE),
        "高级" to listOf(SettingsPage.MODEL_TRAJECTORY),
    )
    SettingsPage.HELP -> listOf(
        "" to listOf(SettingsPage.QUICK_START, SettingsPage.UPDATES, SettingsPage.ABOUT),
        "" to listOf(SettingsPage.INSIGHTS),
    )
    else -> emptyList()
}

internal fun settingsDescription(page: SettingsPage, slim: Boolean): String = when (page) {
    SettingsPage.HOME -> ""
    SettingsPage.AI -> "个性化、记忆与子智能体"
    SettingsPage.GENERAL -> if (slim) "语言、对话显示、资源用量与通知" else "语言、语音、资源用量与通知"
    SettingsPage.APPEARANCE -> "主题、字体、字号与代码显示"
    SettingsPage.CHAT -> "思考过程、待办与工具调用显示方式"
    SettingsPage.PERSONALIZATION -> "回复语言、回复风格与全局指令"
    SettingsPage.CODE_PREVIEW -> "代码主题、行号、换行与字号"
    SettingsPage.MODEL -> "供应商、模型与连接测试"
    SettingsPage.MEMORY -> "工作区长期记忆、搜索与整理"
    SettingsPage.EXTENSIONS -> if (slim) "MCP 服务器与命令" else "MCP 服务器、技能、插件与命令"
    SettingsPage.SKILLS -> "创建、安装和管理技能"
    SettingsPage.SUBAGENT -> "角色、模型、工具与权限范围"
    SettingsPage.MCP -> "添加、批量导入与测试连接"
    SettingsPage.PLUGIN -> "插件市场、安装与配置"
    SettingsPage.COMMAND -> "管理聊天中的斜杠命令"
    SettingsPage.AUTOMATIONS -> "定时任务、闲时窗口与动态工作流"
    SettingsPage.HOOKS -> "管理用户钩子、项目信任与插件钩子"
    SettingsPage.WORKSPACE -> "文件、终端、浏览器与权限"
    SettingsPage.TOOLS -> "网页抓取、Android Use 与项目权限规则"
    SettingsPage.BROWSER -> "网页抓取、搜索与缓存"
    SettingsPage.COMPUTER -> "屏幕操作、权限自检与接管"
    SettingsPage.SHORTCUTS -> "搜索、修改和恢复外接键盘快捷键"
    SettingsPage.WORKSPACE_SEARCH -> "编辑搜索排除规则，同步 .gitignore"
    SettingsPage.INDEX -> "自动索引、即时搜索与当前项目索引"
    SettingsPage.INSIGHTS -> "Token 用量、工具调用与模型调用轨迹"
    SettingsPage.USAGE -> "按时间查看模型和工具用量"
    SettingsPage.MODEL_TRAJECTORY -> "逐次模型调用的来源、Token 与输入输出"
    SettingsPage.HELP -> "更新、帮助、用量与诊断"
    SettingsPage.QUICK_START -> "重播离线样例或使用你自己的文件"
    SettingsPage.PRIVACY -> "检查授权、数据去向和各项功能的开关"
    SettingsPage.UPDATES -> "检查签名更新、设置更新偏好并查看版本记录"
    SettingsPage.ABOUT -> "项目文档、许可证与反馈"
}

internal fun findSettings(query: String, slim: Boolean, translate: (String) -> String = ::tr): List<Pair<String, List<SettingsPage>>> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return settingsHome
    val nested = mutableListOf<Pair<String, List<SettingsPage>>>()
    fun visit(page: SettingsPage) {
        val children = settingsSections(page, slim).flatMap { it.second }
        if (children.isEmpty()) return
        nested += page.title to children
        children.forEach(::visit)
    }
    val pages = settingsHome.flatMap { it.second }
    pages.forEach(::visit)
    val descriptions = (pages + nested.flatMap { it.second }).associateWith { page ->
        translate(settingsDescription(page, slim)) + " " + when (page) {
            SettingsPage.MODEL -> "模型设置 provider"
            SettingsPage.EXTENSIONS -> "扩展管理"
            SettingsPage.HELP -> "关于与更新"
            SettingsPage.INSIGHTS -> "使用统计与诊断 诊断信息 复制诊断信息"
            SettingsPage.GENERAL -> "精简模式 资源用量 交互行为 引导 队列 提问自动继续 任务归档 声音 slim queue archive notifications" +
                if (slim) "" else " 离线语音 whisper"
            SettingsPage.CHAT -> "分组 状态面板 展开策略 待办 tool grouping"
            SettingsPage.PERSONALIZATION -> "自定义指令 输出风格 AGENTS.md custom instructions"
            SettingsPage.WORKSPACE -> "工作区与运行环境 跨设备协作 ssh Alpine 启动与救援 安全模式 隔离 恢复 升级兼容性 recovery"
            SettingsPage.WORKSPACE_SEARCH -> ".andmxignore"
            SettingsPage.AUTOMATIONS -> "实验功能 cron workflow 运行中心"
            SettingsPage.COMPUTER -> "无障碍 录屏 屏幕录制"
            SettingsPage.ABOUT -> "许可证 项目文档"
            else -> ""
        }
    }
    return filterSettingsGroups(query, settingsHome + nested, descriptions, translate)
}
