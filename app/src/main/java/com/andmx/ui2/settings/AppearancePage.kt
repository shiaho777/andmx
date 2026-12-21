package com.andmx.ui2.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.andmx.settings.BackgroundTint
import com.andmx.settings.ProviderSettings
import com.andmx.settings.SettingsStore
import com.andmx.ui2.theme.*
import kotlinx.coroutines.launch

internal typealias SaveAppearance = ((ProviderSettings) -> ProviderSettings) -> Unit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearancePage(onBack: () -> Unit) {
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
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppearanceCard("应用主题", Icons.Outlined.Contrast) {
                    ThemeModeSelector(prefs.themeMode, LocalAccentPalette.current, prefs.backgroundTint) { mode ->
                        save { it.copy(themeMode = mode) }
                    }
                }
                AppearanceCard { AccentSettings(prefs, save) }
                FontSettings(prefs, save)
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
    Column(Modifier.fillMaxWidth().background(colors.surface, Chrome.panel).padding(10.dp)) {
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

@Composable
internal fun AppearanceTabs(labels: List<String>, selected: Int, select: (Int) -> Unit) {
    SlidingChoices(labels.map(::tr), selected, onSelect = select)
}

private val presets = listOf(
    "米白" to AccentPalette.Ivory, "浅蓝" to AccentPalette.PaleBlue,
    "浅绿" to AccentPalette.Mint, "浅粉" to AccentPalette.Blush,
    "烟紫" to AccentPalette.Lavender, "灰阶" to AccentPalette.Gray,
)

@Composable
private fun AccentSettings(prefs: ProviderSettings, save: SaveAppearance) {
    val c = MaterialTheme.colorScheme
    val systemAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val system = prefs.dynamicColor && systemAvailable
    val palette = AccentPalette.fromHex(prefs.accent)
    val active = presets.indexOfFirst { it.second == palette }
    val custom = active == -1 && !system
    var editing by rememberSaveable { mutableStateOf(false) }
    val subtitle = when {
        system -> tr("系统取色")
        custom -> "#" + prefs.accent.removePrefix("#").uppercase()
        palette == AccentPalette.Gray -> tr("灰阶")
        else -> tr(presets[active].first) + " · #" + palette.pale.accentHex()
    }
    Column(Modifier.padding(horizontal = 6.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val heading = @Composable { Text(tr("主题色"), style = MaterialTheme.typography.titleSmall) }
                val detail = @Composable { Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
                if (maxWidth < 174.dp * LocalDensity.current.fontScale) {
                    Column(Modifier.padding(vertical = 4.dp)) { heading(); detail() }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        heading()
                        detail()
                    }
                }
            }
            if (prefs.dynamicColor || palette != AccentPalette.Default || prefs.backgroundTint != BackgroundTint.Standard) {
                TextButton(onClick = { save { it.copy(accent = "", dynamicColor = false, backgroundTint = BackgroundTint.Standard) } }) {
                    Text(tr("恢复默认"))
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            val count = if (maxWidth >= 336.dp && LocalDensity.current.fontScale < 1.32f) 6 else 3
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                presets.chunked(count).forEach { group ->
                    Row(Modifier.fillMaxWidth()) {
                        group.forEach { (label, option) ->
                            val selected = !system && palette == option
                            Column(
                                Modifier.weight(1f).clip(Chrome.inset).choice(selected) {
                                    val accent = if (option == AccentPalette.Gray) "gray" else option.pale.accentHex()
                                    save { it.copy(accent = accent, dynamicColor = false) }
                                }.padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(Modifier.size(50.dp).then(if (selected) Modifier.border(2.dp, c.primary, Chrome.panel) else Modifier),
                                    contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(40.dp).background(option.pale, Chrome.inset), contentAlignment = Alignment.Center) {
                                        Icon(
                                            androidx.compose.ui.res.painterResource(com.andmx.R.drawable.ic_launcher_foreground),
                                            null, Modifier.requiredSize(60.dp), tint = option.deep,
                                        )
                                    }
                                    if (selected) Icon(Icons.Filled.CheckCircle, null,
                                        Modifier.align(Alignment.BottomEnd).size(17.dp).background(c.surface, androidx.compose.foundation.shape.CircleShape),
                                        tint = c.primary)
                                }
                                Text(tr(label), style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) c.primary else c.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { editing = true }, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColors(containerColor = if (custom) c.primaryContainer else Color.Transparent)) {
                Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr("自定义"))
            }
            if (systemAvailable) {
                TextButton(onClick = { save { it.copy(dynamicColor = true) } }, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(containerColor = if (system) c.primaryContainer else Color.Transparent)) {
                    if (system) Icon(Icons.Filled.CheckCircle, null, Modifier.size(16.dp))
                    Text(tr("系统取色"))
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.outlineVariant.copy(alpha = .5f))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tabs = @Composable {
                AppearanceTabs(listOf("柔和", "标准", "浓郁"), prefs.backgroundTint.ordinal) { index ->
                    save { it.copy(backgroundTint = BackgroundTint.entries[index]) }
                }
            }
            if (maxWidth >= 300.dp && LocalDensity.current.fontScale < 1.2f) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("底色浓度"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Box(Modifier.fillMaxWidth(.68f)) { tabs() }
                }
            } else {
                Column {
                    Text(tr("底色浓度"), style = MaterialTheme.typography.titleSmall)
                    tabs()
                }
            }
        }
    }
    if (editing) {
        val initial = parseAccentHex(prefs.customAccent) ?: parseAccentHex(prefs.accent) ?: palette.pale
        AccentEditor(initial, prefs.backgroundTint, dismiss = { editing = false }) { value ->
            val hex = value.accentHex()
            save { it.copy(accent = hex, customAccent = hex, dynamicColor = false) }
            editing = false
        }
    }
}
