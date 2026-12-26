package com.andmx.ui2.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPresentationTest {
    @Test
    fun separatesTerminalResultAndOnlyRecognizesItsFinalMarker() {
        assertEquals(
            ToolPresentation.ExecutionOutput("unit tests green", 0),
            ToolPresentation.executionOutput("unit tests green\r\n[exit=0]\r\n"),
        )
        assertEquals(
            ToolPresentation.ExecutionOutput("[exit=7]\ncontinued", null),
            ToolPresentation.executionOutput("[exit=7]\ncontinued"),
        )
        assertEquals(ToolPresentation.Status.WAITING, ToolPresentation.status(tc(name = "Bash", running = true).copy(awaitingApproval = true)))
    }

    private fun tc(
        name: String = "Bash",
        args: String = "{\"command\":\"ls\"}",
        output: String? = null,
        running: Boolean = false,
        error: Boolean = false,
    ) = ToolCall(id = "t", name = name, args = args, output = output, isRunning = running, isError = error)

    @Test
    fun agentCommandsOfferCopyOnly() {
        for (name in listOf("Bash", "Git")) {
            val action = ToolPresentation.actions(tc(name = name)).single()
            assertTrue(action is ToolPresentation.Action.Copy)
            assertEquals("ls", (action as ToolPresentation.Action.Copy).text)
        }
        assertTrue(ToolPresentation.actions(tc(args = "{}")).isEmpty())
        assertFalse(SessionShortcuts.commands.any { it.id == "toggleTerminal" })
    }

    @Test
    fun statusMachine() {
        assertEquals(ToolPresentation.Status.PENDING, ToolPresentation.status(tc(args = "", output = null, running = true)))
        assertEquals(ToolPresentation.Status.RUNNING, ToolPresentation.status(tc(running = true)))
        assertEquals(ToolPresentation.Status.COMPLETED, ToolPresentation.status(tc(output = "ok")))
        assertEquals(ToolPresentation.Status.FAILED, ToolPresentation.status(tc(output = "boom", error = true)))
        assertEquals(ToolPresentation.Status.DENIED, ToolPresentation.status(tc(output = "已被用户拒绝执行", error = true)))
        assertEquals(ToolPresentation.Status.STOPPED, ToolPresentation.status(tc(output = "已停止", error = true)))
    }

    @Test
    fun kindLabels() {
        assertEquals("执行中", ToolPresentation.kindLabel(tc(name = "Bash", running = true)))
        assertEquals("已执行", ToolPresentation.kindLabel(tc(name = "Bash")))
        assertEquals("已读取", ToolPresentation.kindLabel(tc(name = "Read")))
        assertEquals("失败", ToolPresentation.kindLabel(tc(error = true)))
        assertEquals("已拒绝", ToolPresentation.kindLabel(tc(output = "已被用户拒绝执行", error = true)))
    }

    @Test
    fun groupingRules() {
        // 分组种类：只读扇出、写改、命令。时间线是否成组由设置开关决定。
        for (name in listOf("Read", "ListDir", "Grep", "Glob", "get_goal", "TodoRead")) {
            assertEquals(name, ToolPresentation.GroupKind.READ, ToolPresentation.groupKind(name))
        }
        for (name in listOf("Write", "Edit", "MultiEdit", "apply_patch")) {
            assertEquals(name, ToolPresentation.GroupKind.CHANGE, ToolPresentation.groupKind(name))
        }
        for (name in listOf("Bash", "Git")) {
            assertEquals(name, ToolPresentation.GroupKind.EXECUTE, ToolPresentation.groupKind(name))
        }
        for (name in listOf("WebFetch", "Agent", "TodoWrite", "AskUserQuestion")) {
            assertNull(name, ToolPresentation.groupKind(name))
        }
    }

    @Test
    fun todoItemsParseFromWriteArgs() {
        val args = """{"todos":[{"content":"修 bug","status":"in_progress","priority":"high"},{"content":"写测试","status":"completed"},{"content":"提交","status":"pending"}]}"""
        val items = ToolPresentation.todoItems(tc(name = "TodoWrite", args = args))!!
        assertEquals(3, items.size)
        assertEquals("修 bug", items[0].content)
        assertEquals("in_progress", items[0].status)
        assertEquals("pending", items[2].status)
    }

    @Test
    fun todoItemsRejectsNonTodoOrMalformed() {
        assertNull(ToolPresentation.todoItems(tc(name = "Read", args = """{"todos":[]}""")))
        assertNull(ToolPresentation.todoItems(tc(name = "TodoWrite", args = "not-json")))
        assertNull(ToolPresentation.todoItems(tc(name = "TodoWrite", args = """{"todos":[]}""")))
    }

    @Test
    fun summaryCollapsesWhitespace() {
        val s = ToolPresentation.summary(tc(name = "Bash", args = "{\"command\":\"echo   a\\n\\nb\"}"))
        assertEquals("echo a b", s)
    }

    @Test
    fun summaryIsCappedAt160Chars() {
        val s = ToolPresentation.summary(tc(name = "Bash", args = "{\"command\":\"${"x".repeat(500)}\"}"))
        assertTrue(s.length <= 160)
        assertTrue(s.isNotBlank())
    }

    @Test
    fun secondaryCountsNonBlankOutputLines() {
        assertNull(ToolPresentation.secondary(tc(running = true)))
        assertNull(ToolPresentation.secondary(tc()))
        assertEquals("1 行", ToolPresentation.secondary(tc(output = "one")))
        assertEquals("3 行", ToolPresentation.secondary(tc(output = "a\n\nb\nc")))
    }

    @Test
    fun secondaryShowsFirstLineWhenFailed() {
        val s = ToolPresentation.secondary(tc(output = "E: file not found\nstack line", error = true))
        assertEquals("E: file not found", s)
    }

    @Test
    fun collapsibleDefaults() {
        assertFalse(ToolPresentation.isCollapsible(tc(name = "Read")))
        assertTrue(ToolPresentation.isCollapsible(tc(name = "Read", error = true)))
        // ask-question：等待中单行不展开，完成后可展开回看问答。
        assertFalse(ToolPresentation.isCollapsible(tc(name = "AskUserQuestion", running = true)))
        assertTrue(ToolPresentation.isCollapsible(tc(name = "AskUserQuestion")))
        assertTrue(ToolPresentation.isCollapsible(tc(name = "Bash")))
        assertTrue(ToolPresentation.isCollapsible(tc(name = "Write")))
    }

    @Test
    fun secondaryShowsTodoProgress() {
        val args = """{"todos":[{"content":"a","status":"completed"},{"content":"b","status":"pending"}]}"""
        assertEquals("1/2", ToolPresentation.secondary(tc(name = "TodoWrite", args = args)))
        assertEquals("1/2", ToolPresentation.secondary(tc(name = "TodoWrite", args = args, running = true)))
        assertEquals("1/2", ToolPresentation.secondary(tc(name = "update_plan", args = args.replace("todos", "steps"))))
        assertNull(ToolPresentation.secondary(tc(name = "TodoWrite", args = """{"todos":[]}""")))
    }

    @Test
    fun askNeverAutoExpands() {
        assertFalse(ToolPresentation.defaultExpanded(tc(name = "AskUserQuestion")))
        assertFalse(ToolPresentation.defaultExpanded(tc(name = "AskUserQuestion", running = true)))
        assertFalse(ToolPresentation.defaultExpanded(tc(name = "AskUserQuestion", error = true)))
    }

    @Test
    fun streamingPlaceholderNeedsConfirmedNonDeferredName() {
        assertFalse(ToolPresentation.showStreamingPlaceholder(null))
        assertFalse(ToolPresentation.showStreamingPlaceholder(""))
        assertFalse(ToolPresentation.showStreamingPlaceholder("DeferredToolCall"))
        assertTrue(ToolPresentation.showStreamingPlaceholder("Read"))
        assertTrue(ToolPresentation.showStreamingPlaceholder("TodoWrite"))
    }

    @Test
    fun sendMessageShowsSummaryAndTarget() {
        val sent = tc(
            name = "SendMessage",
            args = """{"to":"agent_1","summary":"检查构建","message":"请检查构建结果"}""",
        )
        assertEquals("消息", ToolPresentation.family(sent.name).label)
        assertEquals("已发送", ToolPresentation.kindLabel(sent))
        assertEquals("检查构建 → agent_1", ToolPresentation.summary(sent))
        val running = sent.copy(isRunning = true)
        assertEquals("发送中", ToolPresentation.kindLabel(running))
        val fallback = tc(
            name = "SendMessage",
            args = """{"to":"agent_2","summary":"  ","message":"第一行\n第二行"}""",
        )
        assertEquals("第一行 → agent_2", ToolPresentation.summary(fallback))
    }

    @Test
    fun editToolsExpandByDefaultWhenCompleted() {
        assertTrue(ToolPresentation.defaultExpanded(tc(name = "Edit")))
        assertTrue(ToolPresentation.defaultExpanded(tc(name = "ApplyPatch")))
        assertFalse(ToolPresentation.defaultExpanded(tc(name = "Bash")))
        assertTrue(ToolPresentation.defaultExpanded(tc(name = "Bash", running = true)))
        assertTrue(ToolPresentation.defaultExpanded(tc(name = "Bash", error = true)))
    }
}
