package com.andmx.agent

import com.andmx.llm.ApiMessage

internal class DeferredCatalog(initial: List<Tool>, private val notice: String?) {
    private val baseline = initial.associate { it.name to (it.description to it.parameters) }

    private fun unchanged(tool: Tool): Boolean {
        val old = baseline[tool.name] ?: return false
        return old.first == tool.description && old.second == tool.parameters
    }

    fun applyTo(messages: MutableList<ApiMessage>, tools: List<Tool>) {
        notice?.let {
            val at = messages.indexOfFirst { message -> message.role != "system" }
            messages.add(if (at < 0) messages.size else at, ApiMessage("system", it))
        }
        if (baseline.size == tools.size && tools.all(::unchanged)) return
        val current = tools.associateBy { it.name }
        val missing = baseline.keys - current.keys
        val changed = tools.filterNot(::unchanged)
        if (missing.isEmpty() && changed.isEmpty()) return
        val update = buildString {
            if (missing.isNotEmpty()) appendLine("Unavailable now: " + missing.sorted().joinToString())
            if (changed.isNotEmpty()) append("New or changed. Use ToolSearch again: " + changed.map { it.name }.sorted().joinToString())
        }
        messages += ApiMessage("user", SystemReminder.wrap(update))
    }
}
