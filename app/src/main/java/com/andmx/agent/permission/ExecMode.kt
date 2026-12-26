package com.andmx.agent.permission

import com.andmx.i18n.tr

enum class ExecMode(
    val id: String,
    val collaboration: CollaborationMode,
    private val labelText: String,
) {
    BUILD(
        id = "build",
        collaboration = CollaborationMode.BUILD,
        labelText = "请求批准",
    ),
    EDIT(
        id = "edit",
        collaboration = CollaborationMode.EDIT,
        labelText = "编辑",
    ),
    PLAN(
        id = "plan",
        collaboration = CollaborationMode.PLAN,
        labelText = "计划模式",
    ),
    YOLO(
        id = "yolo",
        collaboration = CollaborationMode.YOLO,
        labelText = "完全访问权限",
    ),
    GUARDED(
        id = "guarded",
        collaboration = CollaborationMode.GUARDED,
        labelText = "帮我批准",
    ),
    AUTO(
        id = "auto",
        collaboration = CollaborationMode.AUTO,
        labelText = "自动",
    );

    val label: String get() = tr(labelText)

    companion object {
        val DEFAULT = YOLO

        fun from(stored: String): ExecMode {
            val mode = CollaborationMode.fromWire(stored)
            return when (mode) {
                CollaborationMode.EDIT -> BUILD
                CollaborationMode.AUTO -> GUARDED
                else -> entries.first { it.collaboration == mode }
            }
        }
    }
}
