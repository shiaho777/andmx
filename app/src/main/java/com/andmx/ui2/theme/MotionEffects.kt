package com.andmx.ui2.theme

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import ui.feice.mochi.list.MochiLazyItemDefaults
import ui.feice.mochi.effect.glow.mochiPressIndication
import com.andmx.ui2.theme.pressAction
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

@Composable
internal fun TabContent(
    selected: Int,
    label: String,
    content: @Composable (Int) -> Unit,
) {
    val motion = LocalMotion.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    AnimatedContent(
        targetState = selected,
        modifier = Modifier.clipToBounds(),
        transitionSpec = { motion.traverse(if (targetState > initialState) direction else -direction) },
        label = label,
    ) { page ->
        Box(if (page == selected) Modifier else Modifier.clearAndSetSemantics {}) { content(page) }
    }
}

@Composable
internal fun <T> PageTransition(
    targetState: T,
    isRoot: (T) -> Boolean,
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val motion = LocalMotion.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    AnimatedContent(
        targetState = targetState,
        modifier = modifier.fillMaxSize().clipToBounds(),
        label = label,
        transitionSpec = {
            val returning = isRoot(targetState)
            val enter = slideInHorizontally(motion.pageTravel) { width ->
                direction * if (returning) -width / 5 else width
            }
            val exit = slideOutHorizontally(motion.pageTravel) { width ->
                direction * if (returning) width else -width / 5
            }
            (enter togetherWith exit).apply { targetContentZIndex = if (returning) -1f else 1f }
        },
    ) { page ->
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .then(if (page != targetState) Modifier.clearAndSetSemantics {} else Modifier),
        ) { content(page) }
    }
}

@Composable
internal fun Modifier.settleContent(key: Any?): Modifier {
    val motion = LocalMotion.current
    if (motion.baseMs == 0) return this
    var initial by remember { mutableStateOf(true) }
    val distance = remember(key) { Animatable(if (initial) 0f else 1f) }
    LaunchedEffect(distance) {
        initial = false
        if (distance.value != 0f) distance.animateTo(0f, motion.defaultSpatial)
    }
    val moving by remember(distance) { derivedStateOf { distance.isRunning || distance.value != 0f } }
    return if (moving) graphicsLayer { translationY = distance.value * 20.dp.toPx() } else this
}

@Composable
internal fun Modifier.itemPlacement(scope: LazyItemScope): Modifier {
    if (LocalMotion.current.baseMs == 0) return this
    return with(scope) {
        this@itemPlacement.animateItem(
            fadeInSpec = null,
            placementSpec = MochiLazyItemDefaults.Placement,
            fadeOutSpec = null,
        )
    }
}

@Composable
internal fun ExpandableDetails(
    expanded: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val motion = LocalMotion.current
    AnimatedVisibility(expanded, enter = motion.riseIn(), exit = motion.riseOut()) {
        Column(content = content)
    }
}

@Composable
internal fun Modifier.modalDepth(sheetOpen: Boolean, drawerFraction: () -> Float): Modifier {
    val motion = LocalMotion.current
    if (motion.baseMs == 0) return this
    val sheet = animateFloatAsState(if (sheetOpen) 1f else 0f, motion.defaultSpatial, label = "sheetDepth")
    val depth = remember(sheet, drawerFraction) {
        derivedStateOf { maxOf(sheet.value, drawerFraction()).coerceIn(0f, 1f) }
    }
    val visible by remember(depth) { derivedStateOf { depth.value > .001f } }
    if (!visible) return this
    val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    return graphicsLayer {
        val fraction = depth.value
        translationX = sign * 26.dp.toPx() * drawerFraction().coerceIn(0f, 1f)
        translationY = -10.dp.toPx() * sheet.value
        scaleX = 1f - .045f * fraction
        scaleY = scaleX
        shape = Chrome.sheet
        clip = true
    }
}

@Composable
internal fun Modifier.controlFeedback(source: MutableInteractionSource, pressedScale: Float = .97f): Modifier {
    val motion = LocalMotion.current
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val ink = MaterialTheme.colorScheme.onSurface
    val scale = animateFloatAsState(
        if (pressed && motion.baseMs > 0) pressedScale else 1f,
        if (pressed) motion.fastSpatial else motion.release,
        label = "pressScale",
    )
    val emphasis = animateFloatAsState(
        if (pressed) .09f else if (hovered || focused) .045f else 0f,
        if (pressed) motion.fastEffects else motion.defaultEffects,
        label = "controlTint",
    )
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }.drawWithContent {
        drawContent()
        if (emphasis.value > 0f) drawRect(ink.copy(alpha = emphasis.value))
        if (focused) {
            val x = if (layoutDirection == LayoutDirection.Ltr) 4.dp.toPx() else size.width - 4.dp.toPx()
            val offset = 7.dp.toPx()
            drawLine(ink, Offset(x, center.y - offset), Offset(x, center.y + offset), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
internal fun Modifier.pressAction(
    pressedScale: Float? = null,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClick: () -> Unit,
): Modifier {
    val source = if (pressedScale != null) remember { MutableInteractionSource() } else null
    val target = if (source != null && pressedScale != null) controlFeedback(source, pressedScale) else this
    return target.clickable(
        interactionSource = source,
        indication = if (source == null) mochiPressIndication() else null,
        enabled = enabled,
        role = role,
        onClick = onClick,
    )
}
