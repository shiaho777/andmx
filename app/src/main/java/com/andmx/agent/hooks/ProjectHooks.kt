package com.andmx.agent.hooks

import com.andmx.workspace.ProjectManager
import com.andmx.workspace.WorkspaceAccess

/**
 * Discovery for workspace-owned hooks. The file is read relative to the current
 * workspace root, so local and SSH workspaces both use the same path.
 */
object ProjectHooks {
    const val RELATIVE_PATH = ".andmx/hooks.json"

    data class Snapshot(
        val workspaceKey: String,
        val path: String,
        val raw: String,
        val fingerprint: String,
        val hooks: List<HookSystem.HookConfig>,
        val trusted: Boolean,
    )

    fun workspaceKey(projectManager: ProjectManager): String =
        projectManager.hostPath.value?.takeIf { it.isNotBlank() }
            ?: projectManager.guestMountPath

    suspend fun load(access: WorkspaceAccess, workspaceKey: String): Snapshot? {
        if (workspaceKey.isBlank()) return null
        val path = RELATIVE_PATH
        if (!runCatching { access.exists(path) }.getOrDefault(false)) return null
        val raw = runCatching { access.readText(path) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val fingerprint = HookTrustStore.fingerprint(raw)
        val hooks = HookConfigParser.parse(
            raw = raw,
            source = HookSystem.HookSource.PROJECT,
            cwd = access.guestCwd(),
        )
        return Snapshot(
            workspaceKey = workspaceKey,
            path = access.resolvePath(path),
            raw = raw,
            fingerprint = fingerprint,
            hooks = hooks,
            trusted = HookTrustStore.isTrusted(workspaceKey, fingerprint),
        )
    }
}
