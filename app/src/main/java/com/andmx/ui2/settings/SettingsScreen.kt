package com.andmx.ui2.settings

import ui.feice.mochi.navigation.MochiNavDisplay
import ui.feice.mochi.navigation.MochiPageTransition
import ui.feice.mochi.navigation.mochiNavSource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.remember
import com.andmx.ui2.settings.pages.AdvancedSettings
import com.andmx.ui2.settings.pages.DiagnosticsItem
import com.andmx.exec.alpine.RuntimeRecovery
import androidx.compose.ui.platform.LocalContext
import ui.feice.mochi.navigation.MochiLargeTitleScaffold
import com.andmx.ui2.theme.settleContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Anchor
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.andmx.ui2.product.LocalOpenProductIntro
import com.andmx.ui2.product.PreviewUpdatePage
import com.andmx.ui2.product.ProductPrivacyPage
import com.andmx.ui2.settings.pages.AboutPage
import com.andmx.ui2.settings.pages.AlpineRecoverySection
import com.andmx.ui2.settings.pages.ApprovalRulesSection
import com.andmx.ui2.settings.pages.AutomationsPage
import com.andmx.ui2.settings.pages.BrowserSettingsPage
import com.andmx.ui2.settings.pages.ChatDisplayPage
import com.andmx.ui2.settings.pages.CodePreviewPage
import com.andmx.ui2.settings.pages.CommandPage
import com.andmx.ui2.settings.pages.ComputerUsePage
import com.andmx.ui2.settings.pages.GeneralPage
import com.andmx.ui2.settings.pages.HooksPage
import com.andmx.ui2.settings.pages.IndexPage
import com.andmx.ui2.settings.pages.McpPage
import com.andmx.ui2.settings.pages.MemoryViewerPage
import com.andmx.ui2.settings.pages.ModelPage
import com.andmx.ui2.settings.pages.ModelTrajectoryPage
import com.andmx.ui2.settings.pages.PersonalizationPage
import com.andmx.ui2.settings.pages.PluginPage
import com.andmx.ui2.settings.pages.ShortcutsPage
import com.andmx.ui2.settings.pages.SkillsPage
import com.andmx.ui2.settings.pages.SubAgentPage
import com.andmx.ui2.settings.pages.UsagePage
import com.andmx.ui2.settings.pages.WorkspaceIgnorePage
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.Chrome
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListSection

enum class SettingsPage(val title: String, val icon: ImageVector) {
    HOME("设置", Icons.Outlined.Tune),
    APPEARANCE("外观", Icons.Outlined.Palette),
    GENERAL("常规", Icons.Outlined.Tune),
    CHAT("对话显示", Icons.AutoMirrored.Outlined.List),
    AI("AI 行为", Icons.Outlined.SmartToy),
    EXTENSIONS("扩展", Icons.Outlined.Extension),
    WORKSPACE("工作环境", Icons.Outlined.Terminal),
    TOOLS("工具与权限", Icons.Outlined.Security),
    INSIGHTS("用量与诊断", Icons.Outlined.QueryStats),
    HELP("关于与更多", Icons.Outlined.Info),
    PERSONALIZATION("个性化", Icons.Outlined.Person),
    CODE_PREVIEW("代码预览", Icons.Outlined.Code),
    MODEL("模型", Icons.Outlined.Dns),
    SKILLS("技能", Icons.Outlined.Bolt),
    SUBAGENT("子智能体", Icons.Outlined.SmartToy),
    MCP("MCP 服务器", Icons.Outlined.Storage),
    PLUGIN("插件", Icons.Outlined.Extension),
    COMMAND("命令", Icons.Outlined.Terminal),
    AUTOMATIONS("自动化", Icons.Outlined.Alarm),
    HOOKS("Hooks", Icons.Outlined.Anchor),
    BROWSER("浏览器控制", Icons.Outlined.Language),
    COMPUTER("Android Use", Icons.Outlined.PhoneAndroid),
    SHORTCUTS("键盘快捷键", Icons.Outlined.Keyboard),
    WORKSPACE_SEARCH("工作区搜索", Icons.Outlined.Search),
    INDEX("索引库", Icons.AutoMirrored.Outlined.ManageSearch),
    USAGE("使用统计", Icons.Outlined.QueryStats),
    MODEL_TRAJECTORY("模型调用轨迹", Icons.Outlined.QueryStats),
    MEMORY("记忆", Icons.Outlined.Storage),
    QUICK_START("快速入门", Icons.Outlined.PlayCircleOutline),
    PRIVACY("隐私与权限", Icons.Outlined.Security),
    UPDATES("应用更新", Icons.Outlined.Download),
    ABOUT("关于", Icons.Outlined.Info),
}

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onClose: () -> Unit = {},
    initialPage: SettingsPage = SettingsPage.HOME,
    onOpenRuns: (() -> Unit)? = null,
    onCollaborate: (() -> Unit)? = null,
) {
    var stack by rememberSaveable(initialPage) { mutableStateOf(listOf(initialPage.name)) }
    val page = SettingsPage.valueOf(stack.last())
    val openIntro = LocalOpenProductIntro.current
    val open: (SettingsPage) -> Unit = { next ->
        if (next == SettingsPage.QUICK_START) openIntro()
        else if (next != page) stack = stack + next.name
    }
    val backFromPage: () -> Unit = {
        if (stack.size == 1) onClose() else stack = stack.dropLast(1)
    }
    BackHandler(enabled = stack.size == 1, onBack = backFromPage)
    MochiNavDisplay(
        backStack = stack,
        onBack = backFromPage,
        modifier = modifier.fillMaxSize(),
        source = { it },
        pageTransition = { MochiPageTransition.MaterialContainerTransform },
        windowGlass = false,
    ) { name ->
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .then(if (name == page.name) Modifier else Modifier.clearAndSetSemantics {}),
        ) {
            SettingsContent(SettingsPage.valueOf(name), open, backFromPage, onClose, onOpenRuns, onCollaborate)
        }
    }
}

