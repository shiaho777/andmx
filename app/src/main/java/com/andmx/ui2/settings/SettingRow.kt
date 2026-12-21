package com.andmx.ui2.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.SwitchDefaults
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.SlidingChoices
import com.andmx.ui2.theme.controlFeedback
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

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
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(tr(title), style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(
                    tr(description),
                    style = MaterialTheme.typography.bodySmall,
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
        Switch(
            checked = checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = colors.primaryContainer,
                checkedThumbColor = colors.onPrimaryContainer,
                checkedBorderColor = colors.onPrimaryContainer.copy(alpha = .45f),
            ),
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
            .padding(vertical = 12.dp)
    ) {
        Text(tr(title), style = MaterialTheme.typography.bodyLarge)
        if (description != null) {
            Text(
                tr(description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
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
internal fun SettingsPanel(title: String, content: @Composable () -> Unit) {
    SettingsGroup(title) {
        Column(
            Modifier.fillMaxWidth().clip(Chrome.panel).background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
            content()
        }
    }
}

@Composable
fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Text(
            tr(title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp, bottom = 7.dp)
        )
        content()
    }
}
