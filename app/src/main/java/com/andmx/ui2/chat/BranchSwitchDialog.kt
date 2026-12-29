package com.andmx.ui2.chat

import com.andmx.ui2.theme.WorkbenchField
import com.andmx.ui2.theme.WorkbenchDialog
import com.andmx.ui2.theme.pressAction
import com.andmx.ui2.settings.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andmx.workspace.GitBaseline
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.basic.MochiMorphIndicator

private enum class BranchDialogStep {
    LIST,
    CREATE,
    BLOCKED,
    COMMIT,
    CONFLICTS,
}

@Composable
fun BranchSwitchDialog(
    currentBranch: String,
    dirtyFileCount: Int = 0,
    hasIdentity: Boolean = true,
    onListBranches: suspend () -> List<GitBaseline.BranchInfo>,
    onSwitchBranch: (
        name: String,
        create: Boolean,
        onDone: (GitBaseline.SwitchResult) -> Unit,
    ) -> Unit,
    onCommitAndSwitch: (
        name: String,
        create: Boolean,
        message: String,
        onDone: (GitBaseline.SwitchResult) -> Unit,
    ) -> Unit,
    onGenerateCommitMessage: (
        targetBranch: String,
        onDone: (Result<String>) -> Unit,
    ) -> Unit = { _, cb -> cb(Result.failure(IllegalStateException("未实现"))) },
    onResolveConflicts: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    var step by remember { mutableStateOf(BranchDialogStep.LIST) }
    var branches by remember { mutableStateOf<List<GitBaseline.BranchInfo>?>(null) }
    var query by remember { mutableStateOf("") }
    var newBranchName by remember { mutableStateOf("") }
    var commitMessage by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingName by remember { mutableStateOf("") }
    var pendingCreate by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf<GitBaseline.SwitchResult?>(null) }

    LaunchedEffect(Unit) {
        branches = onListBranches()
    }

    fun handleResult(result: GitBaseline.SwitchResult) {
        busy = false
        if (result.ok) {
            onDismiss()
            return
        }
        when (result.issue) {
            GitBaseline.SwitchIssue.TRACKED_OVERWRITE,
            GitBaseline.SwitchIssue.UNTRACKED_OVERWRITE,
            -> {
                blocked = result
                step = BranchDialogStep.BLOCKED
            }
            GitBaseline.SwitchIssue.CONFLICTS -> {
                blocked = result
                step = BranchDialogStep.CONFLICTS
            }
            else -> message = result.message
        }
    }

    fun attemptSwitch(name: String, create: Boolean) {
        val target = name.trim()
        if (target.isEmpty()) {
            message = tr("分支名无效，请换一个名称。")
            return
        }
        busy = true
        message = null
        pendingName = target
        pendingCreate = create
        onSwitchBranch(target, create, ::handleResult)
    }

    when (step) {
        BranchDialogStep.CREATE -> CreateBranchDialog(
            name = newBranchName,
            onNameChange = { newBranchName = it },
            busy = busy,
            message = message,
            onConfirm = { attemptSwitch(newBranchName, create = true) },
            onBack = {
                if (!busy) {
                    step = BranchDialogStep.LIST
                    message = null
                }
            },
        )

        BranchDialogStep.BLOCKED -> BlockedDialog(
            result = blocked,
            currentBranch = currentBranch,
            targetBranch = pendingName,
            busy = busy,
            onCommitAndSwitch = {
                step = BranchDialogStep.COMMIT
                message = null
                commitMessage = ""
            },
            onCancel = {
                if (!busy) {
                    step = if (pendingCreate) BranchDialogStep.CREATE else BranchDialogStep.LIST
                    blocked = null
                    message = null
                }
            },
        )

        BranchDialogStep.CONFLICTS -> ConflictsBlockedDialog(
            result = blocked,
            targetBranch = pendingName,
            busy = busy,
            onResolveConflicts = {
                if (!busy) {
                    onResolveConflicts()
                    onDismiss()
                }
            },
            onCancel = {
                if (!busy) {
                    step = if (pendingCreate) BranchDialogStep.CREATE else BranchDialogStep.LIST
                    blocked = null
                    message = null
                }
            },
        )

        BranchDialogStep.COMMIT -> CommitAndSwitchDialog(
            currentBranch = currentBranch,
            targetBranch = pendingName,
            dirtyFiles = blocked?.dirtyFiles.orEmpty().ifEmpty {
                blocked?.affectedFiles.orEmpty().map {
                    GitBaseline.ChangedFile(it, "M", untracked = false)
                }
            },
            commitMessage = commitMessage,
            onMessageChange = { commitMessage = it },
            hasIdentity = hasIdentity,
            busy = busy,
            message = message,
            onGenerate = {
                busy = true
                message = null
                onGenerateCommitMessage(pendingName) { result ->
                    busy = false
                    result.onSuccess { commitMessage = it }
                        .onFailure { message = it.message ?: tr("生成提交消息失败，请重试或手动填写。") }
                }
            },
            onConfirm = {
                busy = true
                message = null
                fun doSwitch(msg: String) {
                    onCommitAndSwitch(pendingName, pendingCreate, msg, ::handleResult)
                }
                val msg = commitMessage.trim()
                if (msg.isNotEmpty()) {
                    doSwitch(msg)
                } else {
                    onGenerateCommitMessage(pendingName) { result ->
                        result.onSuccess {
                            commitMessage = it
                            doSwitch(it)
                        }.onFailure {
                            busy = false
                            message = it.message ?: tr("生成提交消息失败，请重试或手动填写。")
                        }
                    }
                }
            },
            onCancel = {
                if (!busy) {
                    step = BranchDialogStep.BLOCKED
                    message = null
                }
            },
        )

        BranchDialogStep.LIST -> ListBranchesDialog(
            currentBranch = currentBranch,
            dirtyFileCount = dirtyFileCount,
            branches = branches,
            query = query,
            onQueryChange = { query = it },
            busy = busy,
            message = message,
            onSelect = { name -> attemptSwitch(name, create = false) },
            onCreate = {
                newBranchName = ""
                message = null
                step = BranchDialogStep.CREATE
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun ListBranchesDialog(
    currentBranch: String,
    dirtyFileCount: Int,
    branches: List<GitBaseline.BranchInfo>?,
    query: String,
    onQueryChange: (String) -> Unit,
    busy: Boolean,
    message: String?,
    onSelect: (String) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
) {
    WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("切换 Git 分支")) },
        text = {
            Column {
                if (dirtyFileCount > 0) {
                    Text(tr("未提交的更改：$dirtyFileCount 个文件"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                WorkbenchField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = { Text(tr("搜索分支")) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )

                when {
                    branches == null -> {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) { MochiMorphIndicator(modifier = Modifier.size(24.dp), size = 24.dp) }
                    }
                    else -> {
                        val filtered = branches.filter {
                            query.isBlank() || it.name.contains(query, ignoreCase = true)
                        }
                        Text(tr("分支"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                        if (filtered.isEmpty()) {
                            Text(tr("未找到匹配分支"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        } else {
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                                items(filtered, key = { it.name }) { info ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .pressAction(enabled = !busy && !info.isCurrent) {
                                                onSelect(info.name)
                                            }
                                            .padding(vertical = 10.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            info.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (info.isCurrent) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (info.isCurrent) {
                                            Icon(
                                                Icons.Outlined.Check,
                                                contentDescription = tr("当前分支"),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TextAction(
                    enabled = !busy,
                    onClick = onCreate,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.CreateNewFolder, null, Modifier.size(18.dp))
                    Text(tr("创建并检出新分支..."), Modifier.padding(start = 8.dp))
                }

                if (currentBranch.isNotBlank()) {
                    Text(tr("当前：$currentBranch"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (busy) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) { MochiMorphIndicator(Modifier.size(20.dp), size = 20.dp) }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextAction(enabled = !busy, onClick = onDismiss) { Text(tr("关闭")) }
        },
    )
}

@Composable
private fun CreateBranchDialog(
    name: String,
    onNameChange: (String) -> Unit,
    busy: Boolean,
    message: String?,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
) {
    WorkbenchDialog(
        onDismissRequest = { if (!busy) onBack() },
        title = { Text(tr("创建并检出新分支")) },
        text = {
            Column {
                Text(tr("基于当前 HEAD 创建一个新的本地分支，并在创建成功后立即切换过去。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                WorkbenchField(
                    value = name,
                    onValueChange = onNameChange,
                    label = { Text(tr("分支名")) },
                    placeholder = { Text(tr("例如 feature/git-branch-switcher")) },
                    singleLine = true,
                    enabled = !busy,
                    leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, null) },
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text(tr("首版只支持基于当前 HEAD 创建并切换。")) },
                )
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (busy) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) { MochiMorphIndicator(Modifier.size(20.dp), size = 20.dp) }
                }
            }
        },
        confirmButton = {
            TextAction(
                enabled = !busy && name.isNotBlank(),
                onClick = onConfirm,
            ) { Text(tr("创建并切换")) }
        },
        dismissButton = {
            TextAction(enabled = !busy, onClick = onBack) { Text(tr("返回")) }
        },
    )
}

@Composable
private fun BlockedDialog(
    result: GitBaseline.SwitchResult?,
    currentBranch: String,
    targetBranch: String,
    busy: Boolean,
    onCommitAndSwitch: () -> Unit,
    onCancel: () -> Unit,
) {
    val untracked = result?.issue == GitBaseline.SwitchIssue.UNTRACKED_OVERWRITE
    val files = result?.affectedFiles.orEmpty().ifEmpty {
        result?.dirtyFiles.orEmpty().map { it.path }
    }
    WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = { if (!busy) onCancel() },
        icon = {
            Icon(
                Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(tr("提交更改以切换分支")) },
        text = {
            Column {
                Text(
                    if (untracked) {
                        tr("你对以下未跟踪文件的更改将被检出操作覆盖：")
                    } else {
                        tr("你对以下文件的更改将被检出操作覆盖：")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Text(tr("请先提交当前更改，再继续切换到 $targetBranch。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (currentBranch.isNotBlank()) {
                    Text(tr("当前分支：$currentBranch"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(tr("受影响文件"),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
                    items(files.take(30)) { path ->
                        Text(
                            path,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
                if (files.size > 30) {
                    Text(tr("以及其他 ${files.size - 30} 个文件"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextAction(enabled = !busy, onClick = onCommitAndSwitch) {
                Text(tr("提交并切换分支..."))
            }
        },
        dismissButton = {
            TextAction(enabled = !busy, onClick = onCancel) { Text(tr("取消")) }
        },
    )
}

@Composable
private fun ConflictsBlockedDialog(
    result: GitBaseline.SwitchResult?,
    targetBranch: String,
    busy: Boolean,
    onResolveConflicts: () -> Unit,
    onCancel: () -> Unit,
) {
    val files = result?.affectedFiles.orEmpty().ifEmpty {
        result?.dirtyFiles.orEmpty().map { it.path }
    }
    WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = { if (!busy) onCancel() },
        icon = {
            Icon(
                Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text(tr("存在未解决的合并冲突")) },
        text = {
            Column {
                Text(
                    tr("仓库仍有未解决的冲突，请先处理再切换到 $targetBranch。"),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (files.isNotEmpty()) {
                    Text(tr("受影响文件"),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
                        items(files.take(30)) { path ->
                            Text(
                                path,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                    if (files.size > 30) {
                        Text(tr("以及其他 ${files.size - 30} 个文件"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextAction(enabled = !busy, onClick = onResolveConflicts) {
                Text(tr("解决冲突"))
            }
        },
        dismissButton = {
            TextAction(enabled = !busy, onClick = onCancel) { Text(tr("取消")) }
        },
    )
}

@Composable
private fun CommitAndSwitchDialog(
    currentBranch: String,
    targetBranch: String,
    dirtyFiles: List<GitBaseline.ChangedFile>,
    commitMessage: String,
    onMessageChange: (String) -> Unit,
    hasIdentity: Boolean,
    busy: Boolean,
    message: String?,
    onGenerate: () -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text(tr("提交更改")) },
        text = {
            Column {
                Text(tr("提交完成后，将自动继续切换到 $targetBranch。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
                Text(tr("当前分支：$currentBranch"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(tr("目标分支：$targetBranch"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Text(tr("更改 · ${dirtyFiles.size} 个文件"),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 120.dp)) {
                    items(dirtyFiles.take(20), key = { it.path }) { file ->
                        Text(
                            "${file.status.ifBlank { "M" }}  ${file.path}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!hasIdentity) {
                    Text(tr("当前没有可用的 Git 提交身份，请先配置 user.name 和 user.email。"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                    )
                }
                WorkbenchField(
                    value = commitMessage,
                    onValueChange = onMessageChange,
                    label = { Text(tr("提交消息")) },
                    placeholder = { Text(tr("留空以自动生成提交消息")) },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    supportingText = {
                        Text(tr("这次会默认提交当前 workspace 内的全部未提交更改。"))
                    },
                )
                TextAction(
                    enabled = !busy && hasIdentity,
                    onClick = onGenerate,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (commitMessage.isBlank()) tr("生成提交消息") else tr("重新生成"))
                }
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (busy) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) { MochiMorphIndicator(Modifier.size(20.dp), size = 20.dp) }
                }
            }
        },
        confirmButton = {
            TextAction(enabled = !busy && hasIdentity, onClick = onConfirm) {
                Text(tr("提交并切换分支"))
            }
        },
        dismissButton = {
            TextAction(enabled = !busy, onClick = onCancel) { Text(tr("返回")) }
        },
    )
}
