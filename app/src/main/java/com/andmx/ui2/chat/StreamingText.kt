package com.andmx.ui2.chat

import com.andmx.ui2.theme.AndMXType
import ui.feice.mochi.m3.M3LoadingIndicator
import androidx.compose.foundation.background
import com.andmx.ui2.theme.LocalMotion
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.andmx.ui2.markdown.MarkdownHighlight
import com.andmx.ui2.markdown.MarkdownView
import com.andmx.ui2.theme.Chrome

@Composable
fun StreamingText(
    text: String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
    muted: Boolean = false,
    highlightRanges: List<MarkdownHighlight> = emptyList(),
    selectionActions: SelectionActions? = null,
) {
    val contentColor = if (muted) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Column(modifier.fillMaxWidth()) {
        if (text.isNotBlank() || !isStreaming) {
            MarkdownView(
                markdown = text,
                streaming = isStreaming,
                contentColor = contentColor,
                bodySizeSp = if (muted) AndMXType.chatBodyMuted.fontSize.value else AndMXType.chatBody.fontSize.value,
                highlightRanges = highlightRanges,
                selectionActions = selectionActions,
            )
        }
        if (isStreaming) {
            DisableSelection {
                StreamingSignal()
            }
        }
    }
}

@Composable
private fun StreamingSignal() {
    val indicator = Modifier.padding(top = 6.dp).size(24.dp)
        .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }
    if (LocalMotion.current.inkMs > 0) {
        M3LoadingIndicator(indicator, size = 24.dp)
    } else {
        Box(indicator.padding(7.dp).background(MaterialTheme.colorScheme.primary, Chrome.tile))
    }
}
