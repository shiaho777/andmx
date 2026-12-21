package com.andmx.workspace

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*

internal data class RemoteHealth(
    val checking: Boolean = true,
    val failure: String? = null,
    val files: Boolean = false,
    val upload: Boolean = false,
    val export: Boolean = false,
    val shell: Boolean = false,
    val tmux: Boolean = false,
    val python: Boolean = false,
    val elapsedMs: Long = 0,
) {
    fun summary(): String {
        if (checking) return "正在检查 SSH 连接与项目能力…"
        failure?.let { return it }
        fun flag(available: Boolean) = if (available) "可用" else "不可用"
        return listOf("读取${flag(files)}", "写入${flag(upload)}", "导出${flag(export)}",
            if (tmux) "tmux 可恢复" else if (shell) "临时终端" else "终端不可用",
            "Python 3 ${flag(python)}", "$elapsedMs ms").joinToString(" · ")
    }

    companion object {
        fun parse(output: String, elapsed: Long): RemoteHealth {
            val flags = output.lineSequence().map { it.trim() }.filter { it.startsWith("ANDMX_CAP:") }
                .map { it.substringAfter(':') }.toSet()
            require("workspace" in flags) { "无法确认当前 SSH 项目" }
            return RemoteHealth(false, files = "files" in flags, upload = "upload" in flags,
                export = "export" in flags, shell = "shell" in flags, tmux = "tmux" in flags,
                python = "python" in flags, elapsedMs = elapsed)
        }

        suspend fun inspect(ctx: Context, spec: RemoteWorkspaceSpec): RemoteHealth {
            val pin = requireNotNull(DeviceSsh.pin(ctx, spec)) { "请先连接并核对主机指纹" }
            require(spec.remotePath.startsWith('/')) { "请设置绝对目录" }
            val command = """
                cd ${shellWord(spec.remotePath)} || exit 72
                echo ANDMX_CAP:workspace
                test -r . && command -v ls >/dev/null && command -v cat >/dev/null && echo ANDMX_CAP:files
                test -r . && command -v realpath >/dev/null && command -v cat >/dev/null && echo ANDMX_CAP:export
                test -x "${'$'}SHELL" && echo ANDMX_CAP:shell
                command -v tmux >/dev/null && echo ANDMX_CAP:tmux
                command -v python3 >/dev/null && echo ANDMX_CAP:python
                test -w . && command -v wc >/dev/null && command -v cat >/dev/null && (command -v python3 >/dev/null || ln --help 2>&1 | grep -q -- '-T') && echo ANDMX_CAP:upload
                exit 0
            """.trimIndent()
            val result = DeviceSsh.exec(ctx, spec, command, timeoutMs = 10000)
            check(DeviceSsh.pin(ctx, spec) == pin) { "主机指纹已变化，请重新确认" }
            check(result.ok) { if (result.exitCode == 72) "SSH 项目目录不可用" else "SSH 连接不可用，请重新检查" }
            return parse(result.stdout, result.durationMs)
        }
    }
}

@Composable
internal fun remoteHealth(spec: RemoteWorkspaceSpec, retry: Int = 0): RemoteHealth {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var state by remember(spec, retry) { mutableStateOf(RemoteHealth()) }
    LaunchedEffect(spec, retry, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            callbackFlow {
                val service = context.getSystemService(ConnectivityManager::class.java)
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { trySend(Unit) }
                    override fun onLost(network: Network) { trySend(Unit) }
                }
                val registered = runCatching { service.registerDefaultNetworkCallback(callback) }.isSuccess
                trySend(Unit)
                awaitClose { if (registered) service.unregisterNetworkCallback(callback) }
            }.conflate().collectLatest {
                state = RemoteHealth()
                delay(150)
                val health = try {
                    RemoteHealth.inspect(context, spec)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    RemoteHealth(false, failure = com.andmx.data.DiagnosticText.clean(e.message ?: "SSH 探测失败").take(160))
                }
                ensureActive()
                if (ProjectManager(context).currentRemoteSpec() == spec) state = health
            }
        }
    }
    return state
}
