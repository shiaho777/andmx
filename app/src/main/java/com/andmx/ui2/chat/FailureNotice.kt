package com.andmx.ui2.chat

import com.andmx.ui2.theme.WorkbenchDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.andmx.data.DiagnosticText
import com.andmx.ui2.settings.SettingsPage
import com.andmx.ui2.theme.TextAction

internal enum class RecoveryAction(val label: String) {
    MODEL("模型设置"), ALPINE("启动诊断"), COMPACT("压缩上下文")
}

internal fun failureHint(raw: String): Pair<String, RecoveryAction?> {
    val text = raw.lowercase()
    fun has(vararg words: String) = words.any { it in text }
    return when {
        has("alpine", "qemu", "boot checksum", "虚拟磁盘") ->
            "Linux 环境启动异常，请检查磁盘和启动记录。" to RecoveryAction.ALPINE
        has("context_length", "context window", "maximum context", "上下文过长", "上下文超") ->
            "上下文过长。压缩历史后再发送。" to RecoveryAction.COMPACT
        has("401", "403", "unauthorized", "invalid_api_key", "api key", "未配置提供商") ->
            "请核对服务地址、密钥和模型访问权限。" to RecoveryAction.MODEL
        has("insufficient_quota", "quota exceeded", "余额不足", "402") ->
            "服务额度不足，请检查余额或切换提供商。" to RecoveryAction.MODEL
        has("429", "rate limit", "too many requests", "限流") ->
            "请求过于频繁，请按服务端提示稍后重试。" to null
        has("model_not_found", "unsupported model", "model does not exist", "模型不存在") ->
            "当前服务不支持此模型，请核对模型名称。" to RecoveryAction.MODEL
        has("timeout", "timed out", "unknownhost", "resolve host", "network", "连接超时") ->
            "连接中断。请检查网络与服务地址，重试前先确认任务是否已执行。" to RecoveryAction.MODEL
        else -> DiagnosticText.clean(raw).take(120) to null
    }
}

@Composable
internal fun FailureNotice(message: String, close: () -> Unit, settings: (SettingsPage) -> Unit, compact: () -> Unit) {
    var details by remember(message) { mutableStateOf(false) }
    val (hint, action) = remember(message) { failureHint(message) }
    Snackbar(Modifier.padding(8.dp), action = {
        TextAction(onClick = { details = true }) { Text("详情", color = MaterialTheme.colorScheme.inversePrimary) }
    }, dismissAction = {
        TextAction(onClick = close) { Text("关闭", color = MaterialTheme.colorScheme.inversePrimary) }
    }) { Text(hint) }
    if (details) WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = { details = false },
        title = { Text("诊断详情") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (hint != message) Text(hint, modifier = Modifier.padding(bottom = 12.dp))
                com.andmx.ui2.settings.pages.DiagnosticSections(remember(message) { DiagnosticText.clean(message).take(8000) })
            }
        },
        confirmButton = {
            if (action != null) TextAction(onClick = {
                details = false
                close()
                when (action) {
                    RecoveryAction.MODEL -> settings(SettingsPage.MODEL)
                    RecoveryAction.ALPINE -> settings(SettingsPage.WORKSPACE)
                    RecoveryAction.COMPACT -> compact()
                }
            }) { Text(action.label) }
        },
        dismissButton = { TextAction(onClick = { details = false }) { Text("返回") } },
    )
}
