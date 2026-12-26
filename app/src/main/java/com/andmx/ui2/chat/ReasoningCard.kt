package com.andmx.ui2.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.LocalMotion
import kotlinx.coroutines.delay

internal const val REASONING_TAIL_LIMIT = 200
private val reasoningIconInset = 10.5.dp

internal fun reasoningTriggerLabel(
    isStreaming: Boolean,
    isOpen: Boolean,
    durationSec: Int?,
): String = if (isStreaming && !isOpen) {
    tr("正在思考")
} else when (durationSec) {
    null -> tr("思考 · 持续了几秒")
    else -> tr("思考 · 持续了 ${durationSec} 秒")
}

internal fun reasoningTailLine(text: String): String? {
    val end = text.indexOfLast { !it.isWhitespace() } + 1
    if (end == 0) return null
    val start = maxOf(text.lastIndexOf('\n', end - 1) + 1, end - REASONING_TAIL_LIMIT)
    return text.substring(start, end).trimStart()
}

@Composable
fun ReasoningCard(item: ReasoningItem) {
    if (item.content.isBlank() && !item.isStreaming) return
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    var elapsed by remember(item.id) { mutableIntStateOf(0) }
    LaunchedEffect(item.id, item.isStreaming) {
        while (item.isStreaming) {
            elapsed = ((System.currentTimeMillis() - item.sortKey).coerceAtLeast(0L) / 1000L).toInt()
            delay(1000L)
        }
    }
    val motion = LocalMotion.current
    val tail = if (item.isStreaming && !expanded) reasoningTailLine(item.content) else null
    val title = when {
        item.isStreaming -> tr("正在思考")
        item.durationMs == null -> tr("思考过程")
        item.durationMs < 1000L -> tr("思考过程") + " · <1s"
        else -> reasoningTriggerLabel(false, expanded, (item.durationMs / 1000L).toInt())
    }
    Column(Modifier.fillMaxWidth().padding(start = Chrome.gutter - reasoningIconInset, end = Chrome.gutter)) {
        ProcessHeader(
            icon = Icons.Outlined.Psychology,
            expanded = expanded,
            onToggle = { expanded = !expanded },
            running = item.isStreaming,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f, fill = tail == null),
            )
            if (tail != null) {
                Text(
                    text = tail,
                    modifier = Modifier.weight(2f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.isStreaming && elapsed > 0) {
                Text("${elapsed}s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AnimatedVisibility(visible = expanded, enter = motion.riseIn(), exit = motion.riseOut()) {
            val scroll = rememberScrollState()
            LaunchedEffect(scroll, item.isStreaming) {
                if (!item.isStreaming) return@LaunchedEffect
                var following = true
                snapshotFlow { scroll.value to scroll.maxValue }.collect { (position, end) ->
                    if (scroll.isScrollInProgress) following = position >= end
                    if (position >= end) following = true
                    if (following && position < end && end != Int.MAX_VALUE) scroll.scrollTo(end)
                }
            }
            Column(Modifier.processRail().heightIn(max = 280.dp).verticalScroll(scroll)) {
                StreamingText(item.content, item.isStreaming, muted = true)
            }
        }
    }
}
