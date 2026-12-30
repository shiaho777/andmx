package com.andmx.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class TaskNote(
    val id: Int,
    val kind: String,
    val text: String,
    val created: Long,
    val replaces: Int? = null,
    val closed: Boolean = false,
    val sourceMessage: Long? = null,
    val sourceThread: Long? = null,
    val suggested: Boolean = false,
)

internal object TaskNotes {
    private val kinds = mapOf("rule" to "约束", "correct" to "纠正", "question" to "待确认", "gap" to "缺少信息")
    private const val USAGE = "/rules rule 约束内容 · correct 纠正内容 · question 待确认问题 · gap 缺少信息 · edit 编号 新内容 · confirm 编号 [被替换编号] · done 编号 · history"

    fun read(encoded: String): List<TaskNote> =
        if (encoded.isBlank()) emptyList() else Json.decodeFromString(encoded)

    fun render(encoded: String, history: Boolean = false): String = read(encoded)
        .filter { history || !it.closed }.joinToString("\n") {
            val replaced = it.replaces?.let { id -> " · 替代 #$id" }.orEmpty()
            val state = buildString {
                if (it.suggested) append(" · 自动提取，待确认")
                if (it.closed) append(" · 已关闭")
                if (it.sourceMessage != null) append(" · 会话 #${it.sourceThread} 消息 #${it.sourceMessage}")
            }
            "#${it.id} ${kinds[it.kind]}$replaced$state · ${it.text}"
        }

    private val signals = listOf(
        "correct" to Regex("^(?:纠正|更正|改为|改成|以后改用|我说的是|correction\\b|instead\\b)", RegexOption.IGNORE_CASE),
        "gap" to Regex("^(?:目前|还|仍然)?(?:缺少|缺失|尚未提供|缺乏|missing\\b)", RegexOption.IGNORE_CASE),
        "question" to Regex("^(?:待确认|需要确认|尚未确定|待决定|open question\\b)", RegexOption.IGNORE_CASE),
        "rule" to Regex("^(?:前提是|请始终|请勿|请不要|务必|必须|以后|始终|禁止|不要|不许|不得|不能|保留现有|never\\b|always\\b|do not\\b|must\\b)", RegexOption.IGNORE_CASE),
    )
    private val sensitive = Regex("""(?i)(password|token\s*[=:]|api[_ -]?key|secret|bearer\s|密码|密钥|私钥|sk-[\w-]{12,})""")

    private val boundary = Regex("[。！？；\\n]|(?<=[,.!;])\\s+|，(?=前提是|必须|不能|不要|不得)")

    fun capture(encoded: String, text: String, thread: Long, row: Long, now: Long = System.currentTimeMillis()): String {
        if (text.isBlank() || text.length > 4000 || text.startsWith("/") || "```" in text || sensitive.containsMatchIn(text)) return encoded
        val additions = text.split(boundary)
            .mapNotNull { part ->
                val clause = part.trim().removePrefix("- ").trim()
                if (clause.length !in 4..240) return@mapNotNull null
                val kind = signals.firstOrNull { it.second.containsMatchIn(clause) }?.first ?: return@mapNotNull null
                kind to clause
            }.take(4)
        if (additions.isEmpty()) return encoded
        val notes = read(encoded).toMutableList()
        val size = notes.size
        for ((kind, clause) in additions) {
            if (notes.any { it.text == clause }) continue
            val live = notes.filterNot { it.closed }
            if (live.size >= 24 || live.count { it.suggested } >= 8 ||
                live.sumOf { it.text.length } + clause.length > 4000) break
            notes += TaskNote((notes.lastOrNull()?.id ?: 0) + 1, kind, clause, now,
                sourceMessage = row, sourceThread = thread, suggested = true)
        }
        return if (size == notes.size) encoded else Json.encodeToString(notes)
    }

    fun beforeFork(encoded: String, thread: Long, until: Long): String {
        if (encoded.isBlank()) return encoded
        return Json.encodeToString(read(encoded).filterNot {
            it.sourceThread == thread && (it.sourceMessage ?: 0) >= until
        })
    }

    fun update(encoded: String, input: String, now: Long = System.currentTimeMillis()): Pair<String, String> {
        val verb = input.substringBefore(' ').lowercase()
        val args = input.substringAfter(' ', "").trim()
        if (verb in setOf("", "list", "history")) {
            return encoded to (render(encoded, verb == "history").ifBlank { "本任务暂无约定" } + "\n\n" + USAGE)
        }
        val entries = read(encoded).toMutableList()
        val next = (entries.lastOrNull()?.id ?: 0) + 1
        if (verb == "confirm") {
            val ids = args.split(' ').filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: error(USAGE) }
            require(ids.size in 1..2) { USAGE }
            val index = entries.indexOfFirst { it.id == ids.first() && it.suggested && !it.closed }
            require(index >= 0) { "请指定待确认的编号" }
            val old = ids.getOrNull(1)
            if (old != null) {
                val replace = entries.indexOfFirst { it.id == old && it.id != ids.first() && !it.closed }
                require(replace >= 0) { "请指定原约定编号" }
                entries[replace] = entries[replace].copy(closed = true)
            }
            entries[index] = entries[index].copy(suggested = false, replaces = old)
        }
        val previous = if (verb == "edit" || verb == "done") {
            val id = args.substringBefore(' ').toIntOrNull()
            val index = entries.indexOfFirst { it.id == id && !it.closed }
            require(index >= 0) { "请指定有效的约定编号" }
            entries[index].also { entries[index] = it.copy(closed = true) }
        } else null
        if (verb != "done" && verb != "confirm") {
            val kind = previous?.kind ?: verb
            val text = if (previous == null) args else args.substringAfter(' ', "").trim()
            require(kind in kinds && text.isNotEmpty()) { USAGE }
            while (entries.count { !it.closed } >= 24 || entries.filterNot { it.closed }.sumOf { it.text.length } + text.length > 4000) {
                val candidate = entries.indexOfFirst { it.suggested && !it.closed }
                if (candidate < 0) break
                entries[candidate] = entries[candidate].copy(closed = true)
            }
            require(text.length <= 600 && entries.filterNot { it.closed }.sumOf { it.text.length } + text.length <= 4000 &&
                entries.count { !it.closed } < 24) { "约定超出上限，请精简内容或关闭不再适用的条目" }
            entries.add(TaskNote(next, kind, text, now, previous?.id))
        }
        val closed = entries.filter { it.closed }.takeLast(30).mapTo(mutableSetOf()) { it.id }
        val result = Json.encodeToString(entries.filter { !it.closed || it.id in closed })
        return result to render(result).ifBlank { "所有约定已关闭" }
    }
}
