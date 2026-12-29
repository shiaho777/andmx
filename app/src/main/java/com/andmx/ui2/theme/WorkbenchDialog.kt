package com.andmx.ui2.theme

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.ColumnScope
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogDefaults
import ui.feice.mochi.basic.MochiSheet
import ui.feice.mochi.basic.MochiSheetPresentation
import ui.feice.mochi.basic.MochiSheetDetent
import ui.feice.mochi.basic.rememberMochiSheetState
import kotlinx.collections.immutable.persistentListOf
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ui.feice.mochi.basic.MochiSurface
import ui.feice.mochi.effect.content.mochiAnimateHeight
import ui.feice.mochi.shape.rememberMochiAnimatedCornerShape

@Composable
internal fun WorkbenchDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    scrollBody: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val body = @Composable {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (title != null || icon != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) {
                        MochiSurface(color = colors.primaryContainer, shape = Chrome.tile) {
                            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                                CompositionLocalProvider(LocalContentColor provides colors.onPrimaryContainer, content = icon)
                            }
                        }
                    }
                    if (title != null) {
                        CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                            ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                        }
                    }
                }
            }
            if (text != null) {
                val scroll = if (scrollBody) Modifier.verticalScroll(rememberScrollState()) else Modifier
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).then(scroll)) {
                    CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                    }
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
    if (scrollBody) {
        MochiDialog(
            visible = true,
            onDismissRequest = onDismissRequest,
            dismissOnOutsideTap = true,
            title = "",
            actions = persistentListOf(),
            colors = MochiDialogDefaults.colors(container = colors.surface),
        ) {
            Box(Modifier.padding(bottom = 12.dp)) { body() }
        }
    } else {
        Dialog(onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            val motion = LocalMotion.current
            val reveal = remember { Animatable(if (motion.enterMs == 0) 1f else 0f) }
            LaunchedEffect(motion) { reveal.animateTo(1f, motion.enter) }
            val shape = rememberMochiAnimatedCornerShape(if (reveal.targetValue == 1f) 32.dp else 48.dp)
            MochiSurface(
                modifier = Modifier.padding(20.dp).widthIn(max = 520.dp).fillMaxWidth()
                    .graphicsLayer {
                        alpha = reveal.value.coerceIn(0f, 1f)
                        scaleX = .92f + .08f * reveal.value
                        scaleY = scaleX
                        translationY = (1f - reveal.value) * 18.dp.toPx()
                    }
                    .mochiAnimateHeight(shape, enabled = motion.baseMs > 0),
                color = colors.surface,
                shape = shape,
            ) {
                Box(Modifier.padding(22.dp)) { body() }
            }
        }
    }
}

@Composable
internal fun WorkbenchSheet(
    onDismiss: () -> Unit,
    initial: MochiSheetDetent = MochiSheetDetent.Large,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberMochiSheetState(initial = initial)
    LaunchedEffect(state) { state.show() }
    MochiSheet(
        state = state,
        presentation = MochiSheetPresentation.Adaptive,
        color = MaterialTheme.colorScheme.background,
        hideNavigationBar = false,
        onDismiss = onDismiss,
        content = content,
    )
}
