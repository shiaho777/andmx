package com.andmx.exec.alpine

import android.content.Context
import com.andmx.exec.ProcessSpec
import com.andmx.exec.files.GuestFs
import com.andmx.exec.policy.EnvScrubber
import com.andmx.workspace.LocalWorktree
import com.andmx.workspace.ProjectManager
import org.andmx.runtime.LinuxRuntime
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.WRITE
import java.util.Comparator
import java.util.UUID
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal class AlpineVm private constructor(private val context: Context) {
    private val runtime = LinuxRuntime(context)
    private var session: Session? = null
    private val idleExecutor = java.util.concurrent.ScheduledThreadPoolExecutor(1) { action ->
        Thread(action, "AndMX Alpine idle").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private var idleCheck: ScheduledFuture<*>? = null

    val isAvailable: Boolean get() = runtime.isAvailable

    fun workspace(): File? {
        LocalWorktree.current()?.let { return File(it.project) }
        val project = ProjectManager(context)
        return project.hostPath.value?.takeUnless { project.isRemote }?.let(::File)
    }

    @Synchronized
    fun start(
        spec: ProcessSpec,
        workspace: File?,
        network: Boolean? = null,
        rows: Int = 0,
        cols: Int = 0,
        progress: (String) -> Unit = {},
        explicitEnvironment: Boolean = false,
        requireActiveSession: Boolean = false,
    ): AlpineProcess {
        require(isAvailable) { "The built-in Alpine environment requires ARM64." }
        val project = workspace?.canonicalFile
        require(project == null || project.isDirectory) { "The selected workspace is unavailable." }

        val forceOffline = RuntimeRecovery.safe(context)
        val requestedNetwork = if (forceOffline) false else network
        val timing = AlpineStartup(context)
        var active = session
        if (requireActiveSession) {
            check(active != null && active.console.isAlive && active.project == project &&
                (requestedNetwork == null || active.network == requestedNetwork)) {
                "The selected workspace has no active Alpine session."
            }
        }
        if (active != null && (!active.console.isAlive || active.project != project ||
                requestedNetwork != null && active.network != requestedNetwork)) {
            check(!active.console.isAlive || active.processes.none { it.isAlive }) {
                "Close the active Alpine processes before switching workspace or network mode."
            }
            active.close()
            session = null
            active = null
        }
        if (active == null) {
            RuntimeRecovery.begin(context)
            active = try {
                boot(project, requestedNetwork ?: true, progress, timing)
            } catch (e: Exception) {
                RuntimeRecovery.failed(context, if (e is InterruptedException || e is kotlinx.coroutines.CancellationException) BootIssue.EXTERNAL
                    else BootIssue.classify(e.message.orEmpty()))
                throw e
            }
            RuntimeRecovery.success(context)
            session = active
        } else timing.reused()
        active.processes.removeAll { !it.isAlive }
        scheduleIdleCheck(active)
        val dir = File(active.control, UUID.randomUUID().toString().replace("-", ""))
        check(dir.mkdir()) { "Unable to create the Alpine command directory." }
        try {
            listOf("stdin", "stdout", "stderr", "stdin.closed", "cancel", "size").forEach { check(File(dir, it).createNewFile()) }
            File(dir, "request").writeText(JSONObject().apply {
                put("Argv", JSONArray(spec.argv))
                put("Directory", spec.workingDir ?: "/root")
                put("Env", JSONObject(if (explicitEnvironment) spec.env else EnvScrubber.scrub(spec.env)))
                put("Merge", spec.redirectErrorStream)
                put("Rows", rows)
                put("Cols", cols)
            }.toString())
            val process = AlpineProcess(dir, active.console, timing, rows > 0)
            active.processes += process
            timing.mark("dispatch")
            File(dir, "ready").createNewFile()
            return process
        } catch (failure: Exception) {
            removeProtocolDirectory(dir)
            throw failure
        }
    }

    @Synchronized fun checkOffline(): String {
        val active = session
        check(active == null || active.processes.none { it.isAlive }) { "请先停止正在运行的命令和后台任务" }
        active?.close()
        session = null
        try {
            val result = start(ProcessSpec(listOf("/bin/true")), null, network = false).use {
                if (!it.waitFor(20, TimeUnit.SECONDS)) {
                    it.destroy()
                    error("首条命令等待超时")
                }
                it.exitValue()
            }
            check(result == 0) { "首条命令退出码 $result" }
            return "离线引导和首条命令均成功"
        } finally {
            val offline = session
            session = null
            offline?.close()
        }
    }

    private fun scheduleIdleCheck(active: Session) {
        idleCheck?.cancel(false)
        idleCheck = idleExecutor.schedule({
            synchronized(this) {
                if (session === active) {
                    if (active.processes.any { it.isAlive }) scheduleIdleCheck(active)
                    else {
                        session = null
                        runCatching { active.close() }
                    }
                }
            }
        }, 45, TimeUnit.SECONDS)
    }

    private fun boot(project: File?, network: Boolean, progress: (String) -> Unit, timing: AlpineStartup): Session {
        val home = GuestFs(context).resolve("/root")
        check(home.isDirectory || home.mkdirs()) { "Unable to create the Alpine home directory." }
        val controlBase = File(context.cacheDir, "alpine-control").apply { mkdirs() }
        val control = Files.createTempDirectory(controlBase.toPath(), "vm-").toFile()
        try {
            timing.prepared(runtime.prepare { progress(it) })
            progress("Starting Alpine")
            val console = runtime.openConsole(network, control, home, project)
            timing.mark("spawn")
            val running = Session(project, network, control, console)
            val log = StringBuilder()
            thread(name = "AndMX Alpine console", isDaemon = true) {
                runCatching {
                    console.input().bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            synchronized(log) {
                                log.appendLine(line)
                                if (log.length > 4096) log.delete(0, log.length - 4096)
                            }
                        }
                    }
                }
            }
            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90)
                while (!Files.isRegularFile(File(control, "ready").toPath(), NOFOLLOW_LINKS)) {
                    if (!console.isAlive || System.nanoTime() >= deadline) {
                        val details = synchronized(log) { log.toString().trim() }
                        val reason = if (console.isAlive) "Alpine readiness timed out after 90 s"
                            else "Alpine exited before ready (exit ${console.waitFor()})"
                        throw IOException("$reason.${details.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()}")
                    }
                    Thread.sleep(15)
                }
                timing.report("ready")
                return running
            } catch (failure: Exception) {
                running.close()
                throw failure
            }
        } catch (failure: Exception) {
            timing.report("failed")
            removeProtocolDirectory(control)
            throw failure
        }
    }

    private class Session(
        val project: File?,
        val network: Boolean,
        val control: File,
        val console: LinuxRuntime.Console,
        val processes: MutableSet<AlpineProcess> = mutableSetOf(),
    ) {
        private val networkUpdates = if (network) observeAlpineNetwork(control) else null

        fun close() {
            networkUpdates?.cancel()
            runCatching {
                if (console.isAlive && File(control, "ready").isFile) {
                    File(control, "shutdown").createNewFile()
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                    while (console.isAlive && System.nanoTime() < deadline) Thread.sleep(35)
                }
            }
            try {
                console.close()
            } finally {
                removeProtocolDirectory(control)
            }
        }
    }

    companion object {
        private var instance: AlpineVm? = null

        @Synchronized
        fun get(context: Context): AlpineVm = instance ?: AlpineVm(context.applicationContext).also { instance = it }
    }
}

