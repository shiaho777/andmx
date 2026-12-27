package com.andmx.ui2.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonDefaults
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiFloatingActionButton
import ui.feice.mochi.basic.MochiIconButton
import ui.feice.mochi.theme.LocalContentColor as MochiContentColor

private val ActionBehavior = MochiButtonDefaults.behavior(pressScale = .95f, follow = 0.dp, yieldToScroll = true)
private val CompactPadding = PaddingValues(horizontal = 12.dp)

@Composable
internal fun ActionIcon(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: MochiButtonStyle = MochiButtonStyle.Text,
    content: @Composable () -> Unit,
) {
    MochiIconButton(onClick, modifier.semantics(mergeDescendants = true) {}, enabled, style, size = 44.dp, behavior = ActionBehavior) {
        CompositionLocalProvider(LocalContentColor provides MochiContentColor.current, content = content)
    }
}

@Composable
internal fun PrimaryAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = Action(onClick, modifier, enabled, MochiButtonStyle.Filled, MochiButtonDefaults.ContentPadding, content)

@Composable
internal fun TonalAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = MochiButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) = Action(onClick, modifier, enabled, MochiButtonStyle.Tonal, contentPadding, content)

@Composable
internal fun OutlinedAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = Action(onClick, modifier, enabled, MochiButtonStyle.Outlined, MochiButtonDefaults.ContentPadding, content)

@Composable
internal fun TextAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = CompactPadding,
    content: @Composable RowScope.() -> Unit,
) = Action(onClick, modifier, enabled, MochiButtonStyle.Text, contentPadding, content)

@Composable
private fun Action(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    style: MochiButtonStyle,
    padding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    MochiButton(
        onClick, modifier.semantics(mergeDescendants = true) {}, enabled, style,
        contentPadding = padding,
        minHeight = if (style == MochiButtonStyle.Text) 40.dp else 48.dp,
        behavior = ActionBehavior,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides MochiContentColor.current,
            LocalTextStyle provides MaterialTheme.typography.labelLarge,
        ) { content() }
    }
}

@Composable
internal fun FloatingAction(onClick: () -> Unit, content: @Composable () -> Unit) {
    MochiFloatingActionButton(onClick = onClick, modifier = Modifier.semantics(mergeDescendants = true) {}, behavior = ActionBehavior) {
        CompositionLocalProvider(LocalContentColor provides MochiContentColor.current, content = content)
    }
}
