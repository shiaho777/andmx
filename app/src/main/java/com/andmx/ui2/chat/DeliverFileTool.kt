package com.andmx.ui2.chat

import android.content.Context
import com.andmx.agent.Tool
import com.andmx.agent.ToolResult
import com.andmx.agent.ToolRisk
import com.andmx.data.ConversationEntity
import com.andmx.data.ConversationRepository
import com.andmx.workspace.DeviceSsh
import com.andmx.workspace.shellWord
import com.andmx.workspace.LocalWorktree
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.WorkspaceAccess
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class Delivery(
    val path: String,
    val purpose: String,
    val project: String,
    val worktree: String,
    val source: String = "",
    val turn: String = "",
) {
    fun encode() = Json.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String) = runCatching { Json.decodeFromString(serializer(), text) }.getOrNull()
        fun relative(path: String): String {
            val value = path.trim().removePrefix("./")
            require(value.length in 1..1024 && value.none { it.isISOControl() || it == '\\' } &&
                value.split('/').none { it in listOf("", ".", "..", "~") }) { "请使用项目内的相对路径" }
            return value
        }

        fun verify(root: File, relative: String) {
            require(Delivery.relative(relative) == relative)
            val base = root.canonicalFile
            val file = File(base, relative)
            require(file.canonicalFile == file && file.isFile) { "文件已移走、不可访问或经过符号链接" }
        }
    }

    private fun remoteCheck(cwd: String, name: String) =
        "cd ${shellWord(cwd)} && p=${shellWord("./$name")} && test -f \"\$p\" && " +
            "test \"$(realpath \"\$p\")\" = \"$(pwd -P)/\"${shellWord(name)}"

    suspend fun save(context: Context, task: ConversationEntity, uri: android.net.Uri) {
        val checked = resolve(context, task)
        val manager = ProjectManager(context)
        val remote = manager.currentRemoteSpec()
        val resolver = context.contentResolver
        if (remote == null) {
            val file = requireNotNull(WorkspaceAccess(context).hostFile(checked))
            require(project == (manager.hostPath.value ?: manager.guestMountPath))
            file.inputStream().use { src ->
                requireNotNull(resolver.openOutputStream(uri, "wt")).use { dst ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = src.read(buffer)
                        if (n < 0) break
                        dst.write(buffer, 0, n)
                    }
                }
            }
        } else {
            require(remote.workspaceUri == project)
            val cmd = remoteCheck(remote.remotePath, relative(path)) + " && cat \"\$p\""
            val channel = DeviceSsh.open(context, remote, cmd)
            try {
                requireNotNull(resolver.openOutputStream(uri, "wt")).use { dst ->
                    channel.setOutputStream(dst, true)
                    runInterruptible { channel.connect(15000) }
                    withTimeout(300000) { while (!channel.isClosed) delay(80) }
                    check(channel.exitStatus == 0) { "远端传输未完成" }
                }
            } finally {
                channel.disconnect()
            }
        }
    }

    suspend fun resolve(context: Context, task: ConversationEntity): String {
        val manager = ProjectManager(context)
        require(task.project == project && task.worktreePath == worktree &&
            project == (manager.hostPath.value ?: manager.guestMountPath)) { "请先切换至交付时的项目" }
        val tree = if (worktree.isBlank()) null else requireNotNull(LocalWorktree.restore(project, worktree))
        val workspace = WorkspaceAccess(context)
        val cwd = tree?.path ?: workspace.guestCwd()
        val name = relative(path)
        val full = "${cwd.trimEnd('/')}/$name"
        if (workspace.isRemote) {
            require(cwd.startsWith("/")) { "请为 SSH 项目设置绝对路径" }
            val test = remoteCheck(cwd, name)
            require(workspace.executeShell(test, timeoutMs = 10000).ok) { "无法确认远程文件仍位于该项目内" }
        } else {
            val root = tree?.hostDirectory(context) ?: requireNotNull(workspace.hostFile(cwd))
            verify(root, name)
            require(workspace.hostFile(full)?.canonicalFile == File(root.canonicalFile, name))
        }
        return full
    }
}

internal class DeliverFileTool(private val context: Context, private val id: Long) : Tool {
    override val name = "deliver_file"
    override val description = "Register a final project file (APK, report, etc.) for the user. Use a project-relative path and short purpose. Only successful turns publish files. No upload."
    override val risk = ToolRisk.READ
    override val parameters = Json.parseToJsonElement(
        """{"type":"object","properties":{"path":{"type":"string"},"purpose":{"type":"string"}},"required":["path","purpose"],"additionalProperties":false}"""
    ).jsonObject

    override suspend fun execute(args: JsonObject) = withContext(Dispatchers.IO) {
        try {
            val task = requireNotNull(ConversationRepository(context).conversation(id))
            require(task.worktreePath == LocalWorktree.current()?.path.orEmpty())
            val purpose = args["purpose"]?.jsonPrimitive?.content.orEmpty().trim()
            require(purpose.length in 1..240) { "请填写简短的文件用途" }
            val result = Delivery(Delivery.relative(args["path"]?.jsonPrimitive?.content.orEmpty()), purpose, task.project, task.worktreePath)
            result.resolve(context, task)
            ToolResult(result.encode())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult(e.message ?: "无法登记该项目文件", isError = true)
        }
    }
}
