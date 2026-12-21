package com.andmx.ui2.chat

import android.content.Context

/**
 * 任务级 Composer 草稿。桌面端 `task-scoped-composer-drafts` 的移动端对应物：
 * 切会话/被电话打断后，输入框内容不会丢。
 */
class DraftStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(conversationId: Long): String {
        if (conversationId <= 0L) return ""
        return prefs.getString(key(conversationId), "").orEmpty()
    }

    fun save(conversationId: Long, text: String) {
        if (conversationId <= 0L) return
        if (text.isBlank()) return clear(conversationId)
        val id = key(conversationId)
        val keys = prefs.all.keys.filter { it.startsWith("draft_") && it != id }
        val ordered = (prefs.getString("recent", "").orEmpty().split(',').filter { it in keys } + keys).distinct()
        val next = (listOf(id) + ordered).take(MAX_DRAFTS)
        val end = if (text.length > MAX_CHARS && text[MAX_CHARS - 1].isHighSurrogate()) MAX_CHARS - 1 else MAX_CHARS
        val editor = prefs.edit().putString(id, text.take(end)).putString("recent", next.joinToString(","))
        ordered.filterNot { it in next }.forEach { editor.remove(it) }
        editor.apply()
    }

    fun clear(conversationId: Long) {
        if (conversationId <= 0L) return
        prefs.edit().remove(key(conversationId)).apply()
    }

    private fun key(id: Long) = "draft_$id"

    companion object {
        const val MAX_DRAFTS = 20
        private const val PREFS = "andmx_composer_drafts"
        const val MAX_CHARS = 100_000
    }
}