internal class AlpineProcess(
    private val directory: File,
    private val console: LinuxRuntime.Console,
    private val timing: AlpineStartup,
    private val interactive: Boolean,
) : Process(), AutoCloseable {
    private val measured = java.util.concurrent.atomic.AtomicBoolean()
    private fun markResponse(stage: String) {
        if (measured.compareAndSet(false, true)) timing.report(stage)
    }
    private val status = File(directory, "status").toPath()
    @Volatile private var closed = false
    @Volatile private var exitCode: Int? = null

    private val inputClosed = openOutput("stdin.closed")
    private val cancel = openOutput("cancel")
    private val size = Files.newByteChannel(File(directory, "size").toPath(), WRITE, NOFOLLOW_LINKS)
    private val stdin = object : FilterOutputStream(openOutput("stdin")) {
        @Synchronized
        override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)

        @Synchronized
        override fun close() {
            super.close()
            inputClosed.write(1)
            inputClosed.flush()
        }
    }
    private val stdout = outputFrom("stdout")
    private val stderr = outputFrom("stderr")

    override fun getInputStream(): InputStream = stdout
    override fun getErrorStream(): InputStream = stderr
    override fun getOutputStream(): OutputStream = stdin

    @Synchronized
    private fun completedCode(): Int? {
        exitCode?.let { return it }
        if (closed || !console.isAlive) return 137.also { exitCode = it }
        if (Files.isRegularFile(status, NOFOLLOW_LINKS)) {
            val code = Files.newInputStream(status, NOFOLLOW_LINKS).use { input ->
                val bytes = ByteArray(12)
                val size = input.read(bytes)
                if (size > 0) String(bytes, 0, size).toIntOrNull() else null
            } ?: 125
            exitCode = code
            markResponse("command")
        }
        return exitCode
    }

    override fun isAlive(): Boolean = completedCode() == null

    override fun exitValue(): Int = completedCode() ?: throw IllegalThreadStateException("Alpine command still running")

    override fun waitFor(): Int {
        var pause = 8L
        while (isAlive) {
            Thread.sleep(pause)
            pause = (pause * 2).coerceAtMost(35L)
        }
        return exitValue()
    }

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
        val end = System.nanoTime() + unit.toNanos(timeout)
        var pause = 8L
        while (isAlive && System.nanoTime() < end) {
            Thread.sleep(pause)
            pause = (pause * 2).coerceAtMost(35L)
        }
        return !isAlive
    }

    override fun destroy() {
        if (isAlive) runCatching { cancel.write(1); cancel.flush() }
    }

    override fun destroyForcibly(): Process = apply { destroy() }

    fun resize(rows: Int, cols: Int) {
        if (isAlive) runCatching {
            synchronized(size) {
                size.position(0)
                val bytes = java.nio.ByteBuffer.wrap(String.format(java.util.Locale.ROOT, "%05d %05d", rows, cols).toByteArray())
                while (bytes.hasRemaining()) size.write(bytes)
            }
        }
    }

    private fun openOutput(name: String): OutputStream =
        Files.newOutputStream(File(directory, name).toPath(), WRITE, NOFOLLOW_LINKS)

    private fun outputFrom(name: String): InputStream {
        val file = Files.newInputStream(File(directory, name).toPath(), NOFOLLOW_LINKS)
        return object : InputStream() {
            override fun read(): Int {
                val byte = ByteArray(1)
                return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 255
            }

            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                var pause = 8L
                while (!closed) {
                    val read = file.read(bytes, offset, length)
                    if (read >= 0) {
                        if (interactive && read > 0) markResponse("firstOutput")
                        return read
                    }
                    if (!isAlive) return file.read(bytes, offset, length)
                    Thread.sleep(pause)
                    pause = (pause * 2).coerceAtMost(35L)
                }
                return -1
            }

            override fun available(): Int = file.available()
            override fun close() = file.close()
        }
    }

    override fun close() {
        if (closed) return
        destroy()
        runCatching { waitFor(2, TimeUnit.SECONDS) }
        closed = true
        runCatching { stdin.close() }
        runCatching { stdout.close() }
        runCatching { stderr.close() }
        runCatching { inputClosed.close() }
        runCatching { cancel.close() }
        runCatching { size.close() }
        if (exitCode != null) removeProtocolDirectory(directory)
    }
}

private fun removeProtocolDirectory(directory: File) {
    runCatching {
        Files.walk(directory.toPath()).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}
