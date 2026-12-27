package com.andmx.ui2.theme

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import ui.feice.mochi.shape.MochiRoundedRectangle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

object Chrome {
    val gutter = 16.dp
    val maxReadingWidth = 720.dp
    val tile = MochiRoundedRectangle(8.dp)
    val control = MochiRoundedRectangle(12.dp)
    val inset = MochiRoundedRectangle(16.dp)
    val panel = MochiRoundedRectangle(24.dp)
    val bubble = MochiRoundedRectangle(20.dp)
    val sheet = MochiRoundedRectangle(28.dp).copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
}

@Composable
fun Modifier.blockSurface(
    color: Color = MaterialTheme.colorScheme.surface,
    shape: Shape = Chrome.panel,
    outline: Color = MaterialTheme.colorScheme.outlineVariant,
): Modifier = clip(shape).background(color).border(1.dp, outline, shape)

@Composable
internal fun windowWidthDp(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
