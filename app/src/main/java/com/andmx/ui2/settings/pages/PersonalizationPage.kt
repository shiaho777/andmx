package com.andmx.ui2.settings.pages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.exec.files.GuestFs
import com.andmx.settings.Personalization
import com.andmx.settings.SavedPersonalization
import com.andmx.settings.SettingsStore
import com.andmx.settings.loadPersonalization
import com.andmx.settings.savePersonalization
import com.andmx.ui2.settings.SettingsScaffold
import com.andmx.ui2.settings.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun PersonalizationPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val fs = remember { GuestFs(context) }
    val store = remember { SettingsStore(context) }
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<SavedPersonalization?>(null) }
    var draft by remember { mutableStateOf(Personalization("", "", "")) }
    var saving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val original = saved
    val dirty = original != null && draft != original.combined
    val tooLarge = draft.instructions != original?.combined?.instructions &&
        draft.instructions.toByteArray().size > GuestFs.USER_INSTRUCTIONS_MAX_BYTES
    val leave: () -> Unit = {
        if (!saving) {
            if (dirty) discard = true else onBack()
        }
    }
    BackHandler(onBack = leave)
    LaunchedEffect(Unit) {
        try {
            val initial = store.loadPersonalization(fs)
            saved = initial
            draft = initial.combined
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = failure.message ?: tr("读取失败")
        }
    }
    SettingsScaffold("个性化", leave) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(tr("应用到本机 Agent 的后续会话；远程设备需单独配置。"),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (original != null) {
                OutlinedTextField(
                    value = draft.language,
                    onValueChange = { draft = draft.copy(language = it.take(64)) },
                    label = { Text(tr("模型回复语言")) },
                    placeholder = { Text(tr("留空时由模型根据对话决定")) },
                    singleLine = true, enabled = !saving, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.style,
                    onValueChange = { draft = draft.copy(style = it) },
                    label = { Text(tr("回复风格")) },
                    placeholder = { Text(tr("例如：回答保持简洁，先给结论，再给理由。")) },
                    minLines = 3, enabled = !saving, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.instructions,
                    onValueChange = { draft = draft.copy(instructions = it) },
                    label = { Text(tr("全局指令")) },
                    supportingText = {
                        Text(tr(when {
                            tooLarge -> "全局指令最多 100 KB，请精简后再保存。"
                            original.preferences.instructions.isNotBlank() -> "已合并显示旧指令。编辑此栏并保存后，内容将统一写入 ~/.andmx/AGENTS.md。"
                            else -> "保存在 ~/.andmx/AGENTS.md"
                        }))
                    },
                    minLines = 6, maxLines = 20, enabled = !saving,
                    isError = tooLarge, modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = dirty && !tooLarge && !saving,
                        onClick = {
                            saving = true
                            error = null
                            scope.launch {
                                try {
                                    val result = store.savePersonalization(fs, original, draft)
                                    saved = result
                                    draft = result.combined
                                } catch (failure: Exception) {
                                    if (failure is CancellationException) throw failure
                                    error = failure.message ?: tr("保存失败")
                                } finally {
                                    saving = false
                                }
                            }
                        },
                    ) { Text(tr(if (dirty) "保存" else "已保存")) }
                    if (dirty) TextButton(enabled = !saving, onClick = {
                        draft = original.combined
                        error = null
                    }) { Text(tr("取消")) }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text(tr("放弃未保存的修改？")) },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(tr("继续编辑")) } },
        confirmButton = { TextButton(onClick = onBack) { Text(tr("放弃修改")) } },
    )
}
