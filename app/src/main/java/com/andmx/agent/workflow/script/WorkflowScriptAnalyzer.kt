package com.andmx.agent.workflow.script

import android.content.Context
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
    private var webView: WebView? = null
    private var ready = false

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
        webView?.destroy()
        webView = null
        ready = false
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
            ensureReady()
            withContext(Dispatchers.Main.immediate) {
                val view = webView
                    ?: throw WorkflowAnalyzerUnavailableException("分析器 WebView 已释放")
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
                view.evaluateJavascriptSuspend(js)
            }
        }

    private suspend fun ensureReady() {
        if (ready) return
        withContext(Dispatchers.Main.immediate) {
            if (ready) return@withContext
            val view = webView ?: createWebView().also { webView = it }
            if (ready) return@withContext

            // 首选：以 file:// 页面加载 assets 里的 analyzer.js——子资源由 WebView 自己取，
            // 不必把 4 MiB 源码经 JNI 灌一遍。
            view.loadUrl(ASSET_URL)
            if (awaitReady(view)) {
                ready = true
                return@withContext
            }

            // 兜底：个别 WebView 实现对 file:// 子资源很保守。直接把 bundle 注进 about:blank。
            // 慢一点，但把「某个厂商的 WebView 不认这条路」从致命故障降级成一次多余的重试。
            view.loadUrl(BLANK_URL)
            view.evaluateJavascriptSuspend(readAnalyzerSource())
            if (awaitReady(view)) {
                ready = true
                return@withContext
            }

            throw WorkflowAnalyzerUnavailableException(
                "分析器未能在 ${readyTimeoutMs * 2}ms 内就绪：$HTML_ASSET 与 ${JS_ASSET} 都在 assets 里，"
                    + "但 WebView 无法执行（是否停用了 Android System WebView？）",
            )
        }
    }

    /**
     * 轮询全局探针直到就绪。
     *
     * 不靠 `onPageFinished` 排序：4 MiB 脚本解析完才算真就绪，而 `onPageFinished` 会在那之前
     * 就触发。直接问 `typeof __DWF` 最快也最准。
     */
    private suspend fun awaitReady(view: WebView): Boolean {
        val deadline = System.currentTimeMillis() + readyTimeoutMs
        while (System.currentTimeMillis() < deadline) {
            val probe = view.evaluateJavascriptSuspend("typeof __DWF")
            if (probe != null && probe.contains("object")) return true
            delay(POLL_INTERVAL_MS)
        }
        return false
    }

    private fun readAnalyzerSource(): String =
        context.assets.open(JS_ASSET).bufferedReader().use { it.readText() }

    private fun createWebView(): WebView {
        requireAsset()
        return try {
            WebView(context.applicationContext).apply {
                settings.javaScriptEnabled = true
                // 页面与被加载的 analyzer.js 都在 assets 里，file:// 必须允许；
                // 跨源读、ContentProvider、网络三样都关掉，用户脚本没有出口。
                settings.allowFileAccess = true
                settings.allowContentAccess = false
                settings.allowFileAccessFromFileURLs = false
                settings.allowUniversalAccessFromFileURLs = false
                settings.blockNetworkLoads = true
                settings.domStorageEnabled = false
                settings.databaseEnabled = false
                settings.loadsImagesAutomatically = false
            }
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

/** `evaluateJavascript` 的回调收成挂起函数，好让超时能真正打断等待。 */
private suspend fun WebView.evaluateJavascriptSuspend(js: String): String? =
    suspendCancellableCoroutine { cont ->
        try {
            evaluateJavascript(js) { value ->
                if (cont.isActive) cont.resume(value)
            }
        } catch (e: Throwable) {
            if (cont.isActive) cont.resumeWithException(e)
        }
    }
