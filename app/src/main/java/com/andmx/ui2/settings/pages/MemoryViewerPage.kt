package com.andmx.ui2.settings.pages

import com.andmx.ui2.settings.SettingsGroup
import com.andmx.ui2.settings.ResourceSearchField
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import ui.feice.mochi.shape.MochiRoundedRectangle
import com.andmx.ui2.settings.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.andmx.agent.memory.MemorySystem
import com.andmx.exec.files.GuestFs
import com.andmx.settings.ProviderSettings
import com.andmx.settings.SettingsStore
import com.andmx.ui2.settings.SwitchRow
import com.andmx.ui2.settings.backAppBar
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.andmx.ui2.theme.OutlinedAction
import com.andmx.ui2.theme.TextAction

private data class MemoryFileEntry(
    val name: String,
    val path: String,
    val description: String,
)

private val MemoryFiles = listOf(
    MemoryFileEntry(
        "MEMORY.md",
        "/root/.andmx/memory/MEMORY.md",
        tr("已巩固的长期记忆（Phase 2 产物）"),
    ),
    MemoryFileEntry(
        "raw_memories.md",
        "/root/.andmx/memory/raw_memories.md",
        tr("逐轮提取的原始记忆（Phase 1 产物）"),
    ),
    MemoryFileEntry(
        "memory_summary.md",
        "/root/.andmx/memory/memory_summary.md",
        tr("记忆概览摘要"),
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryViewerPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val fs = remember { GuestFs(context) }
    val memorySystem = remember { MemorySystem(fs) }
    var selected by remember { mutableStateOf<MemoryFileEntry?>(null) }
    var query by remember { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf("") }

    val snapshot by produceState(
        MemorySystem.MemorySnapshot(false, "", "", 0, emptyList(), emptyMap(), false),
        refresh,
    ) {
        value = withContext(Dispatchers.IO) {
            runCatching { memorySystem.load() }.getOrNull()
                ?: MemorySystem.MemorySnapshot(false, "", "", 0, emptyList(), emptyMap(), false)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = { backAppBar(tr("记忆"), onBack) },
    ) { padding ->
        val sel = selected
        if (sel != null) {
            val content by produceState("" to false, sel) {
                value = withContext(Dispatchers.IO) {
                    runCatching { fs.readText(sel.path, limit = 5 * 1024 * 1024) to false }
                        .getOrElse { (it.message ?: tr("无法读取")) to (it.message?.contains("过大") == true) }
                }
            }
            val tooLarge = content.second
            Column(
                Modifier
                    .padding(padding)
                    .fillMaxSize(),
            ) {
                Text(
                    sel.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    Text(
                        when {
                            tooLarge -> tr("该记忆文件超过 5 MiB 预览上限。")
                            content.first.isBlank() -> tr("（文件不存在或为空）")
                            else -> content.first
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, lineHeight = 17.sp),
                        modifier = Modifier.padding(bottom = 32.dp),
                    )
                }
            }
            return@Scaffold
        }
        val store = remember { SettingsStore(context) }
        val settings by store.settings.collectAsState(initial = ProviderSettings())
        val scope = rememberCoroutineScope()
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
        ) {
            SettingsGroup(tr("记忆")) {
                SwitchRow(
                    title = tr("工作区记忆"),
                    description = tr("在工作区中保存并复用长期上下文，新会话生效。开启后可能增加模型调用和 Token 成本。"),
                    checked = settings.memoryEnabled,
                    onCheckedChange = { enabled ->
                        scope.launch { store.update { it.copy(memoryEnabled = enabled) } }
                    },
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(MochiRoundedRectangle(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("原始记忆 ${snapshot.rawCount} 条"),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (snapshot.categoryCounts.isNotEmpty()) {
                        Text(
                            snapshot.categoryCounts.entries.joinToString(" · ") { "${it.key.label} ${it.value}" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedAction(
                        onClick = {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { memorySystem.consolidate() }.isSuccess
                                }
                                note = if (result) tr("已巩固记忆") else tr("巩固失败")
                                refresh++
                            }
                        },
                    ) { Text(tr("巩固记忆")) }
                    OutlinedAction(
                        onClick = {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { memorySystem.dream() }.getOrNull()
                                }
                                note = if (result == null) {
                                    tr("整理失败")
                                } else {
                                    "已整理：${result.before} → ${result.after} 条"
                                }
                                refresh++
                            }
                        },
                        modifier = Modifier.padding(start = 8.dp),
                    ) { Text(tr("整理记忆")) }
                }
                if (note.isNotBlank()) {
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            ResourceSearchField(query, { query = it }, tr("搜索记忆"), Modifier.padding(vertical = 12.dp))
            val q = query.trim()
            val visible = if (q.isBlank()) {
                MemoryFiles
            } else {
                MemoryFiles.filter { entry ->
                    entry.name.contains(q, ignoreCase = true) ||
                        entry.description.contains(q, ignoreCase = true) ||
                        snapshot.rawMemories.any { it.content.contains(q, ignoreCase = true) }
                }
            }
            if (visible.isNotEmpty()) {
                MochiListCard(colors = MochiListDefaults.colors(container = MaterialTheme.colorScheme.surface)) {
                    visible.forEach { entry ->
                        val modified = remember(entry.path, snapshot) {
                            runCatching { fs.resolve(entry.path).lastModified() }.getOrDefault(0L)
                        }
                        MochiListRow(
                            title = entry.name,
                            subtitle = listOf(entry.description, relativeTime(modified)).filter { it.isNotBlank() }.joinToString(" · "),
                            leading = { Icon(Icons.Outlined.Description, null) },
                            chevron = true,
                            onClick = { selected = entry },
                        )
                    }
                }
            }
            if (q.isNotBlank()) {
                snapshot.rawMemories.filter { it.content.contains(q, ignoreCase = true) }.take(20).forEach { item ->
                    Text(
                        listOf(item.category.label, relativeInstant(item.timestamp)).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(item.content, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            } else if (snapshot.rawMemories.isNotEmpty()) {
                Text(
                    tr("最近原始记忆"),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                snapshot.rawMemories
                    .sortedByDescending { it.timestamp }
                    .take(8)
                    .forEach { item ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    listOf(item.category.label, relativeInstant(item.timestamp))
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    item.content,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextAction(
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            runCatching { memorySystem.deleteRaw(item.content) }
                                        }
                                        note = tr("已删除一条原始记忆")
                                        refresh++
                                    }
                                },
                            ) { Text(tr("删除")) }
                        }
                    }
            }
        }
    }
}

private fun relativeTime(ms: Long): String {
    if (ms <= 0L) return ""
    return relativeFromEpoch(ms)
}

private fun relativeInstant(raw: String): String {
    val ms = runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull() ?: return raw
    return relativeFromEpoch(ms)
}

private fun relativeFromEpoch(ms: Long): String {
    val minutes = (System.currentTimeMillis() - ms) / 60_000
    return when {
        minutes < 1 -> tr("刚刚")
        minutes < 60 -> "$minutes 分钟前"
        minutes < 60 * 24 -> "${minutes / 60} 小时前"
        minutes < 60 * 24 * 30 -> "${minutes / (60 * 24)} 天前"
        else -> SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ms))
    }
}
