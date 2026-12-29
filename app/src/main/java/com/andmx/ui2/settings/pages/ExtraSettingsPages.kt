package com.andmx.ui2.settings.pages

import androidx.compose.material.icons.outlined.Add
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListDefaults
import com.andmx.ui2.settings.SettingsPage
import com.andmx.ui2.settings.SettingsLink
import com.andmx.ui2.settings.SettingsItem
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiDropdown
import ui.feice.mochi.basic.MochiDropdownDefaults
import ui.feice.mochi.basic.MochiItem
import com.andmx.ui2.theme.PrimaryAction
import com.andmx.ui2.theme.WorkbenchField
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.andmx.agent.WebFetchCache
import com.andmx.agent.hooks.HookTrustStore
import com.andmx.agent.hooks.ProjectHooks
import com.andmx.agent.plugins.PluginSystem
import com.andmx.computeruse.MediaProjectionManagerHolder
import com.andmx.computeruse.ScreenCaptureService
import com.andmx.data.CronAutomationEntity
import com.andmx.data.CronStore
import com.andmx.exec.PersistentShell
import com.andmx.exec.files.GuestFs
import com.andmx.settings.ProviderSettings
import com.andmx.settings.SettingsStore
import com.andmx.ui2.chat.SessionShortcuts
import com.andmx.ui2.settings.SettingsGroup
import com.andmx.ui2.settings.SwitchRow
import com.andmx.ui2.settings.backAppBar
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.OutlinedAction
import com.andmx.ui2.theme.TextAction
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.WorkspaceAccess
import com.andmx.workspace.WorkspaceIgnore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import ui.feice.mochi.m3.M3Switch
import ui.feice.mochi.utils.MochiHapticProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationsPage(onBack: () -> Unit, open: (SettingsPage) -> Unit, onOpenRuns: (() -> Unit)?) {
    val context = LocalContext.current
    val store = remember { CronStore(context) }
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val items by produceState(emptyList<CronAutomationEntity>(), tick) {
        value = withContext(Dispatchers.IO) { runCatching { store.list() }.getOrDefault(emptyList()) }
    }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    var title by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var cron by remember { mutableStateOf("0 9 * * *") }
    var recurring by remember { mutableStateOf(true) }
    var conversationId by remember { mutableStateOf(0L) }
    var createNote by remember { mutableStateOf("") }
    val conversations by produceState(emptyList<com.andmx.data.ConversationEntity>(), tick) {
        value = withContext(Dispatchers.IO) {
            val dao = com.andmx.data.AndmxDatabase.get(context).dao()
            (dao.conversationsByArchived(false) + dao.conversationsByArchived(true))
                .sortedByDescending { maxOf(it.updatedAt, it.createdAt) }
                .take(30)
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { backAppBar(tr("自动化"), onBack) },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            var creating by rememberSaveable { mutableStateOf(false) }
            MochiListSection(colors = MochiListDefaults.colors(container = MaterialTheme.colorScheme.surface)) {
                if (onOpenRuns != null) {
                    SettingsItem(Icons.Outlined.PlayCircleOutline, "运行中心", "查看子代理、后台任务与工作流", onClick = onOpenRuns)
                }
                SettingsItem(
                    Icons.Outlined.Add,
                    if (creating) "取消" else "新建定时任务",
                    showArrow = false,
                    onClick = { creating = !creating; createNote = "" },
                )
            }
            if (creating) SettingsGroup(tr("新建")) {
                WorkbenchField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(tr("标题")) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true,
                )
                WorkbenchField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text(tr("到点要做的事")) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                WorkbenchField(
                    value = cron,
                    onValueChange = { cron = it },
                    label = { Text(tr("cron，分 时 日 月 周")) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true,
                )
                SwitchRow(title = tr("重复"), checked = recurring, onCheckedChange = { recurring = it })
                if (conversations.isNotEmpty()) {
                    var picking by remember { mutableStateOf(false) }
                    val selected = conversations.indexOfFirst { it.id == conversationId }.coerceAtLeast(0)
                    val options = remember(conversations) {
                        conversations.map { MochiItem(it.title.ifBlank { tr("新任务") }) }.toImmutableList()
                    }
                    MochiDropdown(
                        expanded = picking,
                        onExpandedChange = { picking = it },
                        items = options,
                        selectedIndex = selected,
                        onItemClick = { index -> conversationId = conversations[index].id },
                        behavior = MochiDropdownDefaults.behavior(hapticProfile = MochiHapticProfile.Rich),
                        modifier = Modifier.fillMaxWidth(),
                        menuWidth = 284.dp,
                    ) {
                        Text(
                            tr("跑在：${options[selected].label}"),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(Icons.Outlined.KeyboardArrowDown, null)
                    }
                }
                PrimaryAction(
                    onClick = {
                        val target = conversations.firstOrNull { it.id == conversationId }?.id ?: conversations.firstOrNull()?.id ?: 0L
                        if (target <= 0L || title.isBlank() || prompt.isBlank()) {
                            createNote = tr("需要标题、内容和一个已有会话")
                            return@PrimaryAction
                        }
                        scope.launch {
                            val (_, err) = withContext(Dispatchers.IO) {
                                store.create(target, title.trim(), prompt.trim(), cron.trim(), null, recurring, null, null, null, "")
                            }
                            createNote = err ?: tr("已添加")
                            if (err == null) {
                                title = ""
                                prompt = ""
                                creating = false
                                tick++
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text(tr("添加定时任务")) }
                if (createNote.isNotBlank()) Text(createNote, modifier = Modifier.padding(top = 8.dp))
            }
            if (items.isEmpty() && !creating) {
                Text(tr("还没有定时任务。"), modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items.forEach { item ->
                Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                buildString {
                                    append(item.cronExpr.ifBlank { tr("闲时") })
                                    append(" · ")
                                    append(item.lifecycleStatus)
                                    if (item.nextRunAt > 0) append(" · 下次 ${fmt.format(Date(item.nextRunAt))}")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        M3Switch(
                            checked = item.enabled && item.lifecycleStatus == "active",
                            onCheckedChange = { on ->
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        store.update(item.id, null, null, null, null, null, null, null, on)
                                    }
                                    tick++
                                }
                            },
                            hapticProfile = MochiHapticProfile.Rich,
                        )
                    }
                    TextAction(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { store.delete(item.id) }
                            tick++
                        }
                    }) { Text(tr("删除")) }
                }
            }
            AdvancedSettings {
                AutomationOptions()
                MochiListSection(
                    modifier = Modifier.padding(top = 16.dp),
                    colors = MochiListDefaults.colors(container = MaterialTheme.colorScheme.surface),
                ) {
                    SettingsLink(SettingsPage.HOOKS) { open(SettingsPage.HOOKS) }
                }
            }
        }
    }
}

private val hookEvents = listOf(
    "SessionStart",
    "UserPromptSubmit",
    "PreToolUse",
    "PermissionRequest",
    "PostToolUse",
    "PostToolUseFailure",
    "PreCompact",
    "PostCompact",
    "Stop",
)

private data class UserHookDraft(
    val event: String,
    val command: String,
    val matcher: String,
    val name: String,
    val timeoutMs: String = "60000",
    val async: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HooksPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val fs = remember { GuestFs(context) }
    val system = remember { PluginSystem(context, fs, PersistentShell(context)) }
    val scope = rememberCoroutineScope()
    val path = "/root/.andmx/hooks.json"
    var drafts by remember { mutableStateOf(listOf<UserHookDraft>()) }
    var note by remember { mutableStateOf("") }
    val projectManager = remember { ProjectManager(context) }
    val access = remember { WorkspaceAccess(context) }
    val hostPath by projectManager.hostPath.collectAsState()
    val trustRevision by HookTrustStore.revision.collectAsState()
    var projectRefresh by remember { mutableIntStateOf(0) }
    var projectLoaded by remember { mutableStateOf(false) }
    val pluginHooks by produceState(emptyMap<String, List<PluginSystem.HookEntry>>()) {
        value = withContext(Dispatchers.IO) { runCatching { system.allHooks() }.getOrDefault(emptyMap()) }
    }
    val projectSnapshot by produceState<ProjectHooks.Snapshot?>(null, hostPath, trustRevision, projectRefresh) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ProjectHooks.load(access, ProjectHooks.workspaceKey(projectManager))
            }.getOrNull()
        }
        projectLoaded = true
    }
    androidx.compose.runtime.LaunchedEffect(path) {
        drafts = withContext(Dispatchers.IO) { readUserHooks(fs, path) }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { backAppBar("Hooks", onBack) },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            Text(tr("用户钩子写在 hooks.json。匹配器是工具名上的正则，留空则对该事件的全部工具生效。下次会话加载时读入。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingsGroup(tr("项目钩子 (.andmx/hooks.json)")) {
                Text(
                    tr("项目钩子随仓库分发，默认不执行。信任绑定到当前文件内容，文件一旦修改会重新要求审查。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                val snapshot = projectSnapshot
                when {
                    hostPath.isNullOrBlank() -> {
                        Text(tr("未打开工作区。"), modifier = Modifier.padding(top = 8.dp))
                    }
                    !projectLoaded -> {
                        Text(tr("正在读取项目钩子…"), modifier = Modifier.padding(top = 8.dp))
                    }
                    snapshot == null -> {
                        Text(tr("当前项目没有 .andmx/hooks.json。"), modifier = Modifier.padding(top = 8.dp))
                    }
                    else -> {
                        val previousHash = HookTrustStore.trustedHash(snapshot.workspaceKey)
                        val status = when {
                            snapshot.trusted -> tr("项目钩子已信任，将随会话加载执行。")
                            previousHash != null -> tr("钩子文件已变更，需要重新审查后才能执行。")
                            else -> tr("项目钩子未信任，不会执行。审查后点击信任。")
                        }
                        Text(
                            status,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Text(
                            tr("文件指纹") + " " + snapshot.fingerprint.take(16),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (snapshot.hooks.isEmpty()) {
                            Text(tr("文件里没有可执行的有效钩子。"), modifier = Modifier.padding(top = 8.dp))
                        }
                        snapshot.hooks.forEach { hook ->
                            Text(
                                "${hook.name} (${hook.event})",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            if (hook.matcher.isNotBlank()) {
                                Text(tr("匹配器 ${hook.matcher}"), style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                hook.command,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedAction(
                                enabled = !snapshot.trusted && snapshot.hooks.isNotEmpty(),
                                onClick = {
                                    HookTrustStore.trust(snapshot.workspaceKey, snapshot.fingerprint)
                                    note = tr("已信任项目钩子")
                                },
                            ) { Text(tr("信任并启用")) }
                            OutlinedAction(
                                enabled = snapshot.trusted || previousHash != null,
                                onClick = {
                                    HookTrustStore.revoke(snapshot.workspaceKey)
                                    note = tr("已撤销项目钩子信任")
                                },
                                modifier = Modifier.padding(start = 8.dp),
                            ) { Text(tr("撤销信任")) }
                            TextAction(onClick = { projectRefresh++ }) { Text(tr("刷新")) }
                        }
                    }
                }
            }
            SettingsGroup(tr("用户配置")) {
                drafts.forEachIndexed { index, draft ->
                    WorkbenchField(
                        value = draft.name,
                        onValueChange = { next -> drafts = drafts.replaceAt(index, draft.copy(name = next)) },
                        label = { Text(tr("名称")) },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        singleLine = true,
                    )
                    Text(tr("事件"), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    hookEvents.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { event ->
                                TextAction(onClick = { drafts = drafts.replaceAt(index, draft.copy(event = event)) }) {
                                    Text(if (draft.event == event) "● $event" else event)
                                }
                            }
                        }
                    }
                    WorkbenchField(
                        value = draft.matcher,
                        onValueChange = { next -> drafts = drafts.replaceAt(index, draft.copy(matcher = next)) },
                        label = { Text(tr("匹配器")) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        singleLine = true,
                    )
                    WorkbenchField(
                        value = draft.command,
                        onValueChange = { next -> drafts = drafts.replaceAt(index, draft.copy(command = next)) },
                        label = { Text(tr("命令")) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    WorkbenchField(
                        value = draft.timeoutMs,
                        onValueChange = { next -> drafts = drafts.replaceAt(index, draft.copy(timeoutMs = next.filter { it.isDigit() })) },
                        label = { Text(tr("超时（秒）")) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        singleLine = true,
                    )
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("异步"), modifier = Modifier.weight(1f))
                        M3Switch(
                            checked = draft.async,
                            onCheckedChange = { on -> drafts = drafts.replaceAt(index, draft.copy(async = on)) },
                            hapticProfile = MochiHapticProfile.Rich,
                        )
                    }
                    TextAction(onClick = { drafts = drafts.filterIndexed { i, _ -> i != index } }) { Text(tr("删除")) }
                }
                Row(Modifier.padding(top = 8.dp)) {
                    OutlinedAction(onClick = {
                        drafts = drafts + UserHookDraft("PreToolUse", "", "", "")
                    }) { Text(tr("添加")) }
                    OutlinedAction(
                        onClick = {
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) { writeUserHooks(fs, path, drafts) }
                                note = if (saved) "已写入 $path" else tr("写入失败")
                            }
                        },
                        modifier = Modifier.padding(start = 8.dp),
                    ) { Text(tr("保存")) }
                }
                if (note.isNotBlank()) Text(note, modifier = Modifier.padding(top = 8.dp))
            }
            SettingsGroup(tr("插件钩子")) {
                if (pluginHooks.isEmpty()) {
                    Text(tr("没有已启用的插件钩子。"), modifier = Modifier.padding(top = 8.dp))
                }
                pluginHooks.forEach { (event, entries) ->
                    Text(event, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                    entries.forEach { hook ->
                        Text(hook.name.ifBlank { hook.command }, style = MaterialTheme.typography.bodyMedium)
                        if (hook.matcher.isNotBlank()) {
                            Text(tr("匹配器 ${hook.matcher}"), style = MaterialTheme.typography.bodySmall)
                        }
                        Text(tr("超时 ${hook.timeoutMs} ms"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            hook.command,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun List<UserHookDraft>.replaceAt(index: Int, value: UserHookDraft): List<UserHookDraft> =
    mapIndexed { i, item -> if (i == index) value else item }

private fun readUserHooks(fs: GuestFs, path: String): List<UserHookDraft> {
    if (!fs.exists(path)) return emptyList()
    val raw = runCatching { fs.readText(path) }.getOrDefault("")
    val arr = runCatching { JSONArray(raw) }.getOrElse {
        runCatching { JSONObject(raw).optJSONArray("hooks") }.getOrNull()
    } ?: return emptyList()
    return buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val command = obj.optString("command")
            if (command.isBlank()) continue
            add(
                UserHookDraft(
                    event = obj.optString("event"),
                    command = command,
                    matcher = obj.optString("matcher"),
                    name = obj.optString("name"),
                    timeoutMs = (
                        obj.optLong("timeout", 0L).takeIf { it > 0 }
                            ?: (obj.optLong("timeout_ms", obj.optLong("timeoutMs", 60_000L)) / 1000L)
                        ).coerceAtLeast(1L).toString(),
                    async = obj.optBoolean("async"),
                ),
            )
        }
    }
}

private fun writeUserHooks(fs: GuestFs, path: String, drafts: List<UserHookDraft>): Boolean {
    val arr = JSONArray()
    drafts.filter { it.command.isNotBlank() && it.event.isNotBlank() }.forEach { draft ->
        arr.put(
            JSONObject()
                .put("event", draft.event.trim())
                .put("command", draft.command)
                .put("matcher", draft.matcher.trim())
                .put("name", draft.name)
                .put("timeout", draft.timeoutMs.toLongOrNull()?.coerceAtLeast(1L) ?: 60L)
                .put("timeout_ms", (draft.timeoutMs.toLongOrNull()?.coerceAtLeast(1L) ?: 60L) * 1000L)
                .put("async", draft.async),
        )
    }
    return runCatching { fs.writeText(path, arr.toString(2)) }.isSuccess
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComputerUsePage(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var refresh by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val accessibility by produceState(false, refresh) { value = readAccessibilityEnabled(context) }
    val grant by MediaProjectionManagerHolder.grants.collectAsState()
    val store = remember { SettingsStore(context) }
    val settings by store.settings.collectAsState(initial = ProviderSettings())
    val scope = rememberCoroutineScope()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { backAppBar("Android Use", onBack) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)) {
            SettingsGroup(tr("控制")) {
                SwitchRow(
                    title = tr("启用 Android Use"),
                    description = tr("关闭后，新会话不再提供屏幕操作工具。"),
                    checked = settings.androidUseEnabled,
                    onCheckedChange = { on ->
                        if (!on) ScreenCaptureService.stop(context)
                        scope.launch { store.update { it.copy(androidUseEnabled = on) } }
                    },
                )
                val control by com.andmx.computeruse.ScreenControl.changes.collectAsState()
                if (grant != null) {
                    StatusLine("当前操作", if (control.paused) "已暂停" else control.target.ifBlank { "等待操作" })
                    OutlinedAction(onClick = { com.andmx.computeruse.ScreenControl.pause(!control.paused) }) {
                        Text(if (control.paused) "恢复并重新观察" else "暂停并接管")
                    }
                }
            }
            SettingsGroup(tr("权限")) {
                OutlinedAction(onClick = {
                    context.startActivity(Intent(context, com.andmx.computeruse.ControlCheckActivity::class.java))
                }, modifier = Modifier.fillMaxWidth()) { Text("在测试页检查权限") }
                StatusLine(tr("无障碍服务"), if (accessibility) tr("已开启") else tr("未开启"))
                StatusLine(tr("屏幕录制"), if (grant != null) tr("这次运行已授权") else tr("尚未授权"))
                Text(tr("无障碍用来点击、滑动和读取当前界面。屏幕录制只在这次运行里有效，进程退出后需要重新允许。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
                OutlinedAction(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                ) { Text(tr("打开无障碍设置")) }
                OutlinedAction(
                    onClick = {
                        if (grant != null) {
                            ScreenCaptureService.stop(context)
                        } else context.startActivity(
                            Intent(context, com.andmx.ui2.MainActivity2::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                putExtra(com.andmx.ui2.MainActivity2.EXTRA_REQUEST_PROJECTION, true)
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text(if (grant != null) tr("停止屏幕录制") else tr("允许屏幕录制")) }
            }
        }
    }
}

private fun readAccessibilityEnabled(context: android.content.Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    return enabled.contains("com.andmx.computeruse.AndmxAccessibilityService")
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore(context) }
    val s by store.settings.collectAsState(initial = ProviderSettings())
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { backAppBar(tr("浏览器控制"), onBack) },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            SettingsGroup(tr("控制")) {
                SwitchRow(
                    title = tr("开启网页抓取"),
                    description = tr("关闭后，新会话不再提供 WebFetch 和网页搜索。"),
                    checked = s.browserControlEnabled,
                    onCheckedChange = { on -> scope.launch { store.update { it.copy(browserControlEnabled = on) } } },
                )
            }
            SettingsGroup(tr("浏览器数据")) {
                Text(
                    tr("当前记住了 ${WebFetchCache.count()} 条网页正文，15 分钟后过期。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(tr("清除抓取缓存"), style = MaterialTheme.typography.bodyLarge)
                        Text(tr("清掉 15 分钟内记住的网页正文。下次抓取会重新打开页面。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedAction(onClick = {
                        val removed = WebFetchCache.clear()
                        note = if (removed == 0) tr("缓存本来就是空的") else "已清除 $removed 条网页抓取缓存"
                    }) { Text(tr("清除")) }
                }
                if (note.isNotBlank()) {
                    Text(note, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShortcutsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore(context) }
    val settings by store.settings.collectAsState(initial = ProviderSettings())
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf<String?>(null) }
    val overrides = remember(settings.shortcutBindings) { SessionShortcuts.parse(settings.shortcutBindings) }
    val shown = SessionShortcuts.commands.filter { item ->
        val binding = overrides[item.id] ?: item.defaultBinding
        query.isBlank() ||
            tr(item.label).contains(query, ignoreCase = true) ||
            binding.contains(query, ignoreCase = true)
    }
    fun save(next: Map<String, String>) {
        scope.launch { store.update { it.copy(shortcutBindings = SessionShortcuts.serialize(next)) } }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { backAppBar(tr("键盘快捷键"), onBack) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .onPreviewKeyEvent { event ->
                    val id = recording ?: return@onPreviewKeyEvent false
                    val combo = SessionShortcuts.format(event) ?: return@onPreviewKeyEvent false
                    if (combo == "Esc") {
                        recording = null
                        return@onPreviewKeyEvent true
                    }
                    if (combo == "Backspace") {
                        save(overrides - id)
                    } else {
                        if (SessionShortcuts.commands.any { it.id == id && it.scope == "全局" } && '+' !in combo) {
                            return@onPreviewKeyEvent true
                        }
                        save(overrides + (id to combo))
                    }
                    recording = null
                    true
                },
        ) {
            Text(
                if (recording == null) tr("点某一行，再按外接键盘上的新按键。Esc 取消。")
                else tr("正在录制，按下新的快捷键。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WorkbenchField(
                value = query,
                onValueChange = { query = it },
                label = { Text(tr("搜索快捷键")) },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                singleLine = true,
            )
            if (shown.isEmpty()) {
                Text(tr("没有匹配的命令"), modifier = Modifier.padding(top = 16.dp))
            }
            shown.forEach { item ->
                val binding = overrides[item.id] ?: item.defaultBinding
                val custom = overrides.containsKey(item.id)
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(tr(item.label), style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (recording == item.id) tr("请按键…") else "$binding (${tr(item.scope)})",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextAction(onClick = { recording = item.id }) { Text(tr(if (recording == item.id) tr("录制中") else tr("改键"))) }
                    if (custom) {
                        TextAction(onClick = { save(overrides - item.id) }) { Text(tr("恢复")) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceIgnorePage(onBack: () -> Unit) {
    val context = LocalContext.current
    val fs = remember { GuestFs(context) }
    val project = remember { ProjectManager(context) }
    val scope = rememberCoroutineScope()
    val path = "${project.guestMountPath}/${WorkspaceIgnore.FILE_NAME}"
    var text by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val dirty = text != saved
    androidx.compose.runtime.LaunchedEffect(path) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching { fs.readText(path, limit = 256 * 1024) }.getOrDefault("")
        }
        text = loaded
        saved = loaded
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { backAppBar(tr("工作区搜索"), onBack) },
    ) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).fillMaxSize()) {
            Text(tr("在 .andmxignore 中设置搜索时要排除的文件和目录。每行一条规则，语法与 .gitignore 相同。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WorkbenchField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedAction(
                    onClick = {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { fs.writeText(path, text) }.isSuccess
                            }
                            if (ok) {
                                saved = text
                                note = "已写入 $path"
                            } else {
                                note = tr("写入失败")
                            }
                        }
                    },
                    enabled = dirty,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (dirty) tr("保存") else tr("已保存")) }
                OutlinedAction(
                    onClick = {
                        if (!text.contains("# 默认排除")) {
                            text += "\n# 默认排除\n.gradle/\nbuild/\n*.apk\n"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("补上默认排除")) }
                OutlinedAction(
                    onClick = {
                        scope.launch {
                            val gitignore = withContext(Dispatchers.IO) {
                                val gitPath = "${project.guestMountPath}/.gitignore"
                                if (!fs.exists(gitPath)) "" else runCatching {
                                    fs.readText(gitPath, limit = 64 * 1024)
                                }.getOrDefault("")
                            }
                            if (gitignore.isBlank()) {
                                note = tr("当前工作区没有 .gitignore")
                            } else if (text.contains("# 从 .gitignore 同步")) {
                                note = tr("已经同步过 .gitignore")
                            } else {
                                text += "\n# 从 .gitignore 同步\n$gitignore"
                                note = tr("已放进编辑框，保存后才会生效")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(tr("同步 .gitignore")) }
            }
            if (note.isNotBlank()) {
                Text(note, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}
