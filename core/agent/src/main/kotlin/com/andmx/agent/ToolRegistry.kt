package com.andmx.agent

class ToolRegistry(initial: List<Tool>, private val dynamic: () -> List<Tool> = { emptyList() }) {
    class Snapshot internal constructor(source: List<Tool>) {
        val tools = source.distinctBy { it.name }
        val byName = tools.associateBy { it.name }
        val conflicts = source.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
    }

    private var registered = initial.toList()
    private var runtime = emptyList<Tool>()
    private var current = Snapshot(registered)

    @Synchronized
    fun register(more: List<Tool>) {
        registered = registered + more
        current = Snapshot(registered + runtime)
    }

    @Synchronized
    fun snapshot(): Snapshot {
        val latest = dynamic()
        if (latest.size != runtime.size || latest.indices.any { latest[it] !== runtime[it] }) {
            runtime = latest.toList()
            current = Snapshot(registered + runtime)
        }
        return current
    }
}
