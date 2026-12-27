package com.andmx.ui2.theme

import ui.feice.mochi.shape.MochiRoundedRectangle
import android.os.Build
import android.view.SurfaceControl
import android.view.Window
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.andmx.settings.ProviderSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import ui.feice.mochi.anim.LocalMochiReduceMotion
import ui.feice.mochi.m3.LocalM3ReduceMotion
import ui.feice.mochi.m3.Material
import ui.feice.mochi.material3.toMochiColorScheme
import ui.feice.mochi.theme.MochiLookColors
import ui.feice.mochi.theme.MochiLooks
import ui.feice.mochi.theme.MochiTheme

val StatusSuccess = Color(0xFF46BF72)
val StatusWarning = Color(0xFFFF8A30)
val StatusDestructive = Color(0xFFFF5C5C)

private val WorkspaceInk = Color(0xFF30312E)
private val WorkspaceSelection = Color(0xFFE7E9E0)
private val WorkspaceAccent = Color(0xFF365E86)
private val WorkspaceCanvasLight = Color(0xFFF4F5F1)
private val WorkspaceCanvasDark = Color(0xFF151715)
private val WorkspaceCardDark = Color(0xFF2B2E2A)
internal val SystemBarTransitionColor = Color(0xFF858783)
private const val SystemBarFrameTimeoutMs = 2500L

internal val LightColors = lightColorScheme(
    primary = Color(0xFF444B40),
    onPrimary = Color.White,
    primaryContainer = WorkspaceSelection,
    onPrimaryContainer = WorkspaceInk,
    secondary = Color(0xFF28704D),
    onSecondary = Color.White,
    secondaryContainer = WorkspaceSelection,
    onSecondaryContainer = WorkspaceInk,
    tertiary = Color(0xFF79551F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF8EEE0),
    onTertiaryContainer = Color(0xFF513713),
    background = WorkspaceCanvasLight,
    onBackground = WorkspaceInk,
    surface = Color.White,
    onSurface = WorkspaceInk,
    surfaceVariant = Color(0xFFECEEE8),
    onSurfaceVariant = Color(0xFF5B6059),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFE1E3DD),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = WorkspaceCanvasLight,
    surfaceContainer = Color(0xFFECEEE8),
    surfaceContainerHigh = Color(0xFFE6E8E2),
    surfaceContainerHighest = Color(0xFFDEE1DA),
    outline = Color(0xFF757971),
    outlineVariant = Color(0xFFDFE2DA),
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFF262626),
    inverseOnSurface = Color(0xFFF4F5F1),
    inversePrimary = Color(0xFFEEF0EA),
    error = Color(0xFFAC2E35),
    onError = Color.White,
    errorContainer = Color(0xFFF8E5E6),
    onErrorContainer = Color(0xFF771B24),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFE2E8D9),
    onPrimary = WorkspaceInk,
    primaryContainer = Color(0xFF3C4339),
    onPrimaryContainer = Color(0xFFEEF0EA),
    secondary = Color(0xFF9AD0AC),
    onSecondary = Color(0xFF143621),
    secondaryContainer = Color(0xFF3C4339),
    onSecondaryContainer = Color(0xFFEEF0EA),
    tertiary = Color(0xFFDCBD8D),
    onTertiary = Color(0xFF493416),
    tertiaryContainer = Color(0xFF413429),
    onTertiaryContainer = Color(0xFFF4D9AE),
    background = WorkspaceCanvasDark,
    onBackground = Color(0xFFEEF0EA),
    surface = Color(0xFF202320),
    onSurface = Color(0xFFEEF0EA),
    surfaceVariant = WorkspaceCardDark,
    onSurfaceVariant = Color(0xFFBCBFB7),
    surfaceBright = Color(0xFF3D413A),
    surfaceDim = WorkspaceCanvasDark,
    surfaceContainerLowest = Color(0xFF111310),
    surfaceContainerLow = WorkspaceCanvasDark,
    surfaceContainer = Color(0xFF202320),
    surfaceContainerHigh = WorkspaceCardDark,
    surfaceContainerHighest = Color(0xFF363A35),
    outline = Color(0xFF909090),
    outlineVariant = Color(0xFF3E433C),
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFFE7E9E0),
    inverseOnSurface = WorkspaceInk,
    inversePrimary = WorkspaceInk,
    error = Color(0xFFF4ADB0),
    onError = Color(0xFF54171C),
    errorContainer = Color(0xFF4E292C),
    onErrorContainer = Color(0xFFFBD9DC),
)

