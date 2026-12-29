package com.andmx.ui2.settings.pages

import com.andmx.ui2.theme.ExpandableDetails
import com.andmx.ui2.settings.backAppBar
import com.andmx.ui2.theme.pressAction
import ui.feice.mochi.shape.MochiRoundedRectangle
import com.andmx.ui2.settings.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.andmx.agent.ModelCallTrace
import com.andmx.ui2.drawer.relativeTaskTime
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.TextAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelTrajectoryPage(onBack: () -> Unit) {
    val calls by ModelCallTrace.calls.collectAsState()
    var expandedSeq by remember { mutableStateOf<Long?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = {
            backAppBar(
                title = tr("模型调用轨迹"),
                onBack = onBack,
                actions = {
                    if (calls.isNotEmpty()) {
                        ActionIcon(onClick = { ModelCallTrace.clear() }) {
                            Icon(Icons.Outlined.Delete, tr("清空"))
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (calls.isEmpty()) {
            Column(
                Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(tr("暂无调用记录"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(tr("发送一条消息后，这里会按时间倒序展示每次模型调用。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            return@Scaffold
        }
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
        ) {
            val (count, totalTokens) = ModelCallTrace.summary()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(MochiRoundedRectangle(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("${count} 次调用"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.width(12.dp))
                Text(tr("共 ${formatTokens(totalTokens)} tokens"),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val input = calls.sumOf { it.inputTokens.toLong() }
            val cached = calls.sumOf { it.cachedInputTokens.toLong() }
            val ratio = if (input > 0) "${(cached * 100 / input).coerceIn(0, 100)}%" else "—"
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("输入缓存命中 $ratio", style = MaterialTheme.typography.bodySmall)
                Text("重试 ${calls.sumOf { it.attempts - 1 }} 次", style = MaterialTheme.typography.bodySmall)
                Text("失败 ${calls.count { it.finish == ModelCallTrace.Finish.ERROR }} 次", style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
            calls.asReversed().forEach { call ->
                val expanded = expandedSeq == call.seq
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(MochiRoundedRectangle(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .pressAction { expandedSeq = if (expanded) null else call.seq }
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            call.source.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(MochiRoundedRectangle(6.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            call.model,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            relativeTaskTime(call.atMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TraceStat(tr("输入"), call.inputTokens)
                        Spacer(Modifier.width(10.dp))
                        if (call.cachedInputTokens > 0) {
                            TraceStat(tr("缓存"), call.cachedInputTokens)
                            Spacer(Modifier.width(10.dp))
                        }
                        TraceStat(tr("输出"), call.outputTokens)
                        Spacer(Modifier.weight(1f))
                        Text(
                            formatDuration(call.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(call.finish.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    ExpandableDetails(expanded) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val first = if (call.firstMs > 0) formatDuration(call.firstMs) else "—"
                            Text("请求 ${call.attempts} 次", style = MaterialTheme.typography.labelSmall)
                            Text("首次输出 $first", style = MaterialTheme.typography.labelSmall)
                        }
                        if (call.omitted > 0) {
                            Text("省略 ${call.omitted} 张历史图片", style = MaterialTheme.typography.labelSmall)
                        }
                        TracePreviewBlock(tr("输入"), call.inputPreview)
                        Spacer(Modifier.height(8.dp))
                        TracePreviewBlock(tr("输出"), call.outputPreview)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun TraceStat(label: String, tokens: Int) {
    Text(
        "$label ${formatTokens(tokens)}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun TracePreviewBlock(label: String, content: String) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(4.dp))
    DiagnosticSections(content)
}

@Composable
internal fun DiagnosticSections(content: String) {
    val parts = remember(content) { content.chunked(480) }
    var active by remember(content) { mutableStateOf<Int?>(null) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) active = null
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    if (parts.isEmpty()) Text(tr("（空）"))
    parts.forEachIndexed { index, part ->
        val visible = active == index
        TextAction(onClick = { active = if (visible) null else index }) {
            Text(if (visible) "收起第 ${index + 1} 段" else "查看第 ${index + 1} / ${parts.size} 段")
        }
        ExpandableDetails(visible) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(part, modifier = Modifier.fillMaxWidth().clip(MochiRoundedRectangle(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(10.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, lineHeight = 16.sp))
            }
        }
    }
}

private fun formatTokens(n: Int): String =
    if (com.andmx.ui2.settings.UiLang.tag == "en") {
        when {
            n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
            n >= 1_000 -> "%.1fK".format(n / 1_000.0)
            else -> n.toString()
        }
    } else {
        when {
            n >= 10_000 -> "%.1f万".format(n / 10_000.0)
            else -> n.toString()
        }
    }

private fun formatDuration(ms: Long): String =
    when {
        ms < 1_000 -> "${ms}ms"
        ms < 60_000 -> "%.1fs".format(ms / 1000.0)
        else -> "${ms / 60_000}m${(ms % 60_000) / 1000}s"
    }
