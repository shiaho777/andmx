package com.andmx.ui2.settings

import com.andmx.ui2.theme.ContentMenu
import com.andmx.ui2.theme.pressAction
import ui.feice.mochi.shape.MochiRoundedRectangle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.Chrome
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.list.MochiListIconTile
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.m3.M3OutlinedTextField
import ui.feice.mochi.m3.M3OutlinedTextFieldDefaults

@Composable
fun ResourcePageDescription(text: String, modifier: Modifier = Modifier) {
    Text(
        tr(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun ResourceSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    M3OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        shape = MochiRoundedRectangle(16.dp),
        placeholder = { Text(tr(placeholder), style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(22.dp)) },
        trailingIcon = if (value.isEmpty()) null else {
            {
                ActionIcon(onClick = { onValueChange("") }) {
                    Icon(Icons.Outlined.Close, tr("清除"), Modifier.size(18.dp))
                }
            }
        },
        colors = M3OutlinedTextFieldDefaults.colors(
            focusedContainer = colors.surface,
            unfocusedContainer = colors.surfaceContainer,
            focusedIndicator = colors.primary.copy(alpha = .55f),
            unfocusedIndicator = Color.Transparent,
        ),
    )
}

@Composable
fun ResourceFilterDropdown(
    label: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val shape = MochiRoundedRectangle(12.dp)
    ContentMenu(
        expanded = open,
        onDismissRequest = { open = false },
        modifier = modifier,
        width = 236.dp,
        anchor = {
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                modifier = Modifier
                    .clip(shape)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), shape)
                    .pressAction { open = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(selected.ifBlank { label }), style = MaterialTheme.typography.bodyMedium)
                    Icon(
                        Icons.Outlined.KeyboardArrowDown,
                        null,
                        Modifier
                            .size(18.dp)
                            .padding(start = 2.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    ) {
        options.forEach { opt ->
            DropdownMenuItem(
                text = { Text(tr(opt)) },
                onClick = {
                    onSelect(opt)
                    open = false
                },
            )
        }
    }
}

@Composable
fun ResourceSectionHeader(
    title: String,
    count: Int,
    hint: String? = null,
    countSuffix: String = tr("项"),
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                tr(title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "$count ${tr(countSuffix)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!hint.isNullOrBlank()) {
            Text(
                tr(hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
fun ResourceCardGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    MochiSurface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = Chrome.panel,
        content = { Column(content = content) },
    )
}

@Composable
fun ResourceRowDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)),
    )
}

@Composable
fun ResourceRowIcon(icon: ImageVector, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    MochiListIconTile(colors.primaryContainer, modifier, colors.onPrimaryContainer, 36.dp, 12.dp) {
        Icon(icon, null, Modifier.size(20.dp), tint = colors.onPrimaryContainer)
    }
}

@Composable
fun ResourceBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    MochiListStatusChip(
        text = tr(text),
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .7f),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun ResourceListRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    MochiListRow(
        title = tr(title),
        subtitle = subtitle.takeIf { it.isNotBlank() }?.let { tr(it) },
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        leadingStyle = MochiListLeadingStyle.Tile,
        leadingSize = 36.dp,
        leading = { ResourceRowIcon(icon) },
        trailing = trailing,
    )
}

@Composable
fun ResourceToolbarRow(
    search: @Composable () -> Unit,
    filter: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f)) { search() }
        filter?.invoke()
    }
}

@Composable
fun ResourceSecondaryText(
    text: String,
    modifier: Modifier = Modifier,
    maxWidth: androidx.compose.ui.unit.Dp = 96.dp,
) {
    Text(
        tr(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.widthIn(max = maxWidth),
    )
}

@Composable
fun ResourceFooterCount(text: String, modifier: Modifier = Modifier) {
    Text(
        tr(text),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.outline,
        modifier = modifier.padding(top = 4.dp),
    )
}

@Composable
fun ResourceStatusBanner(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pressAction(onClick = onDismiss),
        shape = MochiRoundedRectangle(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    ) {
        Text(
            tr(message),
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
