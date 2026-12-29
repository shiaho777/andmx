package com.andmx.ui2.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.controlFeedback
import ui.feice.mochi.m3.M3LoadingIndicator
import ui.feice.mochi.m3.M3LoadingIndicatorDefaults

@Composable
internal fun ProcessHeader(
    icon: ImageVector,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    running: Boolean = false,
    tone: Color = MaterialTheme.colorScheme.primary,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val action = onToggle ?: onAction
    val clickLabel = if (onToggle == null) actionLabel else tr(if (expanded) "收起详情" else "展开详情")
    val background = if (expanded || running) MaterialTheme.colorScheme.surface else Color.Transparent
    Row(
        modifier.fillMaxWidth().clip(Chrome.inset).background(background)
            .then(if (onToggle == null) Modifier else Modifier.semantics {
                stateDescription = tr(if (expanded) "已展开" else "已折叠")
            })
            .then(if (action == null) Modifier else Modifier.controlFeedback(source, .99f)
                .clickable(source, indication = null, role = Role.Button, onClickLabel = clickLabel, onClick = action))
            .heightIn(min = 44.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (running && LocalMotion.current.baseMs > 0) {
            M3LoadingIndicator(Modifier.size(18.dp), size = 18.dp, colors = M3LoadingIndicatorDefaults.colors(tone))
        } else {
            Icon(icon, null, Modifier.size(18.dp), tint = tone)
        }
        content()
        if (onToggle != null) {
            val rotation by animateFloatAsState(
                targetValue = if (expanded) 180f else 0f,
                animationSpec = LocalMotion.current.defaultSpatial,
                label = "processChevron",
            )
            Icon(
                Icons.Outlined.KeyboardArrowDown, null, Modifier.size(18.dp).rotate(rotation),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun Modifier.processRail(): Modifier {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = .22f)
    return fillMaxWidth().padding(start = 17.dp, top = 4.dp, bottom = 6.dp)
        .drawBehind {
            val x = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width
            drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
        }
        .padding(start = 14.dp)
}
