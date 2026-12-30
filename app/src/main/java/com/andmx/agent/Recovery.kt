package com.andmx.agent

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.andmx.data.RecoveryRow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

internal suspend fun awaitConnection(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
    val ready = CompletableDeferred<Unit>()
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            ready.complete(Unit)
        }
    }
    return try {
        if (manager.activeNetwork != null) return true
        manager.registerDefaultNetworkCallback(callback)
        try {
            withTimeoutOrNull(20000) { ready.await() } != null
        } finally {
            runCatching { manager.unregisterNetworkCallback(callback) }
        }
    } catch (_: SecurityException) {
        false
    }
}

internal class ReplayGuard(rows: List<RecoveryRow>, private val uncertain: Set<String>) {
    private val completed = rows.filter { it.role == "tool" && !it.toolError }.groupBy { it.toolName }

    fun blocked(name: String, raw: String): String? {
        if (name in uncertain || "*" in uncertain) return "上次 $name 的执行结果未知。请核对现场，另发新任务才能重试。"
        val previous = completed[name] ?: return null
        val actual = DeviceInputPrivacy.preview(name, raw)
        val parsed = runCatching { Json.parseToJsonElement(actual) }.getOrNull()
        val match = previous.firstOrNull { row ->
            actual == row.toolArgs || parsed != null && runCatching { Json.parseToJsonElement(row.toolArgs) }.getOrNull() == parsed
        } ?: return null
        if (match.id == 0L) return "网络中断前已请求 $name，未重复执行，请核对现有结果。"
        return "已完成，未重复执行 $name。请核对消息 #${match.id} 的结果。"
    }
}
