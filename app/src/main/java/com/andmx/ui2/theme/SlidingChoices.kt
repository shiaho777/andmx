package com.andmx.ui2.theme

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.utils.MochiHapticProfile

@Composable
internal fun Modifier.choice(selected: Boolean, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val view = LocalView.current
    return controlFeedback(source, .965f)
        .selectable(selected, source, indication = null, enabled = enabled, role = Role.RadioButton) {
            if (!selected) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onClick()
        }
}

@Composable
internal fun SlidingChoices(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    if (labels.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    if (selected !in labels.indices) {
        Row(modifier.fillMaxWidth().selectableGroup()) {
            labels.forEachIndexed { index, label ->
                Box(
                    Modifier.weight(1f).clip(Chrome.inset).choice(false, enabled) { onSelect(index) }.heightIn(min = 48.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = MaterialTheme.typography.labelLarge) }
            }
        }
        return
    }
    MochiSegmentedControl(
        selectedIndex = selected,
        onSelect = onSelect,
        items = remember(labels) { labels.toImmutableList() },
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        colors = MochiSegmentedDefaults.colors(
            track = colors.surface,
            thumb = colors.primaryContainer,
            selectedContent = colors.onPrimaryContainer,
            content = colors.onSurfaceVariant,
        ),
        behavior = MochiSegmentedDefaults.behavior(
            height = 46.dp,
            segmentPadding = 6.dp,
            gel = 0f,
            trail = 0f,
            pressScale = .96f,
            hapticProfile = MochiHapticProfile.Rich,
        ),
    )
}
