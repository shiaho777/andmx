package com.andmx.ui2.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.andmx.R
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.LocalMotion
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiMorphBox
import ui.feice.mochi.basic.MochiMorphBoxDefaults
import ui.feice.mochi.shape.MochiExpressiveShapes
import ui.feice.mochi.shape.mochiFocusRing
import kotlin.math.PI
import kotlin.math.sin

private enum class Face(val duration: Int, val twist: Float = 0f) {
    WinkLeft(780), WinkRight(780), Cheer(1050, 90f), Love(1450, -45f)
}

private class Reaction(val face: Face) {
    val progress = Animatable(0f)
}

private val Blink = infiniteRepeatable(
    animation = keyframes {
        durationMillis = 11_000
        1f at 1350
        0f at 1430
        0f at 1480
        1f at 1600
        1f at 5350
        0f at 5430
        1f at 5550
        0f at 5670
        1f at 5790
        1f at 8870
        0f at 8960
        1f at 9090
    },
)

@Composable
internal fun WorkbenchRobot(drafting: Boolean, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    val motion = LocalMotion.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = active && lifecycle == Lifecycle.State.RESUMED && LocalWindowInfo.current.isWindowFocused
    val animate = visible && motion.baseMs > 0
    val idle = if (animate) rememberInfiniteTransition(label = "robot") else null
    val rotation = idle?.animateFloat(
        0f, 360f, infiniteRepeatable(tween(36_000, easing = LinearEasing)), label = "petals",
    )
    var pausedAngle by remember { mutableFloatStateOf(0f) }
    DisposableEffect(rotation) {
        onDispose {
            if (rotation != null) pausedAngle = (pausedAngle + rotation.value) % 360f
        }
    }
    val eyes = idle?.animateFloat(1f, 1f, Blink, label = "blink")
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(
        if (pressed && animate) .91f else 1f,
        if (pressed) motion.fastSpatial else motion.release,
        label = "robotPress",
    )
    var target by remember(animate) { mutableStateOf(Offset.Zero) }
    val gaze by animateOffsetAsState(target, spring(.75f, 520f), label = "gaze")
    var winkLeft by remember { mutableStateOf(true) }
    var reaction by remember(visible) { mutableStateOf<Reaction?>(null) }
    val current = reaction
    val face = current?.face
    LaunchedEffect(current, animate) {
        if (current == null) return@LaunchedEffect
        if (animate) {
            current.progress.animateTo(1f, tween(current.face.duration, easing = LinearEasing))
        } else {
            delay(700)
        }
        if (reaction === current) reaction = null
    }
    val name = tr("AndMX 机器人")
    val cheer = tr("跳跃欢呼")
    val expression = when (face) {
        Face.WinkLeft -> tr("眨左眼")
        Face.WinkRight -> tr("眨右眼")
        Face.Cheer -> cheer
        Face.Love -> tr("爱心眼")
        null -> null
    }
    Box(
        Modifier.size(86.dp)
            .semantics {
                contentDescription = name
                if (expression != null) stateDescription = expression
                customActions = listOf(CustomAccessibilityAction(cheer) {
                    reaction = Reaction(Face.Cheer)
                    true
                })
            }
            .mochiFocusRing()
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClickLabel = tr("眨眼打招呼"),
                onClick = {
                    reaction = Reaction(if (winkLeft) Face.WinkLeft else Face.WinkRight)
                    winkLeft = !winkLeft
                },
                onDoubleClick = { reaction = Reaction(Face.Cheer) },
                onLongClickLabel = tr("送出爱心"),
                onLongClick = { reaction = Reaction(Face.Love) },
            )
            .pointerInput(animate) {
                if (!animate) return@pointerInput
                detectDragGestures(
                    onDragEnd = { target = Offset.Zero },
                    onDragCancel = { target = Offset.Zero },
                ) { change, _ ->
                    val radius = size.width / 2f
                    val offset = change.position - Offset(radius, radius)
                    target = offset / maxOf(radius, offset.getDistance())
                }
            }
            .graphicsLayer {
                scaleX = press
                scaleY = press
            },
        contentAlignment = Alignment.Center,
    ) {
        MochiMorphBox(
            shape = when {
                animate && face == Face.Love -> MochiExpressiveShapes.Flower
                animate && face == Face.Cheer -> MochiExpressiveShapes.Sunny
                drafting -> MochiExpressiveShapes.Cookie6Sided
                else -> MochiExpressiveShapes.Cookie12Sided
            },
            modifier = Modifier.matchParentSize().graphicsLayer {
                val twist = if (animate && current != null) current.face.twist * arc(current.progress.value) else 0f
                rotationZ = pausedAngle + (rotation?.value ?: 0f) + twist
            },
            colors = MochiMorphBoxDefaults.colors(colors.primaryContainer, colors.primary),
        )
        Icon(
            painterResource(R.drawable.ic_launcher_foreground), null,
            modifier = Modifier.requiredSize(126.dp).drawWithContent {
                val t = if (animate) current?.progress?.value ?: 0f else 0f
                drawRobot(face, t, eyes?.value ?: 1f, gaze, colors.primary, colors.primaryContainer)
            },
            tint = colors.primary,
        )
    }
}

