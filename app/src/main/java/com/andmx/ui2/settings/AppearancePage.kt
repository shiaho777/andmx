package com.andmx.ui2.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.settings.ProviderSettings
import com.andmx.settings.SettingsStore
import com.andmx.ui2.theme.*
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.list.MochiListSection

internal typealias SaveAppearance = ((ProviderSettings) -> ProviderSettings) -> Unit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearancePage(onBack: () -> Unit, onCodePreview: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { SettingsStore(context) }
    val settings by store.settings.collectAsState(initial = null)
    val prefs = settings ?: return
    val scope = rememberCoroutineScope()
    val save: SaveAppearance = { change -> scope.launch { store.updateAppearance(change) } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { backAppBar(tr("外观"), onBack) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = Chrome.maxReadingWidth).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = Chrome.gutter, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppearanceCard("应用主题", Icons.Outlined.Contrast) {
                    ThemeModeSelector(prefs.themeMode) { mode ->
                        save { it.copy(themeMode = mode) }
                    }
                }
                FontSettings(prefs, save)
                MochiListSection { SettingsLink(SettingsPage.CODE_PREVIEW, onCodePreview) }
            }
        }
    }
}

@Composable
internal fun AppearanceCard(
    title: String? = null,
    icon: ImageVector? = null,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    MochiSurface(Modifier.fillMaxWidth(), shape = Chrome.panel, color = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            if (title != null) {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = colors.primary)
                    Text(tr(title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    action()
                }
                HorizontalDivider(Modifier.padding(horizontal = 6.dp).padding(bottom = 10.dp),
                    color = colors.outlineVariant.copy(alpha = .5f))
            }
            content()
        }
    }
}

@Composable
internal fun AppearanceTabs(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    SlidingChoices(labels.map(::tr), selected, onSelect = select)
}
