package com.andmx.ui2.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.MochiMorphBox
import ui.feice.mochi.basic.MochiMorphBoxDefaults
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.shape.MochiExpressiveShapes
import ui.feice.mochi.shape.rememberMochiAnimatedCornerShape

@Composable
internal fun DestinationTile(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    compact: Boolean = false,
) {
    val palette = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val corners = rememberMochiAnimatedCornerShape(when {
        pressed -> 12.dp
        compact -> 18.dp
        else -> 16.dp
    })
    val ink = if (accent) palette.onPrimaryContainer else palette.onSurface
    MochiSurface(
        modifier = modifier.clickable(source, null, role = Role.Button, onClick = onClick),
        shape = corners,
        color = if (accent) palette.primaryContainer else palette.surface,
    ) {
        if (compact) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MochiMorphBox(
                    shape = when {
                        pressed -> MochiExpressiveShapes.Circle
                        accent -> MochiExpressiveShapes.Cookie6Sided
                        else -> MochiExpressiveShapes.Square
                    },
                    colors = if (accent) MochiMorphBoxDefaults.colors(palette.primary, palette.onPrimary)
                        else MochiMorphBoxDefaults.colors(palette.primaryContainer, palette.onPrimaryContainer),
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(icon, null, Modifier.size(20.dp), tint = if (accent) palette.onPrimary else palette.onPrimaryContainer)
                }
                Spacer(Modifier.height(6.dp))
                Text(title, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(icon, null, Modifier.size(22.dp), tint = ink)
                Text(title, style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
