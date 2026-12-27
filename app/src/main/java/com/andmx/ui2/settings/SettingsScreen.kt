package com.andmx.ui2.settings

import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.PageTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Anchor
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.andmx.ui2.product.LocalOpenProductIntro
import com.andmx.ui2.product.PreviewUpdatePage
import com.andmx.ui2.product.ProductPrivacyPage
import com.andmx.ui2.settings.pages.AlpineRecoverySection
import com.andmx.ui2.settings.pages.ApprovalRulesSection
import com.andmx.ui2.settings.pages.ChatDisplayPage
import com.andmx.ui2.settings.pages.AboutPage
import com.andmx.ui2.settings.pages.CodePreviewPage
import com.andmx.ui2.settings.pages.CommandPage
import com.andmx.ui2.settings.pages.GeneralPage
import com.andmx.ui2.settings.pages.PersonalizationPage
import com.andmx.ui2.settings.pages.IndexPage
import com.andmx.ui2.settings.pages.McpPage
import com.andmx.ui2.settings.pages.MemoryViewerPage
import com.andmx.ui2.settings.pages.ModelPage
import com.andmx.ui2.settings.pages.ModelTrajectoryPage
import com.andmx.ui2.settings.pages.PluginPage
import com.andmx.ui2.settings.pages.SkillsPage
import com.andmx.ui2.settings.pages.SubAgentPage
import com.andmx.ui2.settings.pages.AutomationsPage
import com.andmx.ui2.settings.pages.BrowserSettingsPage
import com.andmx.ui2.settings.pages.ComputerUsePage
import com.andmx.ui2.settings.pages.HooksPage
import com.andmx.ui2.settings.pages.ShortcutsPage
import com.andmx.ui2.settings.pages.WorkspaceIgnorePage
import com.andmx.ui2.settings.pages.UsagePage

enum class SettingsPage(val title: String, val icon: ImageVector) {
    HOME("设置", Icons.Outlined.Tune),
    APPEARANCE("外观", Icons.Outlined.Palette),
    GENERAL("常规", Icons.Outlined.Tune),
    CHAT("对话显示", Icons.AutoMirrored.Outlined.List),
    EXTENSIONS("扩展管理", Icons.Outlined.Extension),
    WORKSPACE("工作区与运行环境", Icons.Outlined.Terminal),
    TOOLS("工具与权限", Icons.Outlined.Security),
    INSIGHTS("使用统计与诊断", Icons.Outlined.QueryStats),
    HELP("关于与更新", Icons.Outlined.Info),
    PERSONALIZATION("个性化", Icons.Outlined.Person),
    CODE_PREVIEW("代码预览", Icons.Outlined.Code),
    MODEL("模型设置", Icons.Outlined.Dns),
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
) {
    var stack by rememberSaveable(initialPage) { mutableStateOf(listOf(initialPage.name)) }
    val page = SettingsPage.valueOf(stack.last())
    val openIntro = LocalOpenProductIntro.current
    val state = rememberSaveableStateHolder()
    val open: (SettingsPage) -> Unit = { next ->
        if (next == SettingsPage.QUICK_START) openIntro()
        else if (next != page) stack = stack + next.name
    }
    val backFromPage: () -> Unit = {
        if (stack.size == 1) onClose()
        else {
            state.removeState(stack.last())
            stack = stack.dropLast(1)
        }
    }
    BackHandler(onBack = backFromPage)

    PageTransition(
        targetState = page,
        isRoot = { it == SettingsPage.HOME },
        label = "settingsPage",
        modifier = modifier.fillMaxSize(),
    ) { target ->
        state.SaveableStateProvider(target.name) {
            SettingsContent(target, open, backFromPage, onClose)
        }
    }
}

@Composable
private fun SettingsContent(
    target: SettingsPage,
    open: (SettingsPage) -> Unit,
    backFromPage: () -> Unit,
    onClose: () -> Unit,
) {
    when (target) {
        SettingsPage.HOME -> SettingsHome(onOpen = open, onClose = onClose)
        SettingsPage.GENERAL -> GeneralPage(backFromPage, open)
        SettingsPage.CHAT -> ChatDisplayPage(backFromPage)
        SettingsPage.APPEARANCE -> AppearancePage(backFromPage) { open(SettingsPage.CODE_PREVIEW) }
        SettingsPage.EXTENSIONS, SettingsPage.WORKSPACE, SettingsPage.TOOLS,
        SettingsPage.INSIGHTS, SettingsPage.HELP -> {
            SettingsScaffold(target.title, backFromPage) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = Chrome.maxReadingWidth)
                            .fillMaxWidth().padding(vertical = 12.dp),
                    ) {
                        SettingsList(settingsSections(target, com.andmx.android.Workbench.read().slim), open)
                        if (target == SettingsPage.WORKSPACE) {
                            Column(Modifier.padding(horizontal = Chrome.gutter)) {
                                SettingsGroup("运行环境") { AlpineRecoverySection() }
                            }
                        }
                        if (target == SettingsPage.TOOLS) {
                            Column(Modifier.padding(horizontal = Chrome.gutter)) { ApprovalRulesSection() }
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
        SettingsPage.AUTOMATIONS -> AutomationsPage(backFromPage)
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

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = {
            TopAppBar(
                title = { Text(tr("设置")) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, tr("返回"))
                    }
                },
                colors = settingsTopBarColors(),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = Chrome.maxReadingWidth)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 20.dp),
            ) {
                ResourceSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = tr("搜索设置"),
                    modifier = Modifier.padding(horizontal = Chrome.gutter, vertical = 8.dp),
                )
                if (filtered.isEmpty()) {
                    Text(
                        tr("没有找到相关设置"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                    )
                } else {
                    SettingsList(filtered, onOpen)
                }
            }
        }
    }
}

@Composable
private fun SettingsList(groups: List<Pair<String, List<SettingsPage>>>, onOpen: (SettingsPage) -> Unit) {
    groups.forEach { (title, items) ->
        if (title.isNotBlank()) {
            Text(
                tr(title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Chrome.gutter)
                .clip(Chrome.panel).background(MaterialTheme.colorScheme.surface),
        ) {
            items.forEachIndexed { index, item ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 66.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
                SettingsLink(item) { onOpen(item) }
            }
        }
    }
}

@Composable
internal fun SettingsLink(page: SettingsPage, open: () -> Unit) {
    val slim = com.andmx.android.Workbench.read().slim
    SettingsItem(
        icon = page.icon,
        title = page.title,
        subtitle = settingsDescription(page, slim),
        onClick = open,
    )
}
