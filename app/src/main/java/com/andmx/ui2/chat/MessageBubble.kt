package com.andmx.ui2.chat

import ui.feice.mochi.basic.MochiMessagePosition
import ui.feice.mochi.basic.MochiMessageRow
import androidx.compose.foundation.layout.PaddingValues
import com.andmx.ui2.theme.ActionMenu
import com.andmx.ui2.theme.menuAction
import com.andmx.ui2.theme.windowWidthDp
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.Chrome
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.sp
import com.andmx.ui2.theme.pressAction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Calendar
import ui.feice.mochi.basic.MochiMessageBubble
import androidx.compose.ui.graphics.lerp
import ui.feice.mochi.basic.MochiMessageBubbleColors

@Composable
fun MessageBubble(
    message: ChatMessage,
    position: MochiMessagePosition = MochiMessagePosition.Single,
    modifier: Modifier = Modifier,
    onRegenerate: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onBranch: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onQuote: (() -> Unit)? = null,
    onSideChat: (() -> Unit)? = null,
    onFeedback: ((Int) -> Unit)? = null,
    fileExists: ((String) -> Boolean)? = null,
    mergedCodeComments: List<AssistantCodeComment>? = null,
    isEditing: Boolean = false,
    highlightRanges: List<FindHighlight> = emptyList(),
    selectionActions: SelectionActions? = null,
) {
    val isUser = message.role == "user"
    if (isUser) {
        UserProcessBubble(
            message = message,
            position = position,
            modifier = modifier,
            onCopy = onCopy,
            onEdit = onEdit,
            onQuote = onQuote,
            isEditing = isEditing,
            highlightRanges = highlightRanges,
            selectionActions = selectionActions,
        )
    } else {
        AssistantProcessBlock(
            message = message,
            position = position,
            modifier = modifier,
            onRegenerate = onRegenerate,
            onCopy = onCopy,
            onBranch = onBranch,
            onQuote = onQuote,
            onSideChat = onSideChat,
            onFeedback = onFeedback,
            fileExists = fileExists,
            mergedCodeComments = mergedCodeComments,
            highlightRanges = highlightRanges,
            selectionActions = selectionActions,
        )
    }
}

@Composable
private fun UserProcessBubble(
    message: ChatMessage,
    position: MochiMessagePosition,
    modifier: Modifier = Modifier,
    onCopy: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onQuote: (() -> Unit)? = null,
    isEditing: Boolean = false,
    highlightRanges: List<FindHighlight> = emptyList(),
    selectionActions: SelectionActions? = null,
) {
    val maxBubble = (windowWidthDp() * .84f).coerceAtMost(560.dp)
    val colors = MaterialTheme.colorScheme
    val currentHighlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val otherHighlight = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
    val userText = remember(message.content, highlightRanges, currentHighlight, otherHighlight) {
        if (highlightRanges.isEmpty()) {
            androidx.compose.ui.text.AnnotatedString(message.content)
        } else {
            androidx.compose.ui.text.buildAnnotatedString {
                append(message.content)
                highlightRanges.forEach { h ->
                    val start = h.start.coerceIn(0, message.content.length)
                    val end = h.endExclusive.coerceIn(start, message.content.length)
                    if (end > start) {
                        addStyle(
                            androidx.compose.ui.text.SpanStyle(
                                background = if (h.isCurrent) currentHighlight else otherHighlight,
                            ),
                            start,
                            end,
                        )
                    }
                }
            }
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Chrome.gutter, vertical = 3.dp),
        horizontalAlignment = Alignment.End,
    ) {
        MochiMessageRow(outgoing = true, position = position, maxWidth = maxBubble) {
            MochiMessageBubble(
                outgoing = true,
                position = position,
                colors = if (isEditing) MochiMessageBubbleColors(colors.tertiaryContainer, colors.onTertiaryContainer)
                    else MochiMessageBubbleColors(lerp(colors.primaryContainer, colors.primary, .07f), colors.onPrimaryContainer),
                modifier = Modifier
                    .then(
                        if (onCopy != null && selectionActions == null) {
                            Modifier.pointerInput(message.id) {
                                detectTapGestures(onLongPress = { onCopy() })
                            }
                        } else Modifier,
                    ),
            ) {
                Column {
                    if (message.imageUrls.isNotEmpty()) {
                        ScreenshotStrip(message.imageUrls)
                        if (message.content.isNotBlank()) Spacer(Modifier.height(6.dp))
                    }
                    if (message.content.isNotBlank()) {
                        val body = @Composable {
                            Text(
                                text = userText,
                                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = com.andmx.ui2.theme.LocalReadingFont.current, lineHeight = 24.sp),
                                color = if (isEditing) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                            )
                        }
                        if (selectionActions != null) {
                            SelectableWithToolbar(actions = selectionActions) { body() }
                        } else {
                            body()
                        }
                    }
                }
            }
        }
        if (message.content.isNotBlank() && (onCopy != null || onEdit != null || onQuote != null || message.createdAt > 0L || message.sortKey > 0L)) {
            UserActionBar(
                createdAt = message.createdAt.takeIf { it > 0L } ?: message.sortKey,
                onCopy = onCopy,
                onEdit = onEdit,
                onQuote = onQuote,
                isEditing = isEditing,
            )
        }
    }
}

