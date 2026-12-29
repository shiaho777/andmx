package com.andmx.ui2.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow

@Composable
fun SettingsItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    showArrow: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    MochiListRow(
        title = tr(title),
        subtitle = subtitle?.let { tr(it) },
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        chevron = showArrow,
        leadingStyle = MochiListLeadingStyle.Tile,
        leadingSize = 36.dp,
        leading = {
            if (subtitle == null) {
                Icon(icon, null, Modifier.size(24.dp), tint = colors.onSurfaceVariant)
            } else {
                MochiListIconTile(colors.primaryContainer, contentColor = colors.onPrimaryContainer, size = 36.dp, cornerRadius = 12.dp) {
                    Icon(icon, null, Modifier.size(20.dp), tint = colors.onPrimaryContainer)
                }
            }
        },
    )
}