@Composable
internal fun workspaceLinkColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF9CC6F3) else WorkspaceAccent

internal fun resolveDarkTheme(mode: String, systemDark: Boolean): Boolean = when (mode) {
    "light" -> false
    "dark" -> true
    else -> systemDark
}

private val WorkspaceShapes = Shapes(
    extraSmall = Chrome.tile,
    small = Chrome.control,
    medium = Chrome.inset,
    large = Chrome.panel,
    extraLarge = MochiRoundedRectangle(32.dp),
)

@Composable
internal fun SheetSystemBars() {
    val view = LocalView.current
    val window = (view as? DialogWindowProvider ?: view.parent as? DialogWindowProvider)?.window ?: return
    SystemBarIcons(window, MaterialTheme.colorScheme.background.luminance() > .5f)
}

@Composable
private fun SystemBarIcons(window: Window, light: Boolean) {
    SideEffect {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
    }
}

private suspend fun Window.awaitSystemBarFrame() {
    val view = decorView
    if (Build.VERSION.SDK_INT >= 33 && view.isHardwareAccelerated) {
        val surface = view.rootSurfaceControl
        if (surface != null) {
            val committed = CompletableDeferred<Unit>()
            SurfaceControl.Transaction().use { transaction ->
                transaction.addTransactionCommittedListener(view.context.mainExecutor) { committed.complete(Unit) }
                if (surface.applyTransactionOnDraw(transaction)) {
                    view.invalidate()
                    withTimeoutOrNull(SystemBarFrameTimeoutMs) { committed.await() }
                }
            }
        }
    }
    withFrameNanos { }
}

@Composable
internal fun Modifier.workspaceSystemBars(window: Window, followsSystem: Boolean): Modifier {
    val light = MaterialTheme.colorScheme.background.luminance() > .5f
    val bars = WindowInsets.systemBars
    val switching = remember(window, light) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        mutableStateOf(controller.isAppearanceLightStatusBars != light ||
            controller.isAppearanceLightNavigationBars != light)
    }
    SystemBarIcons(window, light)
    if (!switching.value) return this
    val opacity = remember(window, light) { Animatable(1f) }
    val fade = LocalMotion.current.fastEffects
    LaunchedEffect(window, light) {
        window.awaitSystemBarFrame()
        val duration = if (followsSystem) android.R.integer.config_mediumAnimTime else android.R.integer.config_shortAnimTime
        delay(window.context.resources.getInteger(duration).toLong())
        opacity.animateTo(0f, fade)
        switching.value = false
    }
    return drawWithContent {
        drawContent()
        val color = SystemBarTransitionColor.copy(alpha = opacity.value)
        val bottom = bars.getBottom(this).toFloat()
        val right = bars.getRight(this, layoutDirection).toFloat()
        drawRect(color, size = Size(size.width, bars.getTop(this).toFloat()))
        drawRect(color, Offset(0f, size.height - bottom), Size(size.width, bottom))
        drawRect(color, size = Size(bars.getLeft(this, layoutDirection).toFloat(), size.height))
        drawRect(color, Offset(size.width - right, 0f), Size(right, size.height))
    }
}

private val WorkspaceColors by lazy {
    MochiLookColors.custom(LightColors.toMochiColorScheme(false), DarkColors.toMochiColorScheme(true))
}

@Composable
fun AndMX2Theme(
    settings: ProviderSettings = ProviderSettings(),
    content: @Composable () -> Unit,
) {
    val darkTheme = resolveDarkTheme(settings.themeMode, isSystemInDarkTheme())
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val family = rememberFont(settings.uiFont)
    val reading = if (settings.readingFont == "inherit") family else rememberFont(settings.readingFont)
    val typography = remember(family) { AndMXTypography.withFont(family) }

    val motion = rememberMotion()
    val look = remember(typography) {
        MochiLooks.Material.customize {
            colors = WorkspaceColors
            textStyles = typography.mochiStyles()
        }
    }
    CompositionLocalProvider(
        LocalMotion provides motion,
        LocalReadingFont provides reading,
        LocalMochiReduceMotion provides (motion.baseMs == 0),
        LocalM3ReduceMotion provides (motion.baseMs == 0),
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = WorkspaceShapes,
        ) {
            MochiTheme(
                look = look,
                isDark = darkTheme,
                motionScheme = motion.scheme,
                systemBarAppearance = false,
                content = content,
            )
        }
    }
}
