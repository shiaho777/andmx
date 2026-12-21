package com.andmx.ui2.terminal

import com.andmx.exec.alpine.AlpineVm
import com.andmx.workspace.ProjectManager
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.Chrome

import androidx.compose.ui.text.font.FontFamily
import android.graphics.Typeface as AndroidTypeface
import com.andmx.settings.ProviderSettings
import com.andmx.settings.SettingsStore
import com.andmx.ui2.theme.AndMXType

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class SpecialKey(val label: String, val bytes: String)

private val specialKeys = listOf(
    SpecialKey("Tab", "\t"),
    SpecialKey("Esc", "\u001b"),
    SpecialKey("^C", "\u0003"),
    SpecialKey("^D", "\u0004"),
    SpecialKey("^Z", "\u001a"),
    SpecialKey("^L", "\u000c"),
    SpecialKey("←", "\u001b[D"),
    SpecialKey("↑", "\u001b[A"),
    SpecialKey("↓", "\u001b[B"),
    SpecialKey("→", "\u001b[C"),
    SpecialKey("Home", "\u001b[H"),
    SpecialKey("End", "\u001b[F")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    colors: TerminalColors = rememberTerminalColors(),
    worktree: com.andmx.workspace.LocalWorktree? = null,
) {
    val context = LocalContext.current
    val settingsStore = remember { SettingsStore(context) }
    val appSettings by settingsStore.settings.collectAsState(initial = ProviderSettings())
    val terminalFontFamily = remember(appSettings.terminalFontFamily) {
        resolveTerminalFontFamily(appSettings.terminalFontFamily)
    }
    val projects = remember { ProjectManager(context) }
    val kind by projects.workspaceKind.collectAsState()
    val profile by projects.remoteSpecJson.collectAsState()
    val remote = remember(worktree, kind, profile) { if (worktree == null) projects.currentRemoteSpec() else null }
    if (worktree == null && projects.isRemote && remote == null) {
        Text("远端配置不可用，请重新连接")
        return
    }
    val registry = remember(worktree, remote) {
        remote?.let { TerminalSessionRegistry.forRemote(it) } ?: TerminalSessionRegistry.forWorktree(worktree)
    }
    val sessions = registry.sessions
    val activeIndex = registry.activeIndex
    val alpineAvailable = remember(context, worktree, kind) {
        (worktree != null || !ProjectManager(context).isRemote) && AlpineVm.get(context).isAvailable
    }
    var showAlpineOptions by remember(registry) { mutableStateOf(false) }

    fun startAlpine(network: Boolean) {
        registry.newSession(context, alpineNetwork = network)
        showAlpineOptions = false
    }

    fun newSession() {
        if (alpineAvailable) showAlpineOptions = true
        else registry.newSession(context)
    }

    fun closeSession(index: Int) {
        registry.close(index)
        if (registry.sessions.isEmpty()) newSession()
    }

    LaunchedEffect(registry) {
        if (sessions.isEmpty() && alpineAvailable) showAlpineOptions = true
        else if (!alpineAvailable) registry.ensureSession(context)
    }

    val tabCount = sessions.size
    val selectedTab = when {
        tabCount <= 0 -> 0
        activeIndex < 0 -> 0
        activeIndex >= tabCount -> tabCount - 1
        else -> activeIndex
    }

    if (showAlpineOptions) {
        AlertDialog(
            onDismissRequest = { showAlpineOptions = false },
            title = { Text("Alpine Linux") },
            text = { Text("Choose whether this Alpine environment can access the network.") },
            dismissButton = { TextButton(onClick = { startAlpine(false) }) { Text("Offline") } },
            confirmButton = { TextButton(onClick = { startAlpine(true) }) { Text("Allow network") } },
        )
    }

    val active = sessions.getOrNull(selectedTab)
    if (active == null) {
        Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
            if (alpineAvailable) {
                TextButton(onClick = { showAlpineOptions = true }) { Text("Alpine Linux") }
            } else {
                Text(tr("无终端会话"), color = colors.chromeMuted)
            }
        }
        return
    }
    val state by key(active) { active.state.collectAsState() }
    var followOutput by remember(registry) { mutableStateOf(true) }
    var probeRevision by remember(active) { mutableStateOf(0) }
    val health = if (remote != null && state.running) com.andmx.workspace.remoteHealth(remote, probeRevision) else null
    val canSend = state.running && (health == null || health.shell || health.tmux)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .then(if (alpineAvailable) Modifier.statusBarsPadding() else Modifier)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.chrome)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("终端"),
                style = MaterialTheme.typography.titleSmall,
                color = colors.chromeContent,
                modifier = Modifier.padding(start = 12.dp),
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { followOutput = !followOutput }, shape = Chrome.control) {
                Text(
                    if (followOutput) tr("自动跟随") else tr("跟随已暂停"),
                    color = if (followOutput) colors.cursor else colors.chromeMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (alpineAvailable) {
                TextButton(onClick = { registry.close(selectedTab) }) { Text("End session") }
            } else {
                IconButton(onClick = { newSession() }) {
                    Icon(Icons.Outlined.Add, tr("新建终端"), tint = colors.chromeContent)
                }
            }
            if (onClose != null) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, tr("关闭终端"), tint = colors.chromeContent)
                }
            }
        }

        if (tabCount > 1) {
            key(tabCount, selectedTab) {
                ScrollableTabRow(
                    selectedTabIndex = selectedTab,
                    edgePadding = 8.dp,
                    containerColor = colors.chrome,
                    contentColor = colors.chromeContent,
                    divider = {},
                ) {
                    repeat(tabCount) { i ->
                        Tab(
                            selected = i == selectedTab,
                            onClick = { registry.activeIndex = i },
                            selectedContentColor = colors.chromeContent,
                            unselectedContentColor = colors.chromeMuted,
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("终端 ${i + 1}"), style = MaterialTheme.typography.labelMedium)
                                    Box(
                                        Modifier
                                            .padding(start = 6.dp)
                                            .size(18.dp)
                                            .clip(RoundedCornerShape(9.dp))
                                            .clickable { closeSession(i) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            tr("关闭"),
                                            Modifier.size(13.dp),
                                            tint = colors.chromeMuted,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = colors.keyBackground)

        if (remote != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(when {
                    health?.checking == true -> "正在复核连接…"
                    health?.failure != null -> health.failure
                    state.running && !canSend -> "终端不可用"
                    else -> state.status
                }, modifier = Modifier.weight(1f), color = colors.chromeContent)
                if (health != null && !health.checking && !canSend) {
                    TextButton(onClick = { probeRevision++ }) { Text("重新检查") }
                }
                if (!state.running && !state.ended) TextButton(enabled = !state.reconnecting, onClick = { active.reconnect() }) { Text("重新连接") }
                if (state.snapshot.isNotBlank()) {
                    var showSnapshot by remember(active) { mutableStateOf(false) }
                    TextButton(onClick = { showSnapshot = true }) { Text("快照") }
                    if (showSnapshot) AlertDialog(
                        onDismissRequest = { showSnapshot = false },
                        title = { Text("重新附着前的屏幕 · 只读") },
                        text = {
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(state.snapshot, fontFamily = terminalFontFamily,
                                    modifier = Modifier.verticalScroll(rememberScrollState()))
                            }
                        },
                        confirmButton = { TextButton(onClick = { showSnapshot = false }) { Text("关闭") } },
                    )
                }
            }
        }

        TerminalView(
            screen = state.screenText,
            coloredLines = state.coloredLines,
            styledLines = state.styledLines,
            colors = colors,
            fontFamily = terminalFontFamily,
            followOutput = followOutput,
            trimUnusedRows = alpineAvailable,
            modifier = Modifier.weight(1f),
        )

        SpecialKeyRow(
            enabled = canSend,
            colors = colors,
            fontFamily = terminalFontFamily,
            onKey = { active.write(it) },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.chrome)
                .imePadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            var input by remember(active) { mutableStateOf("") }
            CommandInput(
                value = input,
                onValueChange = { input = it },
                onSubmit = {
                    active.write(input + "\n")
                    input = ""
                },
                enabled = canSend,
                colors = colors,
                fontFamily = terminalFontFamily,
            modifier = Modifier.weight(1f)
            )
            IconButton(enabled = canSend, onClick = {
                if (canSend) {
                    active.write(input + "\n")
                    input = ""
                }
            }) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardReturn,
                    tr("发送"),
                    tint = if (canSend) colors.chromeContent else colors.chromeMuted,
                )
            }
        }
    }
}

