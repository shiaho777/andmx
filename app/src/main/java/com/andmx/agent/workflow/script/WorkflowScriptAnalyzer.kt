package com.andmx.agent.workflow.script

import android.content.Context
import com.andmx.agent.workflow.WorkflowWebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject
import org.json.JSONTokener

interface WorkflowScriptAnalyzer {
    suspend fun analyze(script: String): WorkflowAnalysis

    suspend fun compile(script: String): CompileOutcome

    suspend fun prepareSnippet(script: String): SnippetPreparation =
        throw WorkflowAnalyzerUnavailableException("snippet compilation is not available")
}

data class CompileOutcome(val ok: Boolean, val diagnostics: List<CompileDiagnostic>)

data class SnippetPreparation(
    val ok: Boolean,
    val diagnostics: List<CompileDiagnostic>,
    val lowered: String?,
)

class WorkflowAnalyzerUnavailableException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

class MemoizedWorkflowScriptAnalyzer(
    private val inner: WorkflowScriptAnalyzer,
) : WorkflowScriptAnalyzer {

    private val lock = Mutex()
    private var lastScript: String? = null
    private var lastResult: WorkflowAnalysis? = null

    override suspend fun analyze(script: String): WorkflowAnalysis = lock.withLock {
        val cached = lastResult
        if (cached != null && lastScript == script) return@withLock cached
        inner.analyze(script).also {
            lastScript = script
            lastResult = it
        }
    }

    override suspend fun compile(script: String): CompileOutcome = lock.withLock {
        val cached = lastResult
        val analysis = if (cached != null && lastScript == script) {
            cached
        } else {
            inner.analyze(script).also {
                lastScript = script
                lastResult = it
            }
        }
        CompileOutcome(ok = analysis.ok, diagnostics = analysis.diagnostics)
    }

    override suspend fun prepareSnippet(script: String): SnippetPreparation = inner.prepareSnippet(script)
}

class WebViewWorkflowScriptAnalyzer(
    private val context: Context,
    private val readyTimeoutMs: Long = READY_TIMEOUT_MS,
    private val analyzeTimeoutMs: Long = ANALYZE_TIMEOUT_MS,
) : WorkflowScriptAnalyzer {

    private val lock = Mutex()
    private var webView: WorkflowWebView? = null

    override suspend fun analyze(script: String): WorkflowAnalysis = lock.withLock {
        val root = call("prepare", script)
        WorkflowAnalysisCodec.decode(root)
    }

    override suspend fun prepareSnippet(script: String): SnippetPreparation = lock.withLock {
        WorkflowAnalysisCodec.decodeSnippet(call("prepareSnippet", script))
    }

    override suspend fun compile(script: String): CompileOutcome = lock.withLock {
        WorkflowAnalysisCodec.decodeCompileOutcome(call("compile", script))
    }

    /** 释放 WebView。长期持有会白占一个渲染进程，界面销毁时应当调用。 */
    suspend fun close() = withContext(Dispatchers.Main.immediate) {
        webView?.close()
        webView = null
    }

    private suspend fun call(method: String, script: String): JsonObject {
        val raw = evaluate(script = script, method = method)
            ?: throw WorkflowAnalyzerUnavailableException("分析器没有返回结果（$method 超时或 WebView 未就绪）")

        // evaluateJavascript 回传的是「返回值的 JSON 表示」；我们让 JS 侧返回一个字符串，
        // 所以这里先脱一层引号，再当成 JSON 文本解析。
        val text = runCatching { JSONTokener(raw).nextValue() }
            .getOrNull()
            ?.let { if (it is String) it else raw }
            ?: raw

        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw WorkflowAnalyzerUnavailableException("分析器返回的不是 JSON：${text.take(200)}")

        val error = root["__andmxError"] as? JsonObject
        if (error != null) {
            val message = (error["message"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                ?: "未知错误"
            throw WorkflowAnalyzerUnavailableException("分析器执行失败：$message")
        }
        return root
    }

    private suspend fun evaluate(script: String, method: String): String? =
        withTimeoutOrNull(analyzeTimeoutMs) {
            withContext(Dispatchers.Main.immediate) {
                val view = ensureReady()
                val quoted = JSONObject.quote(script)
                val js = """
                    (function(){
                      try { return JSON.stringify(__DWF.$method($quoted)); }
                      catch (e) {
                        return JSON.stringify({__andmxError:{
                          name:(e&&e.name)||'Error',
                          message:String((e&&e.message)||e),
                          stack:String((e&&e.stack)||'')
                        }});
                      }
                    })()
                """.trimIndent()
                view.evaluate(js)
            }
        }

    private suspend fun ensureReady(): WorkflowWebView {
        val page = webView?.takeUnless { it.closed } ?: createWebView().also { webView = it }
        if (page.ready) return page
        page.view.loadUrl(ASSET_URL)
        if (!awaitReady(page)) {
            if (page.closed) throw WorkflowAnalyzerUnavailableException("分析器 WebView 已释放")
            page.view.loadUrl(BLANK_URL)
            page.evaluate(readAnalyzerSource())
            if (!awaitReady(page)) {
                throw WorkflowAnalyzerUnavailableException("分析器未能在 ${readyTimeoutMs * 2}ms 内就绪")
            }
        }
        page.ready = true
        return page
    }

    /**
     * 轮询全局探针直到就绪。
     *
     * 不靠 `onPageFinished` 排序：4 MiB 脚本解析完才算真就绪，而 `onPageFinished` 会在那之前
     * 就触发。直接问 `typeof __DWF` 最快也最准。
     */
    private suspend fun awaitReady(view: WorkflowWebView): Boolean {
        val deadline = System.currentTimeMillis() + readyTimeoutMs
        while (System.currentTimeMillis() < deadline) {
            val probe = view.evaluate("typeof __DWF")
            if (view.closed) throw WorkflowAnalyzerUnavailableException("分析器 WebView 已释放")
            if (probe != null && probe.contains("object")) return true
            delay(POLL_INTERVAL_MS)
        }
        return false
    }

    private fun readAnalyzerSource(): String =
        context.assets.open(JS_ASSET).bufferedReader().use { it.readText() }

    private fun createWebView(): WorkflowWebView {
        requireAsset()
        return try {
            WorkflowWebView(context) { if (webView === it) webView = null }
        } catch (e: Throwable) {
            throw WorkflowAnalyzerUnavailableException("无法创建 WebView：${e.message}", e)
        }
    }

    private fun requireAsset() {
        for (asset in listOf(HTML_ASSET, JS_ASSET)) {
            val missing = runCatching { context.assets.open(asset).close() }.isFailure
            if (missing) {
                throw WorkflowAnalyzerUnavailableException(
                    "assets 里没有 $asset：先跑 `node tools/dwf-analyzer/build.mjs` 生成分析器",
                )
            }
        }
    }

    companion object {
        const val HTML_ASSET = "dwf/analyzer.html"
        const val JS_ASSET = "dwf/analyzer.js"
        const val ASSET_URL = "file:///android_asset/$HTML_ASSET"
        const val BLANK_URL = "about:blank"
        const val READY_TIMEOUT_MS = 15_000L
        const val ANALYZE_TIMEOUT_MS = 60_000L
        const val POLL_INTERVAL_MS = 20L
    }
}
