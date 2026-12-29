package com.andmx.ui2.theme

import ui.feice.mochi.basic.MochiPopoverBox
import ui.feice.mochi.basic.MochiPopoverDefaults
import androidx.compose.foundation.layout.PaddingValues
import ui.feice.mochi.basic.MochiOpenMode
import ui.feice.mochi.basic.MochiAlign
import ui.feice.mochi.utils.MochiHapticProfile
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiDropdownDefaults
import ui.feice.mochi.basic.MochiIconDropdown
import ui.feice.mochi.basic.MochiItem

internal fun menuAction(
    label: String,
    icon: ImageVector,
    divider: Boolean = false,
    destructive: Boolean = false,
    action: () -> Unit,
) = MochiItem(
    label = label,
    icon = { tint -> Icon(icon, null, Modifier.size(20.dp), tint = tint) },
    divider = divider,
    destructive = destructive,
    onClick = action,
)

@Composable
internal fun ActionMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    label: String,
    icon: ImageVector,
    items: List<MochiItem>,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    tonal: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (tonal) colors.onSecondaryContainer else colors.onSurfaceVariant
    MochiIconDropdown(
        expanded = expanded,
        onExpandedChange = onExpandedChange,
        items = items.toImmutableList(),
        onItemClick = { onExpandedChange(false) },
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = label },
        behavior = MochiDropdownDefaults.behavior(
            openMode = MochiOpenMode.Cover,
            align = MochiAlign.End,
            hapticProfile = MochiHapticProfile.Rich,
        ),
        menuWidth = 236.dp,
        size = size,
        colors = MochiDropdownDefaults.iconDropdownColors(
            buttonColor = if (tonal) colors.secondaryContainer else Color.Transparent,
            buttonContentColor = tint,
            panelColor = colors.surfaceContainer,
        ),
    ) {
        Icon(icon, null, Modifier.size(if (tonal) 24.dp else 19.dp), tint = tint)
    }
}

@Composable
internal fun ContentMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    anchor: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 240.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    MochiPopoverBox(
        expanded = expanded,
        onExpandedChange = { if (!it) onDismissRequest() },
        modifier = modifier,
        width = width,
        align = MochiAlign.Start,
        contentPadding = PaddingValues(vertical = 8.dp),
        colors = MochiPopoverDefaults.colors(panel = colors.surfaceContainer, content = colors.onSurface),
        anchor = anchor,
        popover = content,
    )
}
