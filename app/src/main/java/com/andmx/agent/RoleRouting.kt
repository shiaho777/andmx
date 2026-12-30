package com.andmx.agent

import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class RoleRouting(
    val provider: String,
    val base: String,
    val auto: Boolean = false,
    val pins: Map<String, String> = emptyMap(),
) {
    fun select(source: ProviderDefinition, role: String, fallback: String = base): String {
        if (source.id != provider || role !in roles) return fallback
        val original = source.models[fallback] ?: return fallback
        val allowed = source.models.filterValues {
            "text" in it.outputModalities && "text" in it.inputModalities &&
                (role == "side" || role == "summary" ||
                    it.supportsToolCall && it.inputModalities.containsAll(original.inputModalities)) &&
                it.contextWindow >= original.contextWindow && it.maxOutputTokens >= original.maxOutputTokens
        }
        pins[role]?.let { return if (it in allowed) it else fallback }
        if (!auto) return fallback
        return when (role) {
            "explore", "side", "summary" -> allowed.keys.firstOrNull { cheap.containsMatchIn(it) }
            "code", "review" -> allowed.keys.firstOrNull {
                !cheap.containsMatchIn(it) && (allowed[it]?.supportsReasoning == true || strong.containsMatchIn(it)) &&
                    (role != "review" || it != fallback)
            }
            else -> null
        } ?: fallback
    }

    fun change(source: ProviderDefinition, args: String): RoleRouting {
        val role = args.substringBefore(' ').lowercase()
        val model = args.substringAfter(' ', "").trim()
        return when (args) {
            "off" -> copy(auto = false, pins = emptyMap())
            "auto" -> copy(auto = true)
            else -> {
                require(role in roles && model.isNotBlank()) { help }
                if (model == "default") return copy(pins = pins - role)
                val next = copy(pins = pins + (role to model))
                require(model in source.models && next.select(source, role) == model) {
                    "模型不可用或上下文、输出上限、工具或输入能力不足"
                }
                next
            }
        }
    }

    fun render(source: ProviderDefinition) = buildString {
        appendLine("当前供应商 $provider，主模型 $base，自动路由" + if (auto) "已开启" else "已关闭")
        for (role in roles) appendLine("$role → " + select(source, role) + if (role in pins) "（指定）" else "")
        append(help)
    }

    fun encode() = if (auto || pins.isNotEmpty()) Json.encodeToString(this) else ""

    companion object {
        private const val help = "/route auto 开启，同供应商按名称和能力选择，价格以供应商为准。/route review 模型ID 指定角色，default 取消指定，/route off 全部关闭。"
        private val roles = listOf("explore", "code", "review", "side", "summary")
        private val cheap = Regex("flash|mini|lite|fast|haiku|nano", RegexOption.IGNORE_CASE)
        private val strong = Regex("coder|pro\\b|opus|sonnet|reasoner|thinking", RegexOption.IGNORE_CASE)
        private val review = Regex("^(请)?(review|audit|verify|审查|审阅|复核|验收|检查代码)", RegexOption.IGNORE_CASE)
        private val code = Regex("实现|开发|重构|修改|修复|优化|implement|refactor|fix\\b|rewrite", RegexOption.IGNORE_CASE)
        private val read = Regex("^(请)?(explore|find|search|locate|查找|检索|定位|搜索|找出|了解)", RegexOption.IGNORE_CASE)

        fun classify(text: String): String {
            val head = text.trimStart().take(512)
            return when {
                review.containsMatchIn(head) -> "review"
                code.containsMatchIn(head) -> "code"
                read.containsMatchIn(head) -> "explore"
                else -> ""
            }
        }

        fun from(settings: ProviderSettings): RoleRouting? = settings.modelRoutes.takeIf { it.isNotEmpty() }?.let {
            runCatching { Json.decodeFromString<RoleRouting>(it) }.getOrNull()?.takeIf { route ->
                route.provider == settings.activeProviderId && route.base == settings.routeBase.ifEmpty { settings.model }
            }
        }
    }
}
