package com.andmx.agent

import kotlinx.coroutines.CoroutineDispatcher
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import android.content.Context
import com.andmx.data.DiagnosticText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 模型调用轨迹：逐次 LLM 调用的可回放记录。
 *
 * 把每次调用落盘 model-io 并在查看器展示来源、token、结束原因与
 * 输入/输出原文；AndMX 在会话进程内保存最近 [MAX_CALLS] 条（环形淘汰），
 * 并异步镜像到 `files/model-traces.json`，进程重启后仍能查看。
 */
object ModelCallTrace {

    enum class Source(val label: String) {
        MAIN("主会话"),
        SESSION_TITLE("标题生成"),
        COMPACT("上下文压缩"),
        SUBAGENT("子智能体"),
        GOAL_VERIFY("目标验证"),
        MEMORY("记忆抽取"),
        WEB_FETCH("网页摘要"),
        WORKFLOW("工作流"),
        SIDE("临时提问"),
        UNKNOWN("未知来源"),
    }

    enum class Finish(val label: String) {
        ERROR("请求失败"),
        STOP("正常结束"),
        TOOL_CALLS("工具调用"),
        LENGTH("达到长度限制"),
        CONTENT_FILTER("内容过滤"),
    }

    @Serializable
    data class Call(
        val seq: Long,
        val atMs: Long,
        val source: Source,
        val model: String,
        val inputTokens: Int,
        val cachedInputTokens: Int,
        val outputTokens: Int,
        val finish: Finish,
        val inputPreview: String,
        val outputPreview: String,
        val durationMs: Long,
        val attempts: Int = 1,
        val omitted: Int = 0,
        val firstMs: Long = 0,
    ) {
        val totalTokens: Int get() = inputTokens + outputTokens
    }

    const val MAX_CALLS = 50
    const val PREVIEW_CHARS = 2_000

    internal val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val defaultStore = Store()

    val calls: kotlinx.coroutines.flow.StateFlow<List<Call>> = defaultStore.calls

    fun install(context: Context) {
        defaultStore.install(File(context.applicationContext.filesDir, TRACE_FILE))
    }

    fun record(
        source: Source,
        model: String,
        inputTokens: Int,
        cachedInputTokens: Int,
        outputTokens: Int,
        finish: Finish,
        inputPreview: String,
        outputPreview: String,
        durationMs: Long,
        atMs: Long = System.currentTimeMillis(),
        attempts: Int = 1,
        omitted: Int = 0,
        firstMs: Long = 0,
    ): Call = defaultStore.record(
        source, model, inputTokens, cachedInputTokens, outputTokens, finish,
        inputPreview, outputPreview, durationMs, atMs, attempts, omitted, firstMs,
    )

    fun clear() = defaultStore.clear()

    fun summary(): Pair<Int, Int> = defaultStore.summary()

    @androidx.annotation.VisibleForTesting
    fun installFile(file: File) = defaultStore.install(file)

    @androidx.annotation.VisibleForTesting
    suspend fun flush() = defaultStore.flush()

    @androidx.annotation.VisibleForTesting
    fun resetInMemory() = defaultStore.resetInMemory()

    @androidx.annotation.VisibleForTesting
    fun resetForTests(context: Context) {
        defaultStore.resetInMemory()
        File(context.applicationContext.filesDir, TRACE_FILE).delete()
    }

    /**
     * Independent trace store. The singleton uses one instance; tests create
     * their own with a unique file so unrelated test classes cannot race on
     * the process-wide object.
     */
    internal class Store(dispatcher: CoroutineDispatcher = Dispatchers.IO) {
        private class Snapshot(val file: File, val calls: List<Call>)

        private val _calls = kotlinx.coroutines.flow.MutableStateFlow<List<Call>>(emptyList())
        val calls: kotlinx.coroutines.flow.StateFlow<List<Call>> = _calls

        private val ioScope = CoroutineScope(SupervisorJob() + dispatcher)
        private val writeMutex = Mutex()
        private var traceFile: File? = null
        private var pending: Snapshot? = null
        private var seqCounter = 0L

        fun install(file: File) {
            synchronized(this) {
                traceFile = file
                val loaded = runCatching {
                    if (file.isFile) codec.decodeFromString<List<Call>>(file.readText()) else emptyList()
                }.getOrDefault(emptyList())
                _calls.value = loaded.takeLast(MAX_CALLS).map {
                    it.copy(inputPreview = DiagnosticText.clean(it.inputPreview), outputPreview = DiagnosticText.clean(it.outputPreview))
                }
                seqCounter = loaded.maxOfOrNull { it.seq } ?: 0L
                pending = null
                if (loaded != _calls.value) scheduleWrite()
            }
        }

        fun record(
            source: Source,
            model: String,
            inputTokens: Int,
            cachedInputTokens: Int,
            outputTokens: Int,
            finish: Finish,
            inputPreview: String,
            outputPreview: String,
            durationMs: Long,
            atMs: Long = System.currentTimeMillis(),
            attempts: Int = 1,
            omitted: Int = 0,
            firstMs: Long = 0,
        ): Call = synchronized(this) {
            val call = Call(
                seq = ++seqCounter,
                atMs = atMs,
                source = source,
                model = model,
                inputTokens = inputTokens,
                cachedInputTokens = cachedInputTokens,
                outputTokens = outputTokens,
                finish = finish,
                inputPreview = DiagnosticText.clean(inputPreview.take(PREVIEW_CHARS * 2)).take(PREVIEW_CHARS),
                outputPreview = DiagnosticText.clean(outputPreview.take(PREVIEW_CHARS * 2)).take(PREVIEW_CHARS),
                durationMs = durationMs,
                attempts = attempts, omitted = omitted, firstMs = firstMs,
            )
            val next = (_calls.value + call).takeLast(MAX_CALLS)
            _calls.value = next
            scheduleWrite()
            call
        }

        fun clear() {
            synchronized(this) {
                _calls.value = emptyList()
                scheduleWrite()
            }
        }

        private fun scheduleWrite() {
            val file = traceFile ?: return
            pending = Snapshot(file, _calls.value)
            ioScope.launch { persist() }
        }

        fun summary(): Pair<Int, Int> {
            val list = _calls.value
            return list.size to list.sumOf { it.totalTokens }
        }

        suspend fun flush() = persist()

        fun resetInMemory() {
            synchronized(this) {
                traceFile = null
                pending = null
                _calls.value = emptyList()
                seqCounter = 0L
            }
        }

        private suspend fun persist() {
            writeMutex.withLock {
                while (true) {
                    val snapshot = synchronized(this) { pending } ?: return
                    val file = snapshot.file
                    val directory = file.absoluteFile.parentFile ?: return
                    runCatching {
                        directory.mkdirs()
                        val temp = File.createTempFile("model-traces-", ".tmp", directory)
                        try {
                            temp.writeText(codec.encodeToString(snapshot.calls))
                            synchronized(this) {
                                if (pending === snapshot) {
                                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                                    pending = null
                                }
                            }
                        } finally {
                            temp.delete()
                        }
                    }.getOrElse { return }
                }
            }
        }
    }

    private const val TRACE_FILE = "model-traces.json"
}
