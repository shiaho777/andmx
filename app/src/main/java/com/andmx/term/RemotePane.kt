package com.andmx.term

import com.andmx.exec.ProcessResult

internal data class RemotePane(val text: String, val ended: Boolean, val exit: Int?) {
    companion object {
        fun storageKey(project: String, pin: String) = "$pin|$project"

        fun target(id: String): String {
            require(java.util.UUID.fromString(id).toString() == id)
            return "andmx-$id"
        }

        fun snapshot(id: String): String {
            val session = target(id)
            return """
                command -v tmux >/dev/null || exit 70
                tmux has-session -t =$session 2>/dev/null || exit 73
                tmux display-message -p -t '=$session:' 'ANDMX_PANE:#{pane_dead}:#{pane_dead_status}' || exit 74
                tmux capture-pane -p -t '=$session:' -S -120
            """.trimIndent()
        }

        fun read(result: ProcessResult): RemotePane {
            check(result.error == null) { "无法确认远端终端状态，请重新连接" }
            if (result.exitCode == 73) return RemotePane("", true, null)
            check(result.ok) { "无法取得 tmux 屏幕快照，请检查远端环境" }
            val header = result.stdout.substringBefore('\n').trimEnd()
            val match = Regex("ANDMX_PANE:([01]):([0-9]*)").matchEntire(header)
            requireNotNull(match) { "无法确认 tmux 窗格状态" }
            val ended = match.groupValues[1] == "1"
            val screen = result.stdout.substringAfter('\n', "").takeLast(65536)
                .filter { it == '\n' || it == '\t' || !it.isISOControl() }.trimEnd()
            return RemotePane(screen, ended, if (ended) match.groupValues[2].toIntOrNull() else null)
        }
    }
}