@Composable
private fun SpecialKeyRow(
    enabled: Boolean,
    colors: TerminalColors,
    fontFamily: FontFamily = FontFamily.Monospace,
    onKey: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.chrome)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        specialKeys.forEach { key ->
            Box(
                Modifier
                    .clip(Chrome.tile)
                    .background(colors.keyBackground)
                    .clickable(enabled = enabled) { onKey(key.bytes) }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    key.label,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = fontFamily),
                    color = if (enabled) colors.keyContent else colors.chromeMuted,
                )
            }
        }
    }
}

@Composable
private fun CommandInput(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    enabled: Boolean,
    colors: TerminalColors,
    fontFamily: FontFamily = FontFamily.Monospace,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .clip(Chrome.inset)
            .background(colors.inputBackground)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        if (value.isEmpty()) {
            Text(
                if (enabled) tr("输入命令…") else tr("终端未运行"),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontFamily),
                color = colors.chromeMuted,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = TextStyle(
                fontFamily = fontFamily,
                fontSize = AndMXType.input.fontSize,
                color = colors.foreground,
            ),
            cursorBrush = SolidColor(colors.cursor),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (enabled) onSubmit() }),
            modifier = Modifier.fillMaxWidth()
        )
    }
}


private fun resolveTerminalFontFamily(name: String): FontFamily {
    val raw = name.trim()
    if (raw.isEmpty()) return FontFamily.Monospace
    val first = raw.split(',').map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return FontFamily.Monospace
    return try {
        val tf = AndroidTypeface.create(first, AndroidTypeface.NORMAL) ?: return FontFamily.Monospace
        FontFamily(tf)
    } catch (_: Throwable) {
        FontFamily.Monospace
    }
}
