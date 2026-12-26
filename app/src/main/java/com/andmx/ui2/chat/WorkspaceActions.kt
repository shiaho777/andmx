package com.andmx.ui2.chat

import android.content.Context
import com.andmx.agent.attempt
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import com.andmx.ui2.settings.tr
import com.andmx.workspace.ProjectManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

internal class WorkspaceActions(
    private val viewModelScope: CoroutineScope,
    private val _error: MutableStateFlow<String?>,
    private val context: Context,
    private val projectManager: ProjectManager,
    private val remoteStore: com.andmx.workspace.RemoteWorkspaceStore,
    private val settingsStore: SettingsStore,
    private val providerStore: ProviderStore,
    private val activeWorktree: () -> com.andmx.workspace.LocalWorktree?,
) {
    private val gitBaseline = com.andmx.workspace.GitBaseline(context, worktreeProvider = { activeWorktree() })
    private val commitMessageGenerator = com.andmx.workspace.CommitMessageGenerator()
    private val _gitInfo = MutableStateFlow<com.andmx.workspace.GitBaseline.GitInfo?>(null)
    val gitInfo: StateFlow<com.andmx.workspace.GitBaseline.GitInfo?> = _gitInfo.asStateFlow()
    /** 刷新当前工作区的 git 信息（分支、变更）。Alpine 失败时回退到主机 .git 探测。 */
    fun resetGitInfo() { _gitInfo.value = null }

    fun refreshGitInfo() {
        viewModelScope.launch {
            _gitInfo.value = workspaceExecPath()?.let { path ->
                attempt { gitBaseline.collectWorkspaceGitInfo(path) }
                    .getOrNull()
                    ?.takeIf { it.isRepo && it.branch.isNotBlank() }
            }
        }
    }

    /** 列出本地分支（供分支切换 UI）。 */
    suspend fun listBranches(): List<com.andmx.workspace.GitBaseline.BranchInfo> {
        val execPath = workspaceExecPath()
        if (execPath != null) {
            val fromGuest = attempt { gitBaseline.listBranches(execPath) }.getOrDefault(emptyList())
            if (fromGuest.isNotEmpty()) return fromGuest
        }
        val host = projectManager.hostPath.value
        if (host != null && !projectManager.isRemote) {
            return attempt { gitBaseline.listHostBranches(host) }.getOrDefault(emptyList())
        }
        return emptyList()
    }

    /** 切换或新建分支，完成后刷新 git 信息。 */
    fun checkoutBranch(name: String, create: Boolean, onDone: (Boolean, String) -> Unit) {
        switchBranch(name, create) { onDone(it.ok, it.message) }
    }

    fun switchBranch(
        name: String,
        create: Boolean,
        onDone: (com.andmx.workspace.GitBaseline.SwitchResult) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(
                    com.andmx.workspace.GitBaseline.SwitchResult(
                        ok = false,
                        message = tr("未选择工作区"),
                        issue = com.andmx.workspace.GitBaseline.SwitchIssue.UNKNOWN,
                    )
                )
                return@launch
            }
            val result = attempt { gitBaseline.switchBranch(path, name, create) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.SwitchResult(
                        ok = false,
                        message = it.message ?: tr("执行失败"),
                        issue = com.andmx.workspace.GitBaseline.SwitchIssue.UNKNOWN,
                    )
                }
            if (result.ok) refreshGitInfo()
            else result.gitInfo?.let { _gitInfo.value = it }
            onDone(result)
        }
    }

    fun commitAndSwitchBranch(
        name: String,
        create: Boolean,
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.SwitchResult) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(
                    com.andmx.workspace.GitBaseline.SwitchResult(
                        ok = false,
                        message = tr("未选择工作区"),
                        issue = com.andmx.workspace.GitBaseline.SwitchIssue.UNKNOWN,
                    )
                )
                return@launch
            }
            val result = attempt { gitBaseline.commitAndSwitch(path, name, create, message) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.SwitchResult(
                        ok = false,
                        message = it.message ?: tr("执行失败"),
                        issue = com.andmx.workspace.GitBaseline.SwitchIssue.UNKNOWN,
                    )
                }
            if (result.ok) refreshGitInfo()
            else result.gitInfo?.let { _gitInfo.value = it }
            onDone(result)
        }
    }

    /** 选择工作区目录（侧边栏工作区选择器调用）。 */
    fun workspaceExecPath(): String? {
        activeWorktree()?.let { return it.path }
        if (projectManager.hostPath.value == null) return null
        return if (projectManager.isRemote) {
            projectManager.currentRemoteSpec()?.remotePath?.ifBlank { null }
                ?: projectManager.hostPath.value
        } else {
            projectManager.guestMountPath
        }
    }

    fun selectProject(path: String) {

        if (path.startsWith("ssh://")) {
            val spec = projectManager.currentRemoteSpec()?.takeIf { it.workspaceUri == path }
                ?: remoteStore.profiles.value.firstOrNull { it.workspaceUri == path }
            if (spec == null) {
                _error.value = "SSH 配置已失效，请重新连接"
                return
            }
            attempt {
                projectManager.selectRemoteProject(spec)
                remoteStore.setActive(spec.id)
            }.onFailure { _error.value = "SSH 凭据不可用，请检查连接设置" }
            return
        }
        remoteStore.clearActive()
        projectManager.selectProject(path)
    }

    /** 建议的工作区根目录（供选择器快捷入口）。 */
    fun suggestedRoots(): List<String> = projectManager.suggestedRoots()

    /** 空状态工作区菜单候选：最近 + 建议根目录。 */
    fun workspaceCandidates(): List<String> = projectManager.workspaceCandidates()

    suspend fun listChangedFiles(): List<com.andmx.workspace.GitBaseline.ChangedFile> {
        val path = workspaceExecPath() ?: return emptyList()
        return attempt { gitBaseline.listChangedFiles(path) }.getOrDefault(emptyList())
    }

    fun fileDiff(pathInRepo: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(tr("未选择工作区"))
                return@launch
            }
            val diff = attempt { gitBaseline.fileDiff(path, pathInRepo) }
                .getOrElse { it.message ?: tr("读取差异失败") }
            onDone(diff)
        }
    }

    fun hasGitConflicts(onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            val conflicts = if (path == null) emptyList()
            else attempt { gitBaseline.conflictedFiles(path) }.getOrDefault(emptyList())
            onDone(conflicts.isNotEmpty())
        }
    }

    fun conflictOps(): com.andmx.ui2.files.ConflictOps {
        fun pathOrEmpty() = workspaceExecPath().orEmpty()
        return com.andmx.ui2.files.ConflictOps(
            listFiles = { gitBaseline.conflictedFiles(pathOrEmpty()) },
            readFile = { p -> gitBaseline.readConflictFileText(pathOrEmpty(), p) },
            resolveFile = { p, content -> gitBaseline.resolveFile(pathOrEmpty(), p, content) },
            markResolved = { p ->
                val result = gitBaseline.markResolved(pathOrEmpty(), p)
                refreshGitInfo()
                result
            },
            removeFile = { p ->
                val result = gitBaseline.removeResolved(pathOrEmpty(), p)
                refreshGitInfo()
                result
            },
            continueOperation = {
                val result = gitBaseline.continueOperation(pathOrEmpty())
                refreshGitInfo()
                result
            },
            operation = { gitBaseline.mergeOperation(pathOrEmpty()) },
        )
    }

    fun generateCommitMessage(
        targetBranch: String? = null,
        onDone: (Result<String>) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(Result.failure(IllegalStateException("未选择工作区")))
                return@launch
            }
            val settings = settingsStore.settings.firstOrNull()
            val providers = providerStore.providers.firstOrNull().orEmpty()
            val provider = providers.firstOrNull { it.id == settings?.activeProviderId && it.enabled }
                ?: providerStore.primary.firstOrNull()
            if (provider == null || settings == null || !settings.hasSelection) {
                onDone(Result.failure(IllegalStateException("请先选择模型")))
                return@launch
            }
            val files = attempt { gitBaseline.listChangedFiles(path) }.getOrDefault(emptyList())
            val stat = attempt { gitBaseline.diffStat(path) }.getOrDefault("")
            val branch = _gitInfo.value?.branch.orEmpty()
            val result = commitMessageGenerator.generate(
                provider = provider,
                model = settings.model,
                branch = branch,
                files = files,
                diffStat = stat,
                targetBranch = targetBranch,
            )
            onDone(result)
        }
    }

    fun pushBranch(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(
                    com.andmx.workspace.GitBaseline.PushResult(
                        ok = false,
                        message = tr("未选择工作区"),
                    )
                )
                return@launch
            }
            val result = attempt { gitBaseline.push(path) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.PushResult(false, it.message ?: tr("推送失败"))
                }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun fetchRemote(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.PushResult(false, tr("未选择工作区")))
                return@launch
            }
            val result = attempt { gitBaseline.fetch(path) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.PushResult(false, it.message ?: tr("获取失败"))
                }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun pullRemote(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.PushResult(false, tr("未选择工作区")))
                return@launch
            }
            val result = attempt { gitBaseline.pull(path) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.PushResult(false, it.message ?: tr("拉取失败"))
                }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun setGitIdentity(
        name: String,
        email: String,
        onDone: (com.andmx.workspace.GitBaseline.BaselineResult) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.BaselineResult(false, tr("未选择工作区")))
                return@launch
            }
            val result = attempt { gitBaseline.setIdentity(path, name, email) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.BaselineResult(false, it.message ?: tr("保存身份失败"))
                }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun commitWorkspace(
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.CommitResult) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.CommitResult(false, tr("未选择工作区")))
                return@launch
            }
            val result = attempt { gitBaseline.commitWorkspace(path, message) }
                .getOrElse { com.andmx.workspace.GitBaseline.CommitResult(false, it.message ?: tr("提交失败")) }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun commitAndPush(
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.CommitResult, com.andmx.workspace.GitBaseline.PushResult?) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.CommitResult(false, tr("未选择工作区")), null)
                return@launch
            }
            val pair = attempt { gitBaseline.commitAndPush(path, message) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.CommitResult(false, it.message ?: tr("提交失败")) to null
                }
            pair.first.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            pair.second?.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (pair.first.ok) refreshGitInfo()
            onDone(pair.first, pair.second)
        }
    }

    fun loadCommitGraph(onDone: (List<com.andmx.workspace.CommitNode>) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(emptyList())
                return@launch
            }
            onDone(attempt { gitBaseline.commitGraph(path) }.getOrDefault(emptyList()))
        }
    }

    fun loadCommitLog(onDone: (List<String>) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(emptyList())
                return@launch
            }
            onDone(attempt { gitBaseline.commitLogRaw(path) }.getOrDefault(emptyList()))
        }
    }

    fun remoteProfilesSnapshot(): List<com.andmx.workspace.RemoteWorkspaceSpec> = remoteStore.profiles.value

    fun trustRemote(spec: com.andmx.workspace.RemoteWorkspaceSpec, proof: com.andmx.workspace.HostProof) {
        remoteStore.trust(spec, proof)
    }

    fun saveRemoteProfile(spec: com.andmx.workspace.RemoteWorkspaceSpec) {
        attempt { remoteStore.upsert(spec) }.onFailure { _error.value = "SSH 凭据不可用，未保存配置" }
    }

    fun deleteRemoteProfile(id: String) {
        attempt { remoteStore.delete(id) }.onFailure { _error.value = "SSH 配置删除失败" }
    }

    fun connectRemote(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        onDone: (com.andmx.workspace.RemoteConnectResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = remoteStore.connect(spec)
            onDone(result)
        }
    }

    fun listRemoteDir(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        path: String,
        onDone: (List<com.andmx.exec.remote.RemoteDirEntry>) -> Unit,
    ) {
        viewModelScope.launch {
            val entries = attempt { remoteStore.listRemoteDir(spec, path) }
                .getOrDefault(emptyList())
            onDone(entries)
        }
    }

    fun openRemoteWorkspace(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        remotePath: String,
        onDone: (com.andmx.workspace.RemoteConnectResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = attempt { remoteStore.openRemoteWorkspace(projectManager, spec, remotePath) }.getOrElse {
                ensureActive()
                com.andmx.workspace.RemoteConnectResult(false, "无法保存 SSH 工作区，请检查凭据", emptyList())
            }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun probeRemote(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        onDone: (com.andmx.workspace.RemoteProbeResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = remoteStore.probe(spec)
            onDone(result)
        }
    }

    fun clearActiveRemote() {
        remoteStore.clearActive()
    }

    fun setActiveRemote(id: String?) {
        remoteStore.setActive(id)
    }

    fun currentRemoteSpec(): com.andmx.workspace.RemoteWorkspaceSpec? =
        projectManager.currentRemoteSpec() ?: remoteStore.activeRemote
}
