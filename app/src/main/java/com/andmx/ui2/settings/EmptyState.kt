package com.andmx.ui2.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiMorphBox
import ui.feice.mochi.basic.MochiMorphBoxDefaults
import ui.feice.mochi.shape.MochiExpressiveShapes

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        MochiEmptyState(
            title = tr(title),
            message = tr(message),
            icon = {
                MochiMorphBox(
                    shape = MochiExpressiveShapes.Cookie9Sided,
                    modifier = Modifier.size(68.dp),
                    colors = MochiMorphBoxDefaults.colors(colors.primaryContainer, colors.onPrimaryContainer),
                ) {
                    Icon(icon, null, Modifier.size(34.dp), tint = colors.onPrimaryContainer)
                }
            },
        )
    }
}
