package com.andmx.ui2.theme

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
    Dialog(onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val motion = LocalMotion.current
        val colors = MaterialTheme.colorScheme
        val reveal = remember { Animatable(if (motion.enterMs == 0) 1f else 0f) }
        LaunchedEffect(motion) { reveal.animateTo(1f, motion.enter) }
        val shape = rememberMochiAnimatedCornerShape(if (reveal.targetValue == 1f) 28.dp else 48.dp)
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
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (icon != null) {
                    CompositionLocalProvider(LocalContentColor provides colors.primary, content = icon)
                }
                if (title != null) {
                    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                        ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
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
    }
}
