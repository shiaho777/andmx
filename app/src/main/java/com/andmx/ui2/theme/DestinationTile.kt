package com.andmx.ui2.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NorthEast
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
    subtitle: String? = null,
    accent: Boolean = false,
    compact: Boolean = false,
) {
    val palette = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val corners = rememberMochiAnimatedCornerShape(when {
        pressed -> 12.dp
        compact -> 21.dp
        else -> 28.dp
    })
    val ink = if (accent) palette.onPrimaryContainer else palette.onSurface
    MochiSurface(
        modifier = modifier.clickable(source, null, role = Role.Button, onClick = onClick),
        shape = corners,
        color = if (accent) palette.primaryContainer else palette.surface,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = if (compact) 4.dp else 16.dp, vertical = if (compact) 10.dp else 15.dp),
            horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (compact) Arrangement.Center else Arrangement.SpaceBetween) {
                MochiMorphBox(
                    shape = when {
                        pressed -> MochiExpressiveShapes.Circle
                        accent -> MochiExpressiveShapes.Cookie6Sided
                        else -> MochiExpressiveShapes.Square
                    },
                    colors = if (accent) MochiMorphBoxDefaults.colors(palette.primary, palette.onPrimary)
                        else MochiMorphBoxDefaults.colors(palette.primaryContainer, palette.onPrimaryContainer),
                    modifier = Modifier.size(if (compact) 38.dp else 42.dp),
                ) {
                    Icon(icon, null, Modifier.size(22.dp), tint = if (accent) palette.onPrimary else palette.onPrimaryContainer)
                }
                if (!compact) Icon(Icons.Outlined.NorthEast, null, Modifier.size(18.dp), tint = ink)
            }
            Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
            Text(title, style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
                color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!compact && !subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}
