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
)

internal object TaskNotes {
    private val kinds = mapOf("rule" to "约束", "correct" to "纠正", "question" to "待确认", "gap" to "缺少信息")
    private const val USAGE = "/rules rule 约束内容 · correct 纠正内容 · question 待确认问题 · gap 缺少信息 · edit 编号 新内容 · done 编号 · history"

    fun read(encoded: String): List<TaskNote> =
        if (encoded.isBlank()) emptyList() else Json.decodeFromString(encoded)

    fun render(encoded: String, history: Boolean = false): String = read(encoded)
        .filter { history || !it.closed }.joinToString("\n") {
            val replaced = it.replaces?.let { id -> " · 替代 #$id" }.orEmpty()
            val state = if (it.closed) " · 已关闭" else ""
            "#${it.id} ${kinds[it.kind]}$replaced$state · ${it.text}"
        }

    fun update(encoded: String, input: String, now: Long = System.currentTimeMillis()): Pair<String, String> {
        val verb = input.substringBefore(' ').lowercase()
        val args = input.substringAfter(' ', "").trim()
        if (verb in setOf("", "list", "history")) {
            return encoded to (render(encoded, verb == "history").ifBlank { "本任务暂无约定" } + "\n\n" + USAGE)
        }
        val entries = read(encoded).toMutableList()
        val next = (entries.lastOrNull()?.id ?: 0) + 1
        val previous = if (verb == "edit" || verb == "done") {
            val id = args.substringBefore(' ').toIntOrNull()
            val index = entries.indexOfFirst { it.id == id && !it.closed }
            require(index >= 0) { "请指定有效的约定编号" }
            entries[index].also { entries[index] = it.copy(closed = true) }
        } else null
        if (verb != "done") {
            val kind = previous?.kind ?: verb
            val text = if (previous == null) args else args.substringAfter(' ', "").trim()
            require(kind in kinds && text.isNotEmpty()) { USAGE }
            require(text.length <= 600 && entries.filterNot { it.closed }.sumOf { it.text.length } + text.length <= 4000 &&
                entries.count { !it.closed } < 24) { "约定超出上限，请精简内容或关闭不再适用的条目" }
            entries.add(TaskNote(next, kind, text, now, previous?.id))
        }
        val closed = entries.filter { it.closed }.takeLast(30).mapTo(mutableSetOf()) { it.id }
        val result = Json.encodeToString(entries.filter { !it.closed || it.id in closed })
        return result to render(result).ifBlank { "所有约定已关闭" }
    }
}
