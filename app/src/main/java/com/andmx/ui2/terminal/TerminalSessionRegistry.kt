package com.andmx.ui2.terminal

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import com.andmx.term.TerminalSession

/**
 * 进程级终端会话表。TerminalScreen 是浮层，关掉它不应该杀掉 PTY；
 * 会话活到进程结束，用户重新打开终端还能接上。
 */
object TerminalSessionRegistry : TerminalSessions() {
    private val remotes = mutableMapOf<String, TerminalSessions>()

    fun forRemote(spec: com.andmx.workspace.RemoteWorkspaceSpec): TerminalSessions {
        val old = remotes[spec.workspaceUri]
        if (old?.remote == spec) return old
        old?.detachAll()
        return TerminalSessions(remote = spec).also { remotes[spec.workspaceUri] = it }
    }

    private val worktrees = mutableMapOf<com.andmx.workspace.LocalWorktree, TerminalSessions>()

    fun forWorktree(worktree: com.andmx.workspace.LocalWorktree?): TerminalSessions =
        if (worktree == null) this else worktrees.getOrPut(worktree) { TerminalSessions(worktree) }
}

open class TerminalSessions(
    private val worktree: com.andmx.workspace.LocalWorktree? = null,
    internal val remote: com.andmx.workspace.RemoteWorkspaceSpec? = null,
) {
    private val _sessions = mutableStateListOf<TerminalSession>()
    val sessions: List<TerminalSession> get() = _sessions

    var activeIndex by mutableIntStateOf(0)

    fun ensureSession(context: Context) {
        if (_sessions.isEmpty() && remote != null) {
            val prefs = context.getSharedPreferences("ssh_terminals", Context.MODE_PRIVATE)
            val pin = com.andmx.workspace.DeviceSsh.pin(context, remote)
            if (pin == null) {
                newSession(context)
                return
            }
            val key = com.andmx.term.RemotePane.storageKey(remote.workspaceUri, pin)
            synchronized(TerminalSession::class.java) {
                val legacy = prefs.getStringSet(remote.workspaceUri, emptySet()).orEmpty()
                if (legacy.isNotEmpty()) {
                    val ids = prefs.getStringSet(key, emptySet()).orEmpty()
                    prefs.edit().putStringSet(key, ids + legacy).remove(remote.workspaceUri).apply()
                }
            }
            prefs.getStringSet(key, emptySet()).orEmpty()
                .filter { runCatching { com.andmx.term.RemotePane.target(it) }.isSuccess }
                .forEach { id ->
                    val session = TerminalSession(context.applicationContext, remote = remote, restoredId = id)
                    _sessions.add(session)
                    session.start()
                }
        }
        if (_sessions.isEmpty()) newSession(context)
    }

    fun newSession(context: Context, alpineNetwork: Boolean? = null): TerminalSession {
        val session = TerminalSession(context.applicationContext, worktree = worktree, alpineNetwork = alpineNetwork, remote = remote)
        _sessions.add(session)
        activeIndex = _sessions.lastIndex
        runCatching { session.start() }
        return session
    }

    fun close(index: Int) {
        if (index !in _sessions.indices) return
        val wasActive = index == activeIndex
        _sessions[index].destroy()
        _sessions.removeAt(index)
        activeIndex = when {
            _sessions.isEmpty() -> 0
            index < activeIndex -> (activeIndex - 1).coerceAtLeast(0)
            wasActive -> activeIndex.coerceAtMost(_sessions.lastIndex)
            else -> activeIndex.coerceAtMost(_sessions.lastIndex)
        }
    }

    internal fun detachAll() {
        _sessions.forEach { it.destroy(retainRemote = true) }
        _sessions.clear()
        activeIndex = 0
    }

    fun destroyAll() {
        _sessions.forEach { it.destroy() }
        _sessions.clear()
        activeIndex = 0
    }
}