@Composable
private fun UserActionBar(
    createdAt: Long,
    onCopy: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onQuote: (() -> Unit)?,
    isEditing: Boolean,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .padding(top = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (onCopy != null) {
            ActionChip(
                icon = Icons.Outlined.ContentCopy,
                label = tr("复制"),
                onClick = onCopy,
            )
        }
        if (onEdit != null) {
            ActionChip(
                icon = Icons.Outlined.Edit,
                label = if (isEditing) tr("编辑中") else tr("编辑"),
                active = isEditing,
                onClick = onEdit,
            )
        }
        if (onQuote != null) {
            ActionChip(
                icon = Icons.Outlined.FormatQuote,
                label = tr("引用"),
                onClick = onQuote,
            )
        }
        val timeLabel = formatHm(createdAt)
        if (timeLabel.isNotBlank()) {
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = muted.copy(alpha = 0.85f),
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

@Composable
private fun AssistantProcessBlock(
    message: ChatMessage,
    position: MochiMessagePosition,
    modifier: Modifier = Modifier,
    onRegenerate: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onBranch: (() -> Unit)? = null,
    onQuote: (() -> Unit)? = null,
    onSideChat: (() -> Unit)? = null,
    onFeedback: ((Int) -> Unit)? = null,
    fileExists: ((String) -> Boolean)? = null,
    mergedCodeComments: List<AssistantCodeComment>? = null,
    highlightRanges: List<FindHighlight> = emptyList(),
    selectionActions: SelectionActions? = null,
) {
    val process = message.isProcess
    val fileProjection = remember(message.content, message.isStreaming) {
        if (message.isStreaming) {
            AssistantFileProjection(message.content, emptyList())
        } else {
            AssistantFileCitations.project(message.content)
        }
    }
    val commentProjection = remember(fileProjection.text, message.isStreaming) {
        if (message.isStreaming) {
            AssistantCodeCommentProjection(fileProjection.text, emptyList())
        } else {
            AssistantCodeComments.project(fileProjection.text)
        }
    }
    // 长回复渐进预览：非流式超阈值先渲染预览 + 展开按钮
    val previewPlan = remember(commentProjection.text, message.isStreaming) {
        if (message.isStreaming) {
            MessagePreview.Plan(commentProjection.text, commentProjection.text.length, false)
        } else {
            MessagePreview.plan(commentProjection.text)
        }
    }
    var showFull by rememberSaveable(message.id) { mutableStateOf(false) }
    val revealMatch = remember(previewPlan, message.content, highlightRanges) {
        previewPlan.truncated && highlightRanges.any { it.isCurrent } &&
            ChatFind.rebase(message.content, previewPlan.preview, highlightRanges).none { it.isCurrent }
    }
    val showPreview = previewPlan.truncated && !showFull && !revealMatch
    val visibleText = if (showPreview) previewPlan.preview else commentProjection.text
    val markdownHighlights = remember(highlightRanges, message.content, visibleText) {
        ChatFind.rebase(message.content, visibleText, highlightRanges)
            .map { com.andmx.ui2.markdown.MarkdownHighlight(it.start, it.endExclusive, it.isCurrent) }
    }
    val contentInset = Modifier.padding(start = Chrome.gutter)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                end = Chrome.gutter,
                top = if (process) 4.dp else 10.dp,
                bottom = if (process) 4.dp else 8.dp,
            ),
    ) {
        val reply = @Composable {
            StreamingText(
                text = visibleText,
                isStreaming = message.isStreaming,
                muted = process,
                highlightRanges = markdownHighlights,
                selectionActions = selectionActions,
            )
        }
        if (process) {
            Box(contentInset) { reply() }
        } else {
            val palette = MaterialTheme.colorScheme
            MochiMessageBubble(
                outgoing = false,
                modifier = contentInset,
                position = position,
                colors = MochiMessageBubbleColors(palette.surface, palette.onSurface),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            ) { reply() }
        }
        if (showPreview) {
            Row(
                contentInset
                    .padding(top = 8.dp)
                    .clip(Chrome.inset)
                    .background(MaterialTheme.colorScheme.surface)
                    .pressAction { showFull = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Outlined.ExpandMore,
                    null,
                    Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(tr("查看完整消息（${previewPlan.fullBytes / 1000}k 字符）"),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (!process && !message.isStreaming && fileProjection.cards.isNotEmpty()) {
            AssistantFilePreviewCards(
                cards = fileProjection.cards,
                fileExists = fileExists,
                modifier = contentInset.padding(top = 8.dp),
            )
        }
        if (!process && !message.isStreaming && !mergedCodeComments.isNullOrEmpty()) {
            AssistantCodeCommentCards(
                comments = mergedCodeComments,
                modifier = contentInset.padding(top = 8.dp),
            )
        }
        val showActions = !process && !message.isStreaming && message.content.isNotBlank()
        if (showActions && (
                onCopy != null || onBranch != null || onRegenerate != null || onQuote != null ||
                    onSideChat != null || onFeedback != null || message.completedAt > 0L || message.createdAt > 0L
                )
        ) {
            AssistantActionBar(
                createdAt = message.createdAt.takeIf { it > 0L } ?: message.sortKey,
                completedAt = message.completedAt,
                onCopy = onCopy,
                onBranch = onBranch,
                onRegenerate = onRegenerate,
                onQuote = onQuote,
                onSideChat = onSideChat,
                onFeedback = onFeedback,
                feedback = message.feedback,
            )
        }
    }
}

private val assistantActionIconInset = 12.5.dp

@Composable
private fun AssistantActionBar(
    createdAt: Long,
    completedAt: Long,
    onCopy: (() -> Unit)?,
    onBranch: (() -> Unit)?,
    onRegenerate: (() -> Unit)?,
    onQuote: (() -> Unit)? = null,
    onSideChat: (() -> Unit)? = null,
    onFeedback: ((Int) -> Unit)? = null,
    feedback: Int = 0,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = Chrome.gutter - assistantActionIconInset, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onCopy != null) ActionChip(Icons.Outlined.ContentCopy, tr("复制"), onClick = onCopy)
            if (onRegenerate != null) ActionChip(Icons.Outlined.Refresh, tr("重新生成"), onClick = onRegenerate)
            if (onFeedback != null) {
                ActionChip(
                    icon = if (feedback == 1) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                    label = tr("有帮助"),
                    active = feedback == 1,
                    onClick = { onFeedback(1) },
                )
                ActionChip(
                    icon = if (feedback == -1) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                    label = tr("没帮助"),
                    active = feedback == -1,
                    onClick = { onFeedback(-1) },
                )
            }
            if (onQuote != null || onBranch != null || onSideChat != null) {
                var open by remember { mutableStateOf(false) }
                ActionMenu(
                    expanded = open,
                    onExpandedChange = { open = it },
                    label = tr("更多操作"),
                    icon = Icons.Outlined.MoreHoriz,
                    size = 36.dp,
                    items = listOfNotNull(
                        onQuote?.let { menuAction(tr("引用"), Icons.Outlined.FormatQuote, action = it) },
                        onBranch?.let { menuAction(tr("分支"), Icons.Outlined.AccountTree, action = it) },
                        onSideChat?.let { menuAction(tr("侧聊"), Icons.Outlined.ChatBubbleOutline, action = it) },
                    ),
                )
            }
        }
        val timeLabel = formatMessageTime(createdAt, completedAt)
        if (timeLabel.isNotBlank()) {
            Text(
                text = timeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = muted.copy(alpha = 0.85f),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun ActionChip(
    icon: ImageVector,
    label: String,
    active: Boolean? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(Chrome.inset)
            .then(if (active == true) Modifier.background(MaterialTheme.colorScheme.surface) else Modifier)
            .pressAction(.91f, onClick = onClick)
            .then(if (active == null) Modifier else Modifier.semantics { selected = active }),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(17.dp),
        )
    }
}

private fun formatMessageTime(createdAt: Long, completedAt: Long): String {
    val start = formatHm(createdAt)
    val end = formatHm(completedAt)
    return when {
        start.isBlank() && end.isBlank() -> ""
        end.isBlank() -> start
        start.isBlank() || start == end -> end
        else -> "$start → $end"
    }
}

private fun formatHm(ms: Long): String {
    if (ms <= 0L) return ""
    val cal = Calendar.getInstance().apply { timeInMillis = ms }
    val h = cal.get(Calendar.HOUR_OF_DAY)
    val m = cal.get(Calendar.MINUTE)
    return "%02d:%02d".format(h, m)
}
