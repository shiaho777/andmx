package com.andmx.ui2.theme

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun Modifier.choice(selected: Boolean, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val view = LocalView.current
    return controlFeedback(source, .965f)
        .selectable(selected, source, indication = null, enabled = enabled, role = Role.RadioButton) {
            if (!selected) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onClick()
        }
}

@Composable
internal fun SlidingChoices(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    val count = labels.size
    if (count == 0) return
    val view = LocalView.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val motion = LocalMotion.current
    val colors = MaterialTheme.colorScheme
    val select by rememberUpdatedState(onSelect)
    val current by rememberUpdatedState(selected)
    var drag by remember(count, enabled, rtl) { mutableStateOf<Float?>(null) }
    val active = drag?.roundToInt() ?: selected
    val position = animateFloatAsState(
        drag ?: selected.coerceIn(labels.indices).toFloat(),
        if (drag != null) snap() else motion.springFloat,
        label = "choicePosition",
    )
    val gesture = if (enabled && count > 1) Modifier.pointerInput(count, rtl) {
        fun follow(x: Float) {
            val fraction = x / size.width.coerceAtLeast(1)
            val index = ((if (rtl) 1f - fraction else fraction) * count - .5f).coerceIn(0f, count - 1f)
            if (index.roundToInt() != (drag?.roundToInt() ?: current)) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            drag = index
        }
        detectHorizontalDragGestures(
            onDragStart = { follow(it.x) },
            onHorizontalDrag = { change, _ -> follow(change.position.x) },
            onDragEnd = {
                val target = drag?.roundToInt()
                drag = null
                if (target != null && target != current) select(target)
            },
            onDragCancel = { drag = null },
        )
    } else Modifier
    Box(modifier.fillMaxWidth().selectableGroup().then(gesture)) {
        if (active in labels.indices) {
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    val distance = abs(position.value - active) * size.width / count
                    val sigma = (distance * .25f).coerceAtMost(5.dp.toPx())
                    renderEffect = if (Build.VERSION.SDK_INT >= 31 && motion.baseMs > 0 && sigma > .5f) {
                        BlurEffect(sigma, sigma, TileMode.Decal)
                    } else null
                }.drawBehind {
                    val step = size.width / count
                    val index = position.value.coerceIn(0f, count - 1f)
                    val start = if (rtl) count - 1 - index else index
                    val inset = 2.dp.toPx()
                    drawRoundRect(
                        color = colors.primaryContainer,
                        topLeft = Offset(start * step + inset, inset),
                        size = Size((step - 2 * inset).coerceAtLeast(0f), size.height - 2 * inset),
                        cornerRadius = CornerRadius(12.dp.toPx()),
                    )
                },
            )
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            labels.forEachIndexed { index, label ->
                val chosen = index == active
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(Chrome.inset)
                        .choice(index == selected, enabled) { select(index) }
                        .heightIn(min = 48.dp).padding(5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val ink = if (chosen) colors.onPrimaryContainer else colors.onSurfaceVariant
                    Text(
                        label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (enabled) ink else ink.copy(alpha = .45f),
                    )
                }
            }
        }
    }
}
