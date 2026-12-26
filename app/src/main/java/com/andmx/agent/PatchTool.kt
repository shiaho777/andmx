package com.andmx.agent

import android.content.Context
import com.andmx.diff.CodexPatchEngine
import com.andmx.diff.PatchEngine
import com.andmx.diff.FileEdit
import com.andmx.workspace.TrackedFiles
import com.andmx.workspace.ChangeTracker
import com.andmx.workspace.WorkspaceAccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class ApplyPatchTool(
    context: Context,
    private val conversationId: Long = 0L,
) : Tool {
    private val access = WorkspaceAccess(context)
    private val appContext = context.applicationContext

    override val name = "apply_patch"
    override val description =
        "对当前工作区中的文件应用补丁。支持 Codex freeform 与 unified diff。变更会进入 diff 审查。"
    override val risk = ToolRisk.WRITE
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("path") {
                put("type", "string")
                put("description", "目标文件路径 (unified diff 模式必填; freeform 模式可省略)")
            }
            putJsonObject("patch") {
                put("type", "string")
                put("description", "补丁文本。Codex freeform 或 unified diff 格式")
            }
        }
        putJsonArray("required") { add("patch") }
    }

    override suspend fun execute(args: JsonObject): ToolResult {
        val patch = args["patch"]?.jsonPrimitive?.content
            ?: return ToolResult("缺少参数 patch", isError = true)
        val path = args["path"]?.jsonPrimitive?.content
        val files = TrackedFiles(access)
        return try {
            val edits = if (CodexPatchEngine.isFreeform(patch)) {
                CodexPatchEngine.plan(patch, files::resolve, files::read)
            } else {
                val resolved = files.resolve(requireNotNull(path) { "unified diff 模式需要 path 参数" })
                val original = files.read(resolved)
                when (val result = PatchEngine.apply(original.orEmpty(), patch)) {
                    is PatchEngine.Result.Ok -> listOf(FileEdit(resolved, original, result.content))
                    is PatchEngine.Result.Fail -> error(result.reason)
                }
            }
            ChangeTracker.commit(conversationId, files, edits)
            edits.forEach { invalidateWorkspaceIndex(appContext, access, it.path) }
            ToolResult("已应用补丁: " + edits.joinToString { it.path })
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            ToolResult("应用补丁失败: ${failure.message}", isError = true)
        }
    }
}
