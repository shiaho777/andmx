package com.andmx.ui2.files

import com.andmx.ui2.settings.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.m3.M3OutlinedTextField

@Composable
fun NewFileDialog(onDismiss: () -> Unit, onCreate: (String, Boolean) -> Unit) {
    var name by remember { mutableStateOf("") }
    var isDir by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("新建")) },
        text = {
            Column {
                androidx.compose.foundation.layout.Row {
                    MochiChip(
                        selected = !isDir,
                        onClick = { isDir = false },
                        label = tr("文件"),
                        modifier = Modifier.padding(end = 8.dp),
                    )
                    MochiChip(selected = isDir, onClick = { isDir = true }, label = tr("文件夹"))
                }
                M3OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text(if (isDir) tr("文件夹名称") else tr("文件名，如 notes.md")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                )
            }
        },
        confirmButton = {
            TextAction(
                onClick = { onCreate(name.trim(), isDir) },
                enabled = name.isNotBlank() && !name.contains('/')
            ) { Text(tr("创建")) }
        },
        dismissButton = { TextAction(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

@Composable
fun RenameFileDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("重命名")) },
        text = {
            M3OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextAction(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank() && name != initial && !name.contains('/')
            ) { Text(tr("保存")) }
        },
        dismissButton = { TextAction(onClick = onDismiss) { Text(tr("取消")) } }
    )
}

@Composable
fun DeleteFileDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("删除")) },
        text = { Text(tr("确定删除「$name」吗？此操作会从磁盘移除，无法撤销。")) },
        confirmButton = {
            TextAction(onClick = onConfirm) {
                Text(tr("删除"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextAction(onClick = onDismiss) { Text(tr("取消")) } }
    )
}