@Composable
private fun SettingsContent(
    target: SettingsPage,
    open: (SettingsPage) -> Unit,
    backFromPage: () -> Unit,
    onClose: () -> Unit,
    onOpenRuns: (() -> Unit)?,
    onCollaborate: (() -> Unit)?,
) {
    when (target) {
        SettingsPage.HOME -> SettingsHome(onOpen = open, onClose = onClose)
        SettingsPage.GENERAL -> GeneralPage(backFromPage, open)
        SettingsPage.CHAT -> ChatDisplayPage(backFromPage)
        SettingsPage.APPEARANCE -> AppearancePage(backFromPage) { open(SettingsPage.CODE_PREVIEW) }
        SettingsPage.AI, SettingsPage.EXTENSIONS, SettingsPage.WORKSPACE, SettingsPage.TOOLS,
        SettingsPage.INSIGHTS, SettingsPage.HELP -> {
            SettingsScaffold(target.title, backFromPage) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = Chrome.maxReadingWidth)
                            .fillMaxWidth().padding(vertical = 12.dp),
                    ) {
                        val groups = settingsSections(target, com.andmx.android.Workbench.read().slim)
                        Column(Modifier.padding(horizontal = Chrome.gutter)) {
                            SettingsList(groups.filterNot { it.first == "高级" }, open)
                            if (target == SettingsPage.TOOLS) ApprovalRulesSection()
                            if (target == SettingsPage.INSIGHTS) {
                                SettingsGroup("诊断信息") { DiagnosticsItem() }
                            }
                            if (target == SettingsPage.WORKSPACE) {
                                val context = LocalContext.current
                                val recoveryNeeded = remember(context) {
                                    RuntimeRecovery.safe(context) || RuntimeRecovery.issue(context) != null
                                }
                                AdvancedSettings(initiallyOpen = recoveryNeeded) {
                                    SettingsGroup("运行环境") {
                                        AlpineRecoverySection()
                                        if (onCollaborate != null) {
                                            SettingsItem(Icons.Outlined.Terminal, "跨设备协作", onClick = onCollaborate)
                                        }
                                    }
                                }
                            }
                            val advanced = groups.filter { it.first == "高级" }
                            if (advanced.isNotEmpty()) {
                                AdvancedSettings { SettingsList(advanced, open) }
                            }
                        }
                    }
                }
            }
        }
        SettingsPage.PERSONALIZATION -> PersonalizationPage(backFromPage)
        SettingsPage.CODE_PREVIEW -> CodePreviewPage(backFromPage)
        SettingsPage.MODEL -> ModelPage(backFromPage)
        SettingsPage.SKILLS -> SkillsPage(onBack = backFromPage, onCloseSettings = onClose)
        SettingsPage.SUBAGENT -> SubAgentPage(backFromPage)
        SettingsPage.MCP -> McpPage(backFromPage)
        SettingsPage.PLUGIN -> PluginPage(backFromPage)
        SettingsPage.COMMAND -> CommandPage(backFromPage)
        SettingsPage.AUTOMATIONS -> AutomationsPage(backFromPage, open, onOpenRuns)
        SettingsPage.HOOKS -> HooksPage(backFromPage)
        SettingsPage.BROWSER -> BrowserSettingsPage(backFromPage)
        SettingsPage.COMPUTER -> ComputerUsePage(backFromPage)
        SettingsPage.SHORTCUTS -> ShortcutsPage(backFromPage)
        SettingsPage.WORKSPACE_SEARCH -> WorkspaceIgnorePage(backFromPage)
        SettingsPage.INDEX -> IndexPage(backFromPage)
        SettingsPage.USAGE -> UsagePage(backFromPage)
        SettingsPage.MODEL_TRAJECTORY -> ModelTrajectoryPage(backFromPage)
        SettingsPage.MEMORY -> MemoryViewerPage(backFromPage)
        SettingsPage.QUICK_START -> Unit
        SettingsPage.PRIVACY -> ProductPrivacyPage(backFromPage, navigate = open)
        SettingsPage.UPDATES -> PreviewUpdatePage(backFromPage)
        SettingsPage.ABOUT -> AboutPage(backFromPage)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsHome(
    onOpen: (SettingsPage) -> Unit,
    onClose: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val slim = com.andmx.android.Workbench.read().slim
    val filtered = findSettings(query, slim)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        MochiLargeTitleScaffold(
            title = tr("设置"),
            modifier = Modifier.widthIn(max = Chrome.maxReadingWidth).fillMaxSize(),
            background = MaterialTheme.colorScheme.background,
            navigationIcon = {
                ActionIcon(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("返回"))
                }
            },
            searchBar = {
                ResourceSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = tr("搜索设置"),
                )
            },
        ) {
            if (filtered.isEmpty()) {
                MochiEmptyState(
                    title = tr("没有找到相关设置"),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    icon = { Icon(Icons.AutoMirrored.Outlined.ManageSearch, null, Modifier.size(48.dp)) },
                )
            } else {
                Column(Modifier.settleContent(query.isBlank())) {
                    SettingsList(filtered, onOpen, concise = query.isBlank())
                }
            }
        }
    }
}

