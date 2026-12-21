package com.andmx.ui2.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.Chrome

@Composable
fun TurnProcessRow(
    fold: TurnProcessFolding.Fold,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ProcessHeader(
        icon = Icons.Outlined.History,
        expanded = expanded,
        onToggle = onToggle,
        modifier = modifier.padding(horizontal = Chrome.gutter, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.surface, Chrome.inset),
    ) {
        Text(
            text = fold.label().split(" · ").joinToString(" · ") { tr(it) },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
    }
}
