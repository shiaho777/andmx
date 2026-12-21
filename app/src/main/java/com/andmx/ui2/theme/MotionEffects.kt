package com.andmx.ui2.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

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
            when {
                motion.enterMs == 0 -> EnterTransition.None togetherWith ExitTransition.None
                isRoot(targetState) -> (EnterTransition.None togetherWith (
                    slideOutHorizontally(motion.enterOffset) { direction * it / 10 } + fadeOut(motion.enter)
                )).apply { targetContentZIndex = -1f }
                else -> (slideInHorizontally(motion.enterOffset) { direction * it / 10 } +
                    fadeIn(motion.enter)) togetherWith ExitTransition.KeepUntilTransitionsFinished
            }
        },
    ) { page ->
        val blur = if (isRoot(page)) Modifier else transitionBlur()
        Box(
            Modifier.fillMaxSize().then(blur).background(MaterialTheme.colorScheme.background)
                .then(if (page != targetState) Modifier.clearAndSetSemantics {} else Modifier),
        ) { content(page) }
    }
}

@Composable
internal fun AnimatedVisibilityScope.transitionBlur(): Modifier {
    val motion = LocalMotion.current
    if (Build.VERSION.SDK_INT < 31 || motion.enterMs == 0) return Modifier
    val amount = transition.animateFloat(transitionSpec = { motion.enter }, label = "pageBlur") {
        if (it == EnterExitState.Visible) 0f else 1f
    }
    return Modifier.softTransition { amount.value }
}

@Composable
internal fun Modifier.settleContent(key: Any?): Modifier {
    val motion = LocalMotion.current
    if (motion.baseMs == 0) return this
    var last by remember { mutableStateOf(key) }
    val amount = remember { Animatable(0f) }
    LaunchedEffect(key) {
        if (last != key) {
            last = key
            amount.snapTo(1f)
            amount.animateTo(0f, motion.defaultSpatial)
        }
    }
    return softTransition { amount.value }
}

@Composable
private fun Modifier.softTransition(amount: () -> Float): Modifier {
    val active by remember(amount) { derivedStateOf { amount() > .03f } }
    if (!active) return this
    return graphicsLayer {
        val progress = amount()
        val px = 3.dp.toPx() * progress
        scaleX = 1f - .008f * progress
        scaleY = scaleX
        renderEffect = if (Build.VERSION.SDK_INT >= 31 && px > .5f) BlurEffect(px, px, TileMode.Clamp) else null
        clip = true
    }
}

@Composable
internal fun Modifier.modalDepth(sheetOpen: Boolean, drawerFraction: () -> Float): Modifier {
    val motion = LocalMotion.current
    if (motion.baseMs == 0) return this
    val sheet = animateFloatAsState(if (sheetOpen) 1f else 0f, motion.defaultEffects, label = "sheetDepth")
    val depth = remember(sheet, drawerFraction) {
        derivedStateOf { maxOf(sheet.value, drawerFraction()).coerceIn(0f, 1f) }
    }
    val visible by remember(depth) { derivedStateOf { depth.value > .001f } }
    if (!visible) return this
    return graphicsLayer {
        val fraction = depth.value
        scaleX = 1f - .015f * fraction
        scaleY = scaleX
        val px = 5.dp.toPx() * fraction
        renderEffect = if (Build.VERSION.SDK_INT >= 31 && px > .5f) BlurEffect(px, px, TileMode.Clamp) else null
        clip = true
    }
}

@Composable
internal fun Modifier.controlFeedback(source: MutableInteractionSource, pressedScale: Float = .98f): Modifier {
    val motion = LocalMotion.current
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val ink = MaterialTheme.colorScheme.primary
    val scale = animateFloatAsState(
        if (pressed && motion.baseMs > 0) pressedScale else 1f,
        if (pressed && motion.baseMs > 0) spring(.9f, 1200f) else motion.springFloat,
        label = "pressScale",
    )
    val emphasis = animateFloatAsState(
        if (pressed) .11f else if (hovered || focused) .055f else 0f,
        motion.fastEffects,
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
internal fun Modifier.pressAction(pressedScale: Float = .98f, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return controlFeedback(source, pressedScale)
        .clickable(source, indication = null, role = Role.Button, onClick = onClick)
}
