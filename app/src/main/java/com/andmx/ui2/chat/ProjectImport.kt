package com.andmx.ui2.chat

import com.andmx.ui2.theme.WorkbenchField
import com.andmx.ui2.theme.WorkbenchDialog
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.andmx.data.AndmxDatabase
import com.andmx.workspace.*
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlinx.coroutines.*
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.basic.MochiWavyProgressBar

internal class ProjectImport private constructor(
    private val owner: Long,
    private val project: String,
    private val worktree: String,
    private val remote: RemoteWorkspaceSpec?,
    private val pin: String?,
    private val root: String,
    val name: String,
    val size: Long,
    private val source: Uri,
) {
    val destination = if (remote == null) "$root/$name" else "${remote.workspaceUri.trimEnd('/')}/$name"

    companion object {
        private const val MAX = 128L * 1024 * 1024
        fun fileName(raw: String): String {
            require(raw == Delivery.relative(raw) && '/' !in raw && raw.toByteArray().size <= 255 &&
                raw.lowercase() != ".git") { "请使用项目根目录下的文件名" }
            return raw
        }

        suspend fun inspect(context: Context, owner: Long, uri: Uri, override: String): ProjectImport {
            val task = requireNotNull(AndmxDatabase.get(context).dao().getConversation(owner)) { "请先打开一个项目任务" }
            val manager = ProjectManager(context)
            require(manager.hostPath.value == task.project) { "请先打开此任务对应的项目" }
            val spec = manager.currentRemoteSpec()
            val tree = task.worktreePath.takeIf { it.isNotEmpty() }?.let { requireNotNull(LocalWorktree.restore(task.project, it)) }
            val root = if (manager.isRemote) {
                require(spec != null && tree == null && spec.workspaceUri == task.project && spec.remotePath.startsWith("/")) {
                    "请检查远端项目和绝对路径"
                }
                spec.remotePath
            } else (tree?.hostDirectory(context) ?: File(task.project)).canonicalPath
            val pin = spec?.let { requireNotNull(DeviceSsh.pin(context, it)) { "请先连接并核对主机指纹" } }
            val keys = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            val (name, size) = context.contentResolver.query(uri, keys, null, null, null)?.use {
                require(it.moveToFirst())
                val index = it.getColumnIndex(OpenableColumns.SIZE)
                val display = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                fileName(override.ifBlank { if (display < 0) "import.bin" else it.getString(display) ?: "import.bin" }) to
                    (if (index < 0 || it.isNull(index)) -1L else it.getLong(index))
            } ?: error("无法读取文件信息")
            require(size in 0..MAX) { "需要可确认大小且不超过 128 MiB 的文件" }
            return ProjectImport(owner, task.project, task.worktreePath, spec, pin, root, name, size, uri).also {
                it.checkTarget(context)
            }
        }
    }

    private fun guard() = "cd ${shellWord(root)} && test -w . && " +
        "test \"$(pwd -P)\" = ${shellWord(root.trimEnd('/').ifEmpty { "/" })} && p=${shellWord("./$name")} && " +
        "test ! -e \"\$p\" && test ! -L \"\$p\""

    private suspend fun checkTarget(context: Context) {
        if (remote == null) {
            val base = File(root)
            require(base.isDirectory && base.canonicalFile == base && base.canWrite()) { "目录已变化或不可写" }
            require(Files.notExists(File(base, name).toPath(), LinkOption.NOFOLLOW_LINKS)) { "文件已存在或无法确认，请改名" }
            require(base.usableSpace >= size) { "项目空间不足" }
        } else {
            val result = DeviceSsh.exec(context, remote, guard() +
                " && command -v cat >/dev/null && command -v wc >/dev/null" +
                " && (command -v python3 >/dev/null || ln --help 2>&1 | grep -q -- '-T')" +
                " && df -Pk . | awk 'END {if (NR < 2 || \$4 < ${(size + 1023) / 1024}) exit 1}'", timeoutMs = 12000)
            require(result.ok) { "远程预检失败，请检查连接、同名文件、空间和目录权限" }
        }
    }

    suspend fun transfer(context: Context) {
        val current = inspect(context, owner, source, name)
        require(current.project == project && current.worktree == worktree && current.remote == remote &&
            current.pin == pin && current.root == root && current.size == size) { "项目、主机或文件已变化，请重新预检" }
        currentCoroutineContext().ensureActive()
        val input = requireNotNull(context.contentResolver.openInputStream(source))
        input.use { src ->
            if (remote == null) {
                val file = File(root, name)
                val out = Files.newOutputStream(file.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                try {
                    out.use {
                        val buf = ByteArray(65536)
                        var count = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = src.read(buf)
                            if (n < 0) break
                            count += n
                            require(count <= size) { "文件大小已变化" }
                            it.write(buf, 0, n)
                        }
                        require(count == size) { "文件未完整读取" }
                    }
                } catch (t: Throwable) {
                    file.delete()
                    throw t
                }
            } else {
                val temp = ".andmx-incoming-${UUID.randomUUID()}"
                val cmd = guard() + " || exit 1\numask 077\nset -C\ntrap 'rm -f $temp' EXIT\n" +
                    "cat > $temp && test \"$(wc -c < $temp)\" -eq $size || exit 1\n" +
                    "if command -v python3 >/dev/null; then python3 -I -S -c 'import os,sys;os.link(*sys.argv[1:])' $temp \"\$p\"; " +
                    "else ln -T $temp \"\$p\"; fi"
                val channel = DeviceSsh.open(context, remote, cmd)
                try {
                    channel.setInputStream(object : java.io.FilterInputStream(src) {
                        var remaining = size + 1
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            if (remaining == 0L) return -1
                            val n = super.read(b, off, minOf(len.toLong(), remaining).toInt())
                            if (n > 0) remaining -= n
                            return n
                        }
                    })
                    runInterruptible { channel.connect(15000) }
                    val finished = withTimeoutOrNull(300000) { while (!channel.isClosed) delay(80); true }
                    check(finished == true && channel.exitStatus == 0) { "未确认远端写入，请检查目标后再操作" }
                } finally {
                    channel.disconnect()
                }
            }
        }
    }
}

