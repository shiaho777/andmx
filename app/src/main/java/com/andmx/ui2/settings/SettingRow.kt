package com.andmx.ui2.settings

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.SlidingChoices
import com.andmx.ui2.theme.controlFeedback
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListSectionHeader
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.m3.M3Switch
import ui.feice.mochi.m3.M3SwitchDefaults
import ui.feice.mochi.utils.MochiHapticProfile

@Composable
fun SettingRow(
    title: String,
    description: String? = null,
    modifier: Modifier = Modifier,
    control: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(tr(title), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
            if (description != null) {
                Text(
                    tr(description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        control?.invoke()
    }
}

@Composable
fun SwitchRow(
    title: String,
    description: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    SettingRow(
        title, description,
        modifier = Modifier.clip(Chrome.inset).controlFeedback(interaction, .99f)
            .toggleable(checked, interaction, indication = null, enabled = enabled,
                role = Role.Switch, onValueChange = onCheckedChange),
    ) {
        M3Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.focusProperties { canFocus = false }.clearAndSetSemantics {},
            enabled = enabled,
            colors = M3SwitchDefaults.colors(
                checkedTrack = colors.primaryContainer,
                checkedThumb = colors.onPrimaryContainer,
                checkedBorder = colors.onPrimaryContainer.copy(alpha = .45f),
            ),
            hapticProfile = MochiHapticProfile.Rich,
        )
    }
}

@Composable
fun StackedSettingRow(
    title: String,
    description: String? = null,
    control: @Composable () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
    ) {
        Text(tr(title), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        if (description != null) {
            Text(
                tr(description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        control()
    }
}

@Composable
fun SegmentedRow(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    SlidingChoices(
        labels = options.map { tr(it.second) },
        selected = options.indexOfFirst { it.first == selected },
        modifier = modifier,
        enabled = enabled,
    ) { onSelect(options[it].first) }
}

@Composable
internal fun ExpandableSettingsPanel(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        MochiListSectionHeader(tr(title))
        MochiSurface(
            shape = MochiRoundedRectangle(20.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) { content() }
        }
    }
}

@Composable
internal fun SettingsPanel(title: String, content: @Composable () -> Unit) {
    MochiListSection(
        header = tr(title),
        modifier = Modifier.padding(top = 18.dp),
        colors = MochiListDefaults.colors(container = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) { content() }
    }
}

@Composable
internal fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit,
) {
    MochiListSection(
        header = tr(title),
        modifier = Modifier.padding(top = 16.dp),
        colors = MochiListDefaults.colors(container = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) { content() }
    }
}