@Composable
private fun SettingsList(
    groups: List<Pair<String, List<SettingsPage>>>,
    onOpen: (SettingsPage) -> Unit,
    concise: Boolean = false,
) {
    val rowModifier = if (concise && LocalDensity.current.fontScale <= 1.15f) {
        Modifier.heightIn(max = 60.dp)
    } else Modifier
    groups.forEachIndexed { index, (title, items) ->
        MochiListSection(
            header = title.takeIf { !concise && it.isNotBlank() }?.let { tr(it) },
            modifier = Modifier.padding(top = if (concise && index == 0) 0.dp else 16.dp),
            colors = MochiListDefaults.colors(container = MaterialTheme.colorScheme.surface),
        ) {
            items.forEach { item ->
                key(item) {
                    if (concise) {
                        SettingsItem(
                            item.icon, item.title,
                            onClick = { onOpen(item) },
                            modifier = rowModifier.settingsSource(item),
                        )
                    } else {
                        SettingsLink(item) { onOpen(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.settingsSource(page: SettingsPage) =
    mochiNavSource(page.name, 16.dp, MaterialTheme.colorScheme.surface)

@Composable
internal fun SettingsLink(page: SettingsPage, open: () -> Unit) {
    val slim = com.andmx.android.Workbench.read().slim
    SettingsItem(
        icon = page.icon,
        title = page.title,
        subtitle = settingsDescription(page, slim),
        modifier = Modifier.settingsSource(page),
        onClick = open,
    )
}