@Composable
internal fun ProjectImportDialog(owner: Long, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf<Uri?>(null) }
    var name by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<ProjectImport?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    fun checkFile(source: Uri, rename: String) {
        busy = true
        status = "正在检查目标和空间…"
        preview = null
        scope.launch {
            try {
                val plan = withContext(Dispatchers.IO) { ProjectImport.inspect(context, owner, source, rename) }
                preview = plan
                name = plan.name
                status = "${plan.size} 字节\n${plan.destination}"
            } catch (e: Exception) {
                status = e.message ?: "无法检查文件"
            } finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null) {
            uri = selected
            name = ""
            checkFile(selected, "")
        }
    }
    WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = dismiss,
        title = { Text("放入项目") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("写入当前任务的项目根目录或独立工作树，最多 128 MiB。不会覆盖已有文件，也不会发送给模型。")
                if (!done) TextAction(enabled = !busy, onClick = { picker.launch(arrayOf("*/*")) }) { Text("选择文件") }
                if (uri != null && !done) WorkbenchField(name, {
                    name = it
                    preview = null
                    status = ""
                }, enabled = !busy, singleLine = true, label = { Text("目标文件名") })
                if (busy) MochiWavyProgressBar(progress = null)
                Text(status)
            }
        },
        confirmButton = {
            if (!done) TextAction(enabled = uri != null && !busy, onClick = {
                val plan = preview
                if (plan == null) checkFile(requireNotNull(uri), name)
                else scope.launch {
                    busy = true
                    status = "正在写入 ${plan.destination}，中断后请核对目标"
                    try {
                        withContext(Dispatchers.IO) { plan.transfer(context) }
                        done = true
                        status = "已写入 ${plan.destination}"
                    } catch (e: Exception) {
                        preview = null
                        status = "${e.message.orEmpty()}\n请核对 ${plan.destination}"
                    } finally { busy = false }
                }
            }) { Text(if (preview == null) "预检" else "确认写入") }
        },
        dismissButton = { TextAction(onClick = dismiss) { Text(if (done) "完成" else "取消") } },
    )
}