private fun arc(t: Float): Float = (4f * t * (1f - t)).coerceAtLeast(0f)

private fun ContentDrawScope.drawRobot(face: Face?, t: Float, open: Float, gaze: Offset, ink: Color, light: Color) {
    val lean = when (face) {
        Face.WinkLeft -> -12f * arc(t)
        Face.WinkRight -> 12f * arc(t)
        Face.Cheer -> 8f * sin(t * 2f * PI).toFloat()
        Face.Love -> -7f * arc(t)
        null -> 0f
    }
    val lift = if (face == Face.Cheer) 22f * arc(t * 2f) + 13f * arc(t * 2f - 1f) else 6f * arc(t)
    val unit = size.width / 192f
    withTransform({
        translate(gaze.x * 7f * unit, (gaze.y * 6f - lift) * unit)
        rotate(lean + gaze.x * 10f)
    }) {
        this@drawRobot.drawContent()
        inLogoViewport { drawEyes(face, open, gaze, ink, light) }
    }
    if (face != null && t > 0f) inLogoViewport { drawAccents(face, t, ink) }
}

private inline fun DrawScope.inLogoViewport(draw: DrawScope.() -> Unit) {
    val unit = size.width / 192f
    withTransform({
        translate(center.x, center.y)
        scale(unit, unit, Offset.Zero)
    }, draw)
}

private val Heart = Path().apply {
    moveTo(0f, 1f)
    cubicTo(-.35f, .64f, -1f, .22f, -1f, -.34f)
    cubicTo(-1f, -.98f, -.32f, -1.16f, 0f, -.63f)
    cubicTo(.32f, -1.16f, 1f, -.98f, 1f, -.34f)
    cubicTo(1f, .22f, .35f, .64f, 0f, 1f)
    close()
}

private val Spark = Path().apply {
    moveTo(0f, -1f)
    quadraticTo(.15f, -.15f, .85f, 0f)
    quadraticTo(.15f, .15f, 0f, 1f)
    quadraticTo(-.15f, .15f, -.85f, 0f)
    quadraticTo(-.15f, -.15f, 0f, -1f)
    close()
}

private fun DrawScope.drawEyes(face: Face?, open: Float, gaze: Offset, ink: Color, light: Color) {
    for (side in -1..1 step 2) {
        val origin = Offset(side * 19.4f, -12.1f)
        drawCircle(ink, 5.4f, origin)
        val eye = origin + Offset(gaze.x * 4f, gaze.y * 2.7f)
        val wink = if (side < 0) Face.WinkLeft else Face.WinkRight
        when {
            face == Face.Love -> stamp(Heart, eye, 6.1f, light)
            face == Face.Cheer || face == wink -> drawArc(
                light, 185f, 170f, false, eye - Offset(5f, 2.5f), Size(10f, 9f),
                style = Stroke(3.5f, cap = StrokeCap.Round),
            )
            else -> {
                val radius = if (face == null) 1.1f + open * 2.95f else 4.05f
                drawOval(light, eye - Offset(4.05f, radius), Size(8.1f, radius * 2f))
            }
        }
    }
}

private fun DrawScope.drawAccents(face: Face, t: Float, ink: Color) {
    val love = face == Face.Love
    val side = if (face == Face.WinkRight) 1 else -1
    val count = if (love || face == Face.Cheer) 3 else 1
    repeat(count) { i ->
        val phase = (t - i * .12f) / (1f - (count - 1) * .12f)
        if (phase !in 0f..1f) return@repeat
        val direction = if (i == 1) -side else if (i == 2) 0 else side
        val x = direction * (34f + 28f * phase)
        val y = (if (direction == 0) -45f else -26f) - phase * 42f
        stamp(if (love) Heart else Spark, Offset(x, y), (10f - i) * arc(phase), ink)
    }
}

private fun DrawScope.stamp(shape: Path, position: Offset, radius: Float, color: Color) {
    withTransform({
        translate(position.x, position.y)
        scale(radius, radius, Offset.Zero)
    }) { drawPath(shape, color) }
}
