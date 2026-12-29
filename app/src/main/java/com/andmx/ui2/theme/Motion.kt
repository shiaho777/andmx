package com.andmx.ui2.theme

import ui.feice.mochi.anim.MochiSprings
import androidx.compose.ui.Alignment
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import ui.feice.mochi.anim.MochiMotions
import ui.feice.mochi.theme.MochiMotionScheme

private val Ease = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

private fun <T> paced(ms: Int): FiniteAnimationSpec<T> =
    if (ms <= 0) snap() else tween(durationMillis = ms, easing = Ease)

private fun <T> response(ms: Int, damping: Float, stiffness: Float): FiniteAnimationSpec<T> =
    if (ms <= 0) snap() else spring(dampingRatio = damping, stiffness = stiffness)

@Immutable
data class Motion(
    val fastMs: Int = 120,
    val baseMs: Int = 160,
    val enterMs: Int = 200,
    val inkMs: Int = 320,
) {
    val fastSpatial: FiniteAnimationSpec<Float> = response(fastMs, .6f, 800f)
    val defaultSpatial: FiniteAnimationSpec<Float> = response(baseMs, .8f, 380f)
    val slowSpatial: FiniteAnimationSpec<Float> = response(enterMs, .8f, 200f)
    val release: FiniteAnimationSpec<Float> = response(baseMs, .6f, 800f)
    val fastEffects: FiniteAnimationSpec<Float> = paced(fastMs)
    val defaultEffects: FiniteAnimationSpec<Float> = paced(baseMs)
    val slowEffects: FiniteAnimationSpec<Float> = paced(inkMs)
    val defaultExpand: FiniteAnimationSpec<IntSize> = if (enterMs == 0) snap() else MochiSprings.smooth(340)
    val pageTravel: FiniteAnimationSpec<IntOffset> = if (enterMs == 0) snap() else MochiSprings.smooth(460)
    val itemTravel: FiniteAnimationSpec<IntOffset> = if (baseMs == 0) snap() else MochiSprings.smooth(290)
    val baseDp: FiniteAnimationSpec<Dp> = response(baseMs, .8f, 380f)
    val scheme = MochiMotionScheme(
        fastSpatial, defaultSpatial, slowSpatial,
        fastEffects, defaultEffects, slowEffects,
        menu = MochiMotions.ExpressiveDefault,
    )
    val springFloat = defaultSpatial
    val springDp: FiniteAnimationSpec<Dp> = response(baseMs, .8f, 380f)
    val cursorPulse: InfiniteRepeatableSpec<Float> = infiniteRepeatable(
        animation = tween(durationMillis = if (inkMs <= 0) 1 else 480, easing = LinearEasing),
        repeatMode = RepeatMode.Reverse,
    )

    fun contentSize(): FiniteAnimationSpec<IntSize> = defaultExpand

    fun overlayEnter(): EnterTransition = slideInVertically(pageTravel) { it }

    fun overlayExit(): ExitTransition = slideOutVertically(pageTravel) { it }

    fun riseIn(edge: Alignment.Vertical = Alignment.Top): EnterTransition =
        expandVertically(defaultExpand, expandFrom = edge)

    fun riseOut(edge: Alignment.Vertical = Alignment.Top): ExitTransition =
        shrinkVertically(defaultExpand, shrinkTowards = edge)

    fun rollUp(): ContentTransform =
        slideInVertically(itemTravel) { it } togetherWith slideOutVertically(itemTravel) { -it }

    fun traverse(direction: Int): ContentTransform =
        slideInHorizontally(itemTravel) { direction * it } togetherWith
            slideOutHorizontally(itemTravel) { -direction * it }

    companion object {
        val Reduced = Motion(fastMs = 0, baseMs = 0, enterMs = 0, inkMs = 0)
    }
}

val LocalMotion = staticCompositionLocalOf { Motion() }

@Composable
fun rememberMotion(): Motion {
    val resolver = LocalContext.current.contentResolver
    fun readReduced(): Boolean = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    var reduced by remember(resolver) { mutableStateOf(readReduced()) }
    DisposableEffect(resolver) {
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = readReduced()
            }
        }
        resolver.registerContentObserver(uri, false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return remember(reduced) { if (reduced) Motion.Reduced else Motion() }
}
