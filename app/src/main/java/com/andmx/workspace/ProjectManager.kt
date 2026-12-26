package com.andmx.workspace

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.WeakHashMap

enum class WorkspaceKind { LOCAL, REMOTE }

class ProjectManager(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val appContext = context.applicationContext
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val guestMountPath: String = "/root/project"

    private val credentials = SshCredentials(appContext)
    private val state = synchronized(states) {
        states.getOrPut(appContext) {
            val ready = runCatching { credentials.migrate() }.isSuccess
            State(
                MutableStateFlow(prefs.getString(KEY_HOST_PATH, null)),
                MutableStateFlow(runCatching {
                    WorkspaceKind.valueOf(prefs.getString(KEY_KIND, WorkspaceKind.LOCAL.name)!!)
                }.getOrDefault(WorkspaceKind.LOCAL)),
                MutableStateFlow(if (ready) prefs.getString(KEY_REMOTE_SPEC, null) else null),
                MutableStateFlow(loadRecent()),
            )
        }
    }
    private val _hostPath = state.path
    private val _workspaceKind = state.kind
    private val _remoteSpecJson = state.remote
    private val _recentPaths = state.recent

    private val selectedPath = _hostPath.asStateFlow()
    private val selectedKind = _workspaceKind.asStateFlow()

    private fun bound() = TaskWorkspace.current()?.also { it.verify() }

    internal fun bind(id: Long, project: String): TaskWorkspace {
        val path = _hostPath.value
        check(project == (path ?: guestMountPath) || project.isBlank() && path == null) {
            "请先切回任务所属项目: $project"
        }
        val remote = if (_workspaceKind.value == WorkspaceKind.REMOTE) {
            requireNotNull(selectedRemote()) { "SSH 配置不可用" }.also { check(it.workspaceUri == path) }
        } else {
            if (path != null) check(File(path).isDirectory) { "任务目录不可用: $path" }
            null
        }
        val selected = _remoteSpecJson.value
        val directory = path?.takeIf { remote == null }?.let(::File)
        val canonical = directory?.canonicalPath
        return TaskWorkspace(id, path, remote) {
            path == _hostPath.value && selected == _remoteSpecJson.value &&
                (remote != null) == (_workspaceKind.value == WorkspaceKind.REMOTE) &&
                (directory == null || directory.isDirectory && directory.canonicalPath == canonical)
        }
    }

    val hostPath: StateFlow<String?> get() = bound()?.let { it.pathFlow } ?: selectedPath
    val workspaceKind: StateFlow<WorkspaceKind> get() = bound()?.kindFlow ?: selectedKind
    val remoteSpecJson: StateFlow<String?> = _remoteSpecJson.asStateFlow()
    val recentPaths: StateFlow<List<String>> = _recentPaths.asStateFlow()

    private class State(
        val path: MutableStateFlow<String?>,
        val kind: MutableStateFlow<WorkspaceKind>,
        val remote: MutableStateFlow<String?>,
        val recent: MutableStateFlow<List<String>>,
    )

    val hasProject: Boolean get() = hostPath.value != null

    val isRemote: Boolean get() = workspaceKind.value == WorkspaceKind.REMOTE

    val projectName: String
        get() = when {
            isRemote -> remoteLabel()
            else -> displayName(_hostPath.value)
        }

    fun selectProject(path: String) {
        val normalized = path.trimEnd('/')
        prefs.edit()
            .putString(KEY_HOST_PATH, normalized)
            .putString(KEY_KIND, WorkspaceKind.LOCAL.name)
            .remove(KEY_REMOTE_SPEC)
            .apply()
        _hostPath.value = normalized
        _workspaceKind.value = WorkspaceKind.LOCAL
        _remoteSpecJson.value = null
        pushRecent(normalized)
        WorkspaceIndex.get(appContext).onProjectSelected(normalized)
    }

    fun selectRemoteProject(spec: RemoteWorkspaceSpec) {
        val uri = spec.workspaceUri
        val encoded = json.encodeToString(RemoteWorkspaceSpec.serializer(), credentials.protect(spec))
        prefs.edit()
            .putString(KEY_HOST_PATH, uri)
            .putString(KEY_KIND, WorkspaceKind.REMOTE.name)
            .putString(KEY_REMOTE_SPEC, encoded)
            .apply()
        _hostPath.value = uri
        _workspaceKind.value = WorkspaceKind.REMOTE
        _remoteSpecJson.value = encoded
        pushRecent(uri)
    }

    fun currentRemoteSpec(): RemoteWorkspaceSpec? {
        bound()?.let { return it.remote }
        if (!isRemote) return null
        return selectedRemote()
    }

    private fun selectedRemote(): RemoteWorkspaceSpec? {
        val raw = _remoteSpecJson.value ?: return null
        return runCatching {
            credentials.restore(json.decodeFromString(RemoteWorkspaceSpec.serializer(), raw))
        }.getOrNull()
    }

    internal fun selectedProfileId() = _remoteSpecJson.value?.let {
        json.decodeFromString(RemoteWorkspaceSpec.serializer(), it).id
    }

    fun clearProject() {
        prefs.edit()
            .remove(KEY_HOST_PATH)
            .remove(KEY_REMOTE_SPEC)
            .putString(KEY_KIND, WorkspaceKind.LOCAL.name)
            .apply()
        _hostPath.value = null
        _workspaceKind.value = WorkspaceKind.LOCAL
        _remoteSpecJson.value = null
        WorkspaceIndex.get(appContext).onProjectSelected(null)
    }

    fun suggestedRoots(): List<String> {
        val sd = Environment.getExternalStorageDirectory()?.absolutePath ?: "/sdcard"
        return listOf(
            "$sd/Documents",
            "$sd/Download",
            "$sd",
        ).filter { File(it).exists() }
    }

    fun workspaceCandidates(): List<String> {
        val recent = _recentPaths.value
        val suggested = suggestedRoots()
        val current = _hostPath.value
        val out = LinkedHashSet<String>()
        current?.let { out.add(it) }
        recent.forEach { out.add(it) }
        suggested.forEach { out.add(it) }
        return out.toList().filter {
            it.startsWith("ssh://") || File(it).exists() || it == current
        }
    }

    private fun remoteLabel(): String {
        val spec = currentRemoteSpec()
        if (spec != null) return spec.displayName
        val path = _hostPath.value ?: return "远程工作区"
        return displayName(path.removePrefix("ssh://").substringAfter('/').let {
            if (it.startsWith("/")) it else "/$it"
        }.ifBlank { path })
    }

    private fun pushRecent(path: String) {
        val next = (listOf(path) + _recentPaths.value.filter { it != path }).take(MAX_RECENT)
        prefs.edit().putString(KEY_RECENT, next.joinToString("\n")).apply()
        _recentPaths.value = next
    }

    private fun loadRecent(): List<String> {
        val raw = prefs.getString(KEY_RECENT, "") ?: ""
        val current = prefs.getString(KEY_HOST_PATH, null)
        return (raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() } + listOfNotNull(current))
            .distinct()
            .take(MAX_RECENT)
    }



    companion object {
        private val states = WeakHashMap<Context, State>()
        private const val PREFS = "andmx_project"
        private const val KEY_HOST_PATH = "host_path"
        private const val KEY_RECENT = "recent_paths"
        private const val KEY_KIND = "workspace_kind"
        private const val KEY_REMOTE_SPEC = "remote_spec_json"
        private const val MAX_RECENT = 12

        fun displayName(path: String?): String {
            if (path.isNullOrBlank()) return "选择项目"
            if (path.startsWith("ssh://")) {
                val after = path.removePrefix("ssh://")
                val hostPart = after.substringBefore('/')
                val remotePath = after.substringAfter('/', missingDelimiterValue = "")
                val leaf = remotePath.trimEnd('/').substringAfterLast('/').ifBlank { remotePath }
                return listOfNotNull(hostPart.takeIf { it.isNotBlank() }, leaf.takeIf { it.isNotBlank() })
                    .joinToString(":")
                    .ifBlank { path }
            }
            return path.trimEnd('/').substringAfterLast('/').ifBlank { path }
        }
    }
}
