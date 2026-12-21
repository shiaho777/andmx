package com.andmx.term

import android.content.Context
import com.andmx.exec.ProcessSpec
import com.andmx.exec.alpine.AlpineProcess
import com.andmx.exec.alpine.AlpineVm
import com.andmx.workspace.WorkspaceAccess
import kotlinx.coroutines.runInterruptible
import com.andmx.workspace.DeviceSsh
import com.andmx.workspace.shellWord
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.RemoteWorkspaceSpec
import com.andmx.workspace.WorkspaceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

class TerminalSession(
    private val context: Context,
    private val worktree: com.andmx.workspace.LocalWorktree? = null,
    private val alpineNetwork: Boolean? = null,
    private val remote: RemoteWorkspaceSpec? = if (worktree == null) ProjectManager(context).currentRemoteSpec() else null,
    restoredId: String? = null,
) {
    val sessionId: String = restoredId ?: java.util.UUID.randomUUID().toString()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var buffer = TerminalEmulator(rows = 24, cols = 80)
    @Volatile private var channel: com.jcraft.jsch.ChannelExec? = null
    @Volatile private var remoteInput: java.io.OutputStream? = null
    @Volatile private var attached = restoredId != null
    @Volatile private var connecting = false
    @Volatile private var disposed = false
    private val fingerprint = remote?.let { DeviceSsh.pin(context, it) }
    private fun matchesWorkspace(): Boolean {
        val spec = remote ?: return true
        return fingerprint != null && DeviceSsh.pin(context, spec) == fingerprint &&
            ProjectManager(context).currentRemoteSpec() == spec
    }
    private val key get() = RemotePane.storageKey(remote?.workspaceUri.orEmpty(), fingerprint.orEmpty())
    private fun rememberTerminal(add: Boolean) {
        val prefs = context.getSharedPreferences("ssh_terminals", Context.MODE_PRIVATE)
        synchronized(TerminalSession::class.java) {
            if (disposed && add) return
            val ids = prefs.getStringSet(key, emptySet()).orEmpty()
            prefs.edit().putStringSet(key, if (add) ids + sessionId else ids - sessionId).apply()
        }
    }
    @Volatile private var alpineProcess: AlpineProcess? = null
    private var started = false

    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state

    var rows = 24
        private set
    var cols = 80
        private set

    data class SessionState(
        val revision: Long = 0,
        val running: Boolean = false,
        val reconnecting: Boolean = false,
        val ended: Boolean = false,
        val snapshot: String = "",
        val exitCode: Int? = null,
        val status: String = "",
        val screenText: String = "",
        val coloredLines: List<List<Pair<String, Int>>> = emptyList(),
        val styledLines: List<List<StyledSpan>> = emptyList(),
    )

    val screen: String get() = _state.value.screenText

    fun start() {
        if (started) return
        started = true
        scope.launch(worktree?.context() ?: kotlin.coroutines.EmptyCoroutineContext) {
            if (remote != null) {
                reconnect()
            } else {
                startAlpine()
            }
        }
    }

    private suspend fun startAlpine() {
        emit(status = "Starting Alpine")
        try {
            val vm = AlpineVm.get(context)
            val cwd = WorkspaceAccess(context).guestCwd()
            val terminal = runInterruptible {
                vm.start(
                    ProcessSpec(listOf("/bin/sh", "-il"), workingDir = cwd, redirectErrorStream = true),
                    workspace = vm.workspace(),
                    network = alpineNetwork,
                    rows = rows,
                    cols = cols,
                    progress = { emit(status = it) },
                ).also { alpineProcess = it }
            }
            terminal.resize(rows, cols)
            emit(running = true, status = "Alpine Linux")
            val input = InputStreamReader(terminal.inputStream, StandardCharsets.UTF_8)
            val buffer = CharArray(4096)
            while (true) {
                val count = runInterruptible { input.read(buffer) }
                if (count < 0) break
                feed(String(buffer, 0, count))
            }
            val code = terminal.exitValue()
            emit(running = false, exitCode = code, status = "Alpine exited ($code)")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val message = failure.message ?: "Alpine could not start"
            emit(running = false, exitCode = -1, status = message)
            feed(message + "\r\n")
        } finally {
            alpineProcess?.close()
            alpineProcess = null
        }
    }

    @Synchronized fun reconnect() {
        val spec = remote ?: return
        if (disposed || connecting || channel != null || _state.value.ended) return
        connecting = true
        _state.value = _state.value.copy(reconnecting = true, running = false)
        scope.launch {
            emit(running = false, status = "正在连接 ${spec.displayName}")
            try {
                check(matchesWorkspace()) { "项目或主机已变更，请返回原项目" }
                val name = RemotePane.target(sessionId)
                val path = shellWord(spec.remotePath)
                val health = com.andmx.workspace.RemoteHealth.inspect(context, spec)
                val hasTmux = health.tmux
                check(!attached || hasTmux) { "缺少 tmux，无法重新附着" }
                check(hasTmux || health.shell) { "主机没有可用的终端" }
                check(matchesWorkspace()) { "请返回原项目后重连" }
                if (attached && !restorePane(spec)) return@launch
                val command = when {
                    attached -> "exec tmux attach-session -t =$name"
                    hasTmux -> "cd $path || exit 72; exec tmux new-session -s $name"
                    else -> "cd $path || exit 72; exec \"\$SHELL\" -l"
                }
                val ch = DeviceSsh.open(context, spec, command)
                channel = ch
                ch.setPty(true)
                ch.setPtyType("xterm-256color", cols, rows, 0, 0)
                val input = InputStreamReader(ch.inputStream, StandardCharsets.UTF_8)
                val output = ch.outputStream
                ch.setErrStream(java.io.ByteArrayOutputStream())
                runInterruptible { ch.connect(15000) }
                if (hasTmux) {
                    attached = true
                    rememberTerminal(true)
                }
                val chars = CharArray(4096)
                if (hasTmux) {
                    val count = kotlinx.coroutines.withTimeoutOrNull(15000) { runInterruptible { input.read(chars) } }
                        ?: error("等待远端屏幕超时，可重新附着")
                    if (count < 0) {
                        if (restorePane(spec)) error("未能附着，请重新连接")
                        return@launch
                    }
                    synchronized(this@TerminalSession) {
                        buffer = TerminalEmulator(rows, cols)
                        feed(String(chars, 0, count))
                    }
                }
                check(!disposed && matchesWorkspace()) { "终端目标已变化" }
                remoteInput = output
                _state.value = _state.value.copy(reconnecting = false)
                emit(running = true, status = spec.displayName + if (hasTmux) " · tmux" else " · SSH 临时终端")
                while (true) {
                    val count = runInterruptible { input.read(chars) }
                    if (count < 0) break
                    feed(String(chars, 0, count))
                }
                remoteInput = null
                kotlinx.coroutines.withTimeoutOrNull(1000) { while (!ch.isClosed) kotlinx.coroutines.delay(25) }
                val code = ch.exitStatus
                if (code < 0) error("SSH 已断开")
                if (hasTmux) {
                    if (restorePane(spec)) error("远端会话已分离，可重新附着")
                } else {
                    emit(running = false, exitCode = code, status = "终端已退出 ($code)")
                    _state.value = _state.value.copy(ended = true)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                emit(running = false, status = com.andmx.data.DiagnosticText.clean(error.message ?: "SSH 连接中断"))
            } finally {
                remoteInput = null
                channel?.disconnect()
                channel = null
                synchronized(this@TerminalSession) {
                    connecting = false
                    _state.value = _state.value.copy(reconnecting = false, running = false)
                }
            }
        }
    }

    private suspend fun restorePane(spec: RemoteWorkspaceSpec): Boolean {
        val pane = RemotePane.read(DeviceSsh.exec(context, spec, RemotePane.snapshot(sessionId), timeoutMs = 10000))
        if (pane.text.isNotBlank()) _state.value = _state.value.copy(snapshot = pane.text)
        if (!pane.ended) return true
        rememberTerminal(false)
        val detail = pane.exit?.let { "退出码 $it" } ?: "主机未提供退出码"
        emit(running = false, exitCode = pane.exit, status = "远端会话已结束或已移除 · $detail")
        _state.value = _state.value.copy(ended = true)
        return false
    }

    fun write(text: String) {
        if (remote != null && (!_state.value.running || !matchesWorkspace())) return
        val output = alpineProcess?.outputStream ?: remoteInput ?: return
        scope.launch {
            runCatching {
                if (remote != null && (remoteInput !== output || !matchesWorkspace())) return@launch
                synchronized(output) {
                    output.write(text.toByteArray(StandardCharsets.UTF_8))
                    output.flush()
                }
            }
        }
    }

    @Synchronized fun resize(rows: Int, cols: Int) {
        this.rows = rows; this.cols = cols
        buffer.resize(rows, cols)
        channel?.setPtySize(cols, rows, 0, 0)
        alpineProcess?.resize(rows, cols)
    }

    @Synchronized private fun feed(s: String) {
        buffer.feed(s)
        _state.value = _state.value.copy(
            revision = buffer.revision,
            screenText = buffer.render(),
            coloredLines = buffer.renderColored(),
            styledLines = buffer.renderStyled()
        )
    }

    @Synchronized private fun emit(running: Boolean = _state.value.running, exitCode: Int? = _state.value.exitCode, status: String) {
        _state.value = _state.value.copy(
            running = running, exitCode = exitCode, status = status,
            revision = buffer.revision, screenText = buffer.render(),
            coloredLines = buffer.renderColored(),
            styledLines = buffer.renderStyled()
        )
    }

    @Synchronized fun destroy(retainRemote: Boolean = false) {
        disposed = true
        alpineProcess?.destroy()
        remoteInput = null
        channel?.disconnect()
        if (!retainRemote && remote != null && attached) rememberTerminal(false)
        scope.cancel()
    }
}
