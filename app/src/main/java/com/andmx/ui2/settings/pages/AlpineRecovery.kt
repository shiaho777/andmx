package com.andmx.ui2.settings.pages

import com.andmx.ui2.theme.WorkbenchDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.agent.ext.ExtensionHost
import com.andmx.exec.alpine.*
import com.andmx.ui2.settings.tr
import org.andmx.runtime.LinuxRuntime
import kotlinx.coroutines.*
import com.andmx.ui2.theme.OutlinedAction
import com.andmx.ui2.theme.TextAction
import com.andmx.ui2.theme.TonalAction
import ui.feice.mochi.basic.MochiWavyProgressBar

@Composable
internal fun AlpineRecoverySection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recovery = RuntimeRecovery
    var open by remember { mutableStateOf(false) }
    var safe by remember { mutableStateOf(recovery.safe(context)) }
    var disabled by remember { mutableStateOf(recovery.isolated(context)) }
    var plugins by remember { mutableStateOf(emptyList<PluginSwitch>()) }
    var saved by remember { mutableStateOf(recovery.snapshot(context)) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var preflight by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    fun run(action: suspend () -> String) {
        busy = true
        scope.launch {
            try {
                status = withContext(Dispatchers.IO) { action() }
                plugins = recovery.plugins(context)
                safe = recovery.safe(context)
                saved = recovery.snapshot(context)
                disabled = recovery.isolated(context)
            } catch (e: Exception) {
                ensureActive()
                status = recovery.issue(context)?.advice ?: "操作未完成，请关闭活动命令并检查剩余空间。"
                safe = recovery.safe(context)
            } finally {
                busy = false
            }
        }
    }
    fun change(enabled: Boolean, excluded: Set<String>) {
        run {
            recovery.configure(context, enabled, excluded)
            ExtensionHost.disposeAll()
            "新会话使用新配置。请重新启动应用以释放已加载的工具。"
        }
    }
    OutlinedAction(onClick = { open = true; preflight = ""; run { "" } }) { Text(tr(if (safe) "Alpine · 安全模式已开启" else "Alpine 启动与救援")) }
    if (!open) return
    WorkbenchDialog(onDismissRequest = { if (!busy) open = false }, title = { Text(tr("Alpine 启动与救援")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recovery.issue(context)?.let { Text(it.advice, color = MaterialTheme.colorScheme.error) }
                Text("应用初始化 ${recovery.appMs} ms\n连续引导失败 ${recovery.failures(context)} 次")
                AlpineStartup.history(context).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedAction(enabled = !busy, onClick = {
                    preflight = ""
                    run {
                        preflight = try {
                            val plan = LinuxRuntime(context).preflight()
                            val mode = AlpineStartup.labels[plan.mode]
                            val disk = if (plan.createDisk) "新建 512 MiB 磁盘" else "沿用现有磁盘"
                            val room = if (plan.freeBytes < plan.requiredBytes) " · 空间不足" else ""
                            "内置 Alpine ${plan.system} · $mode\n$disk · 引导 ${plan.boot.take(12)}\n" +
                                "准备需 ${plan.requiredBytes / 1048576} MiB · 可用 ${plan.freeBytes / 1048576} MiB$room"
                        } catch (e: java.io.IOException) {
                            BootIssue.classify(e.message.orEmpty()).advice
                        }
                        ""
                    }
                }) { Text("检查升级兼容性与空间") }
                if (preflight.isNotEmpty()) Text(preflight)
                Text("连续两次引导超时或早退会开启安全模式，隔离第三方插件和扩展页面，默认离线启动。不会清空虚拟磁盘。")
                if (busy) MochiWavyProgressBar(progress = null, modifier = Modifier.fillMaxWidth())
                if (status.isNotEmpty()) Text(status)
                TonalAction(enabled = !busy, onClick = { change(!safe, disabled) }) {
                    Text(if (safe) "退出安全模式" else "启用安全模式")
                }
                OutlinedAction(enabled = !busy && AlpineVm.get(context).isAvailable, onClick = {
                    preflight = ""
                    run { AlpineVm.get(context).checkOffline() }
                }) { Text("离线启动自检") }
                Text("第三方插件", style = MaterialTheme.typography.titleSmall)
                val baseline = saved?.associateBy { it.id }
                if (plugins.isEmpty()) Text("未发现第三方插件")
                plugins.forEach { plugin ->
                    val changed = baseline != null && baseline[plugin.id] != plugin.copy(enabled = plugin.enabled && plugin.id !in disabled)
                    Text("${plugin.name} v${plugin.version}" + if (changed) "（有变动）" else "")
                    TextAction(enabled = !busy, onClick = {
                        change(safe, if (plugin.id in disabled) disabled - plugin.id else disabled + plugin.id)
                    }) { Text(if (plugin.id in disabled) "解除单独隔离" else "单独隔离") }
                }
                TextAction(enabled = !busy && saved != null, onClick = { confirm = true }) { Text("恢复最近可启动的插件配置") }
            }
        },
        confirmButton = { TextAction(enabled = !busy, onClick = { open = false }) { Text("关闭") } },
    )
    if (confirm) WorkbenchDialog(onDismissRequest = { confirm = false }, title = { Text("恢复插件开关？") },
        text = { Text("按最近一次正常引导时的状态恢复同版本插件，隔离新增和变更版本的插件，并退出安全模式。保留项目、文件和凭据。") },
        confirmButton = { TextAction(onClick = {
            confirm = false
            run {
                recovery.restore(context)
                ExtensionHost.disposeAll()
                "已恢复，请重新启动应用。"
            }
        }) { Text("恢复") } },
        dismissButton = { TextAction(onClick = { confirm = false }) { Text("取消") } },
    )
}
