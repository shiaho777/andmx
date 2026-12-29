package com.andmx.ui2.settings.pages

import com.andmx.ui2.theme.WorkbenchDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.mcp.ImportCandidate
import com.andmx.mcp.McpImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URI
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.m3.M3Checkbox

@Composable
internal fun McpImportButton(reserved: List<String>, ready: Boolean, onImport: (List<McpEntry>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(emptyList<ImportCandidate>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            selected = emptySet()
            try {
                list = withContext(Dispatchers.IO) {
                    val bytes = ByteArrayOutputStream()
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        val chunk = ByteArray(8192)
                        while (true) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            require(bytes.size() + n <= 524288)
                            bytes.write(chunk, 0, n)
                        }
                    }
                    McpImport.parse(bytes.toString("UTF-8"), reserved.toSet())
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.widget.Toast.makeText(context, "请选择不超过 512 KB 且包含 1–100 个服务器的 TOML 或 JSON 配置", android.widget.Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }
    TextAction(onClick = { picker.launch(arrayOf("*/*")) }, enabled = ready && !busy) {
        Text(if (busy) "正在检查配置…" else "从 Codex TOML 或 Claude Code JSON 批量导入")
    }
    if (list.isEmpty()) return
    WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = { list = emptyList() },
        title = { Text("选择 MCP 服务器") },
        text = {
            LazyColumn(Modifier.heightIn(max = 450.dp)) {
                item { Text("导入后全部停用。密钥等配置值将保存在本机，请核对后逐个启用。", style = MaterialTheme.typography.bodySmall) }
                items(list) { item ->
                    val checked = item.name in selected
                    val conflict = reserved.any { it.equals(item.name, true) }
                    val allowed = item.selectable && !conflict
                    Row(Modifier.fillMaxWidth().toggleable(checked, enabled = allowed) {
                        selected = if (it) selected + item.name else selected - item.name
                    }.padding(vertical = 10.dp)) {
                        M3Checkbox(checked, null, enabled = allowed)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(item.name, style = MaterialTheme.typography.titleSmall)
                            item.config?.let { cfg ->
                                val host = if (cfg.direct) cfg.command.substringBefore(' ') else URI(cfg.command).host
                                Text("$host (${cfg.resolvedType})", style = MaterialTheme.typography.bodySmall)
                            }
                            item.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                            if (!allowed) Text(if (conflict) "同名服务器已存在" else item.blocked, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextAction(enabled = selected.isNotEmpty() && selected.none { key -> reserved.any { it.equals(key, true) } }, onClick = {
                onImport(list.filter { it.selectable && it.name in selected }.map { it.config!!.toEntry().copy(enabled = false) })
                list = emptyList()
            }) { Text("导入并停用 (${selected.size})") }
        },
        dismissButton = { TextAction(onClick = { list = emptyList() }) { Text("取消") } },
    )
}
