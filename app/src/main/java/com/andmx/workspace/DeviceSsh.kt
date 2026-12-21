package com.andmx.workspace

import android.content.Context
import com.andmx.exec.ProcessResult
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

data class HostProof(val endpoint: String, val algorithm: String, val fingerprint: String)

internal class UnknownHostKey(val proof: HostProof) : Exception("请从主机管理员处核对 SSH 指纹后再连接")

internal val RemoteWorkspaceSpec.endpoint get() = "[${host.lowercase()}]:$port"

internal class HostCheck(private val endpoint: String, private val pin: String?) : HostKeyRepository {
    var candidate: HostProof? = null
    override fun check(host: String, key: ByteArray): Int {
        val digest = MessageDigest.getInstance("SHA-256").digest(key)
        val fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
        candidate = HostProof(endpoint, HostKey(host, key).type, fingerprint)
        return when (pin) {
            null -> HostKeyRepository.NOT_INCLUDED
            fingerprint -> HostKeyRepository.OK
            else -> HostKeyRepository.CHANGED
        }
    }
    override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
    override fun remove(host: String?, type: String?) = Unit
    override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
    override fun getKnownHostsRepositoryID() = "AndMX"
    override fun getHostKey() = emptyArray<HostKey>()
    override fun getHostKey(host: String?, type: String?) = emptyArray<HostKey>()
}

internal object DeviceSsh {
    private class Link(val spec: RemoteWorkspaceSpec, val session: Session, val fingerprint: String)
    private val links = ConcurrentHashMap<String, Link>()
    private val locks = ConcurrentHashMap<String, Any>()
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ssh_host_keys", Context.MODE_PRIVATE)

    fun pin(ctx: Context, spec: RemoteWorkspaceSpec) = prefs(ctx).getString(spec.endpoint, null)

    @Synchronized fun trust(ctx: Context, spec: RemoteWorkspaceSpec, proof: HostProof) {
        require(proof.endpoint == spec.endpoint)
        if (pin(ctx, spec) != null) return
        check(prefs(ctx).edit().putString(spec.endpoint, proof.fingerprint).commit())
    }

    fun close(id: String) {
        links.remove(id)?.session?.disconnect()
    }

    private fun connect(ctx: Context, spec: RemoteWorkspaceSpec): Session = synchronized(locks.getOrPut(spec.id) { Any() }) {
        require(spec.port in 1..65535 && spec.host.isNotBlank() && spec.username.isNotBlank())
        val pin = pin(ctx, spec)
        val old = links[spec.id]
        if (pin != null && old != null && pin == old.fingerprint && old.session.isConnected && old.spec.copy(
                lastConnectedAt = spec.lastConnectedAt, label = spec.label, remotePath = spec.remotePath,
            ) == spec) return@synchronized old.session
        close(spec.id)
        val check = HostCheck(spec.endpoint, pin)
        val ssh = JSch()
        ssh.hostKeyRepository = check
        val password = spec.authMethod == SshAuthMethod.PASSWORD.name
        if (!password && pin != null) {
            val path = spec.privateKeyPath.ifBlank {
                SshAuthSupport.discoverPrivateKey(listOf(
                    File(ctx.filesDir, ".ssh"), File(ctx.filesDir, "rootfs/root/.ssh"),
                    File(System.getProperty("user.home").orEmpty(), ".ssh"),
                )) ?: error("未找到 SSH 私钥")
            }
            ssh.addIdentity(path, spec.passphrase.takeIf { it.isNotEmpty() }?.toByteArray())
        }
        val session = ssh.getSession(spec.username, spec.host, spec.port)
        session.setConfig("StrictHostKeyChecking", "yes")
        session.setConfig("PreferredAuthentications", if (password) "password" else "publickey")
        if (password && pin != null) session.setPassword(spec.password)
        session.serverAliveInterval = 15000
        session.serverAliveCountMax = 2
        try {
            session.connect(15000)
            check(pin != null && check.candidate?.fingerprint == pin)
        } catch (error: Exception) {
            session.disconnect()
            val proof = check.candidate
            if (proof != null && pin == null) throw UnknownHostKey(proof)
            if (proof != null && proof.fingerprint != pin) error("SSH 主机指纹已变化，已阻止连接。请向管理员核实。")
            throw error
        }
        links[spec.id] = Link(spec, session, requireNotNull(pin))
        session
    }

    suspend fun open(ctx: Context, spec: RemoteWorkspaceSpec, command: String): ChannelExec =
        runInterruptible(Dispatchers.IO) {
            val session = connect(ctx, spec)
            (session.openChannel("exec") as ChannelExec).apply { setCommand(command) }
        }

    suspend fun exec(
        ctx: Context, spec: RemoteWorkspaceSpec, command: String, stdin: String? = null,
        timeoutMs: Long = 30000, merge: Boolean = false,
    ): ProcessResult = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        val channel = open(ctx, spec, command)
        val out = LimitedOutput()
        val err = LimitedOutput()
        try {
            channel.setInputStream(ByteArrayInputStream(stdin.orEmpty().toByteArray()))
            channel.setOutputStream(out)
            channel.setErrStream(if (merge) out else err)
            runInterruptible { channel.connect(15000) }
            while (!channel.isClosed && System.nanoTime() - start < timeoutMs * 1000000) delay(35)
            val failure = when {
                !channel.isClosed -> "SSH 等待超时，请先核对远端状态"
                out.overflow || err.overflow -> "SSH 输出超出限制"
                channel.exitStatus < 0 -> "SSH 已断开，请核对远端状态"
                else -> null
            }
            ProcessResult(if (failure == null) channel.exitStatus else -1, out.toString("UTF-8"),
                err.toString("UTF-8"), (System.nanoTime() - start) / 1000000, failure)
        } finally {
            channel.disconnect()
        }
    }

    private class LimitedOutput : ByteArrayOutputStream() {
        @Volatile var overflow = false
        @Synchronized override fun write(b: ByteArray, off: Int, len: Int) {
            if (size() + len > 16 * 1024 * 1024) overflow = true
            else if (!overflow) super.write(b, off, len)
        }
    }
}

internal fun shellWord(value: String) = "'" + value.replace("'", "'\\''") + "'"
