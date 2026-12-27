package com.andmx.ui2.settings.pages

import com.andmx.ui2.settings.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.agent.plugins.PluginSystem
import com.andmx.agent.plugins.PluginOptions
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import com.andmx.ui2.settings.SettingsGroup
import com.andmx.ui2.settings.backAppBar
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.m3.M3OutlinedTextField
import ui.feice.mochi.m3.M3Switch
import ui.feice.mochi.utils.MochiHapticProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginDetailPage(
    plugin: PluginSystem.Plugin,
    onBack: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onUninstall: (() -> Unit)? = null,
) {
    val m = plugin.manifest
    var confirmUninstall by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = { backAppBar(m.name, onBack) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
        ) {
            SettingsGroup(tr("状态")) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (plugin.enabled) tr("已启用") else tr("已停用"),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            "v${m.version}" + if (m.author.isNotBlank()) "  (${m.author})" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    M3Switch(
                        checked = plugin.enabled,
                        onCheckedChange = onToggleEnabled,
                        hapticProfile = MochiHapticProfile.Rich,
                    )
                }
                AssistChip(
                    onClick = {}, enabled = false,
                    label = { Text(sourceLabel(plugin.source)) },
                )
            }

            if (m.description.isNotBlank()) {
                SettingsGroup(tr("描述")) {
                    Text(
                        m.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            SettingsGroup(tr("组件")) {
                CapabilitySection(tr("工具"), Icons.Outlined.Terminal, m.tools)
                CapabilitySection(tr("技能"), Icons.Outlined.Bolt, m.skills)
                CapabilitySection(tr("命令"), Icons.Outlined.Terminal, m.commands)
                CapabilitySection(tr("MCP 服务器"), Icons.Outlined.Cloud, m.mcpServers)
                CapabilitySection(
                    "Hooks",
                    Icons.Outlined.Link,
                    m.hooks.map { it.name.ifBlank { "${it.event} → ${it.command}" } },
                )
                if (m.tools.isEmpty() && m.skills.isEmpty() && m.hooks.isEmpty() && m.commands.isEmpty() && m.mcpServers.isEmpty()) {
                    Text(tr("该插件未声明可展示的组件。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }

            key(plugin.dir) { PluginSettings(plugin.dir.substringAfterLast('/')) }

            SettingsGroup(tr("安装信息")) {
                InfoLine(tr("目录"), plugin.dir)
                InfoLine(tr("版本"), m.version)
                if (m.author.isNotBlank()) InfoLine(tr("作者"), m.author)
                if (plugin.installSource.isNotBlank()) InfoLine(tr("来源"), plugin.installSource)
            }

            if (onUninstall != null) {
                SettingsGroup(tr("危险操作")) {
                    TextAction(onClick = { confirmUninstall = true }) {
                        Icon(Icons.Outlined.Delete, null)
                        Text(tr(" 卸载插件"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (confirmUninstall && onUninstall != null) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text(tr("卸载 ${m.name}？")) },
            text = { Text(tr("将删除 ${plugin.dir}，此操作不可撤销。")) },
            confirmButton = {
                TextAction(
                    onClick = {
                        confirmUninstall = false
                        onUninstall()
                    },
                ) { Text(tr("卸载")) }
            },
            dismissButton = {
                TextAction(onClick = { confirmUninstall = false }) { Text(tr("取消")) }
            },
        )
    }
}

@Composable
private fun CapabilitySection(title: String, icon: ImageVector, items: List<String>) {
    if (items.isEmpty()) return
    Text(tr("$title · ${items.size} 项"),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
    items.forEach { item ->
        ListItem(
            headlineContent = { Text(item) },
            leadingContent = { Icon(icon, null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
        )
    }
}

private fun sourceLabel(source: PluginSystem.PluginSource): String = when (source) {
    PluginSystem.PluginSource.BUILTIN -> tr("内置")
    PluginSystem.PluginSource.MARKETPLACE -> tr("市场安装")
    PluginSystem.PluginSource.LOCAL -> tr("本地")
}

@Composable
private fun PluginSettings(id: String) {
    val context = LocalContext.current
    var base by remember { mutableStateOf<PluginOptions.Snapshot?>(null) }
    val drafts = remember { mutableStateMapOf<String, String>() }
    var errors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun load(save: Boolean) {
        if (busy) return
        busy = true
        val original = base
        val inputs = drafts.toMap()
        try {
            val updated = if (save && original != null) {
                withTimeoutOrNull(5000) {
                    withContext(Dispatchers.IO) { PluginOptions.save(context, original, inputs) }
                } ?: withContext(Dispatchers.IO) {
                    val current = PluginOptions.load(context, id)
                    check(current.revision == original.revision + 1 && current.fields == original.fields &&
                        current.values == inputs) { "保存超时，已重读但无法确认写入。草稿已保留" }
                    current
                }
            } else withContext(Dispatchers.IO) { PluginOptions.load(context, id) }
            base = updated
            drafts.clear()
            drafts.putAll(updated.values)
            errors = emptyMap()
            status = if (save) "已保存" else ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: PluginOptions.Invalid) {
            errors = e.errors
            status = e.message.orEmpty()
        } catch (e: Exception) {
            status = if (save) e.message ?: "保存失败，请重新加载核对" else "配置加载失败，保留已有值"
        } finally {
            busy = false
        }
    }
    LaunchedEffect(id) { load(false) }
    if (base?.fields.isNullOrEmpty() && status.isEmpty()) return
    SettingsGroup("用户配置") {
        Text("版本 ${base?.revision ?: "—"}\n普通字段请勿填写密钥")
        base?.fields?.forEach { field ->
            val hint = when (field.type) {
                "credential" -> "凭据名称，仅引用本插件已保存的凭据"
                "choice" -> field.choices.joinToString(" / ")
                else -> field.key
            }
            M3OutlinedTextField(
                value = drafts[field.key].orEmpty(),
                onValueChange = {
                    drafts[field.key] = it
                    errors = errors - field.key
                    status = ""
                },
                enabled = !busy,
                isError = field.key in errors,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                label = { Text(field.label) },
                supportingText = { Text(errors[field.key] ?: hint) },
                singleLine = true,
            )
        }
        if (status.isNotBlank()) Text(status)
        Row {
            TextAction(enabled = !busy && base != null && drafts.toMap() != base?.values,
                onClick = { scope.launch { load(true) } }) { Text("保存") }
            TextAction(enabled = !busy, onClick = { scope.launch { load(false) } }) { Text("重新加载并丢弃草稿") }
        }
    }
}
