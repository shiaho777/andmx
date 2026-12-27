package com.andmx.ui2.settings

import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import ui.feice.mochi.shape.MochiRoundedRectangle
import com.andmx.ui2.theme.choice
import com.andmx.ui2.theme.LocalMotion
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import com.andmx.ui2.theme.LightColors
import com.andmx.ui2.theme.DarkColors
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.andmx.ui2.theme.Chrome

private val miniatureShape = MochiRoundedRectangle(12.dp)

@Composable
internal fun ThemeModeSelector(
    selected: String,
    onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = LocalMotion.current
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((mode, label) in listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色")) {
            val active = selected == mode
            val background by animateColorAsState(if (active) colors.primaryContainer else Color.Transparent, label = "mode")
            val zoom = animateFloatAsState(
                if (active || motion.baseMs == 0) 1f else .96f,
                motion.defaultSpatial,
                label = "themePreview",
            )
            Column(
                Modifier.weight(1f).clip(Chrome.inset).background(background)
                    .choice(active) { onSelect(mode) }.padding(7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val edge = if (active) colors.onPrimaryContainer else colors.outlineVariant
                ThemeMiniature(mode, Modifier.fillMaxWidth().heightIn(max = 96.dp).aspectRatio(1.48f)
                    .graphicsLayer {
                        scaleX = zoom.value
                        scaleY = zoom.value
                    }
                    .border(if (active) 2.dp else 1.dp, edge, miniatureShape))
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val compact = maxWidth < 76.dp * LocalDensity.current.fontScale
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (active && !compact) Icon(Icons.Filled.CheckCircle, null, Modifier.size(15.dp), tint = colors.onPrimaryContainer)
                        Text(tr(label), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                            color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ThemeMiniature(mode: String, modifier: Modifier) {
    Canvas(modifier.clip(miniatureShape)) {
        if (mode != "dark") miniature(LightColors)
        if (mode == "dark") miniature(DarkColors)
        if (mode == "system") clipRect(left = size.width / 2) { miniature(DarkColors) }
    }
}

private fun DrawScope.miniature(c: ColorScheme) {
    val w = size.width
    val h = size.height
    val shape = MochiRoundedRectangle((h * .05f).toDp())
    fun block(x: Float, y: Float, width: Float, height: Float, color: Color) {
        translate(x * w, y * h) {
            drawOutline(shape.createOutline(Size(width * w, height * h), layoutDirection, this), color)
        }
    }
    drawRect(c.background)
    block(.09f, .105f, .09f, .034f, c.primary)
    block(.09f, .173f, .065f, .034f, c.primary)
    block(.24f, .12f, .28f, .065f, c.onSurface)
    drawCircle(c.primary, h * .05f, Offset(w * .86f, h * .15f))
    block(.45f, .29f, .47f, .16f, androidx.compose.ui.graphics.lerp(c.primaryContainer, c.onPrimaryContainer, .1f))
    block(.50f, .35f, .34f, .04f, c.onPrimaryContainer)
    block(.09f, .51f, .65f, .056f, c.onSurface.copy(alpha = .78f))
    block(.09f, .62f, .41f, .045f, c.onSurfaceVariant)
    block(.075f, .735f, .85f, .20f, c.surface)
    block(.135f, .81f, .3f, .045f, c.outlineVariant)
    drawCircle(c.primary, h * .065f, Offset(w * .85f, h * .835f))
}
