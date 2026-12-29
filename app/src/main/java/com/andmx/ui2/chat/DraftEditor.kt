package com.andmx.ui2.chat

import com.andmx.R
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.PrimaryAction
import com.andmx.ui2.theme.Chrome
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.effect.content.MochiCounterText
import ui.feice.mochi.shape.MochiRoundedRectangle
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun DraftEditor(
    value: TextFieldValue,
    attachments: Int,
    change: (TextFieldValue) -> Unit,
    close: () -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val focus = remember { FocusRequester() }
        val palette = MaterialTheme.colorScheme
        val length = value.text.length
        val overflow = length > DraftStore.MAX_CHARS
        Surface(Modifier.fillMaxSize(), color = palette.background) {
            Column(
                Modifier.safeDrawingPadding().imePadding().widthIn(max = Chrome.maxReadingWidth)
                    .fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("编辑草稿"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    PrimaryAction(onClick = close) { Text(tr("完成")) }
                }
                MochiSurface(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    shape = MochiRoundedRectangle(28.dp),
                    color = palette.surface,
                ) {
                    BasicTextField(
                        value = value,
                        onValueChange = change,
                        modifier = Modifier.fillMaxSize().padding(18.dp).focusRequester(focus),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.onSurface),
                        cursorBrush = SolidColor(palette.primary),
                        decorationBox = { editor ->
                            if (value.text.isEmpty()) {
                                Text(tr("输入需求、代码或错误信息"), color = palette.onSurfaceVariant)
                            }
                            editor()
                        },
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        when {
                            overflow -> tr("超出部分不会保存到草稿")
                            attachments > 0 -> pluralStringResource(R.plurals.draft_attachment_notice, DraftStore.MAX_DRAFTS, attachments, DraftStore.MAX_DRAFTS)
                            else -> pluralStringResource(R.plurals.draft_retention_notice, DraftStore.MAX_DRAFTS, DraftStore.MAX_DRAFTS)
                        },
                        color = if (overflow) palette.error else palette.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    MochiCounterText(
                        value = length.toLong(),
                        color = if (overflow) palette.error else palette.primary,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        format = { "$it / ${DraftStore.MAX_CHARS}" },
                    )
                }
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
