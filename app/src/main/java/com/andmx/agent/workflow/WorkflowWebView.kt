package com.andmx.agent.workflow

import android.content.Context
import android.util.Log
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class WorkflowWebView(context: Context, onExit: (WorkflowWebView) -> Unit) {
    private val pending = mutableSetOf<CompletableDeferred<String?>>()
    var ready = false
    @Volatile var closed = false
        private set
    val view = WebView(context.applicationContext).apply {
        webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (!closed) {
                    Log.e("AndMXWorkflow", "Renderer exited: crashed=${detail.didCrash()}, priority=${detail.rendererPriorityAtExit()}")
                    close()
                    onExit(this@WorkflowWebView)
                }
                return true
            }
        }
        settings.javaScriptEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = false
        settings.allowFileAccessFromFileURLs = false
        settings.allowUniversalAccessFromFileURLs = false
        settings.blockNetworkLoads = true
        settings.domStorageEnabled = false
        settings.databaseEnabled = false
        settings.loadsImagesAutomatically = false
    }

    suspend fun evaluate(script: String): String? = withContext(Dispatchers.Main.immediate) {
        if (closed) return@withContext null
        val result = CompletableDeferred<String?>()
        pending += result
        try {
            view.evaluateJavascript(script) { result.complete(it) }
            result.await()
        } finally {
            pending -= result
        }
    }

    fun send(script: String) {
        if (!closed) view.evaluateJavascript(script, null)
    }

    fun close() {
        if (closed) return
        closed = true
        ready = false
        view.destroy()
        pending.toList().forEach { it.complete(null) }
    }
}
