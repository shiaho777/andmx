package com.andmx.ui2.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.andmx.settings.ProviderSettings
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

val ZCodeSuccess = Color(0xFF46BF72)
val ZCodeWarning = Color(0xFFFF8A30)
val ZCodeDestructive = Color(0xFFFF5C5C)

private val WorkspaceInk = Color(0xFF0D0D0D)
private val WorkspaceSelection = Color(0xFFEAEAEA)
private val WorkspaceAccent = Color(0xFF0066DD)
private val WorkspaceCanvasLight = Color(0xFFF8F8F8)
private val WorkspaceCanvasDark = Color(0xFF161616)
private val WorkspaceCardDark = Color(0xFF2B2B2B)

internal val LightColors = lightColorScheme(
    primary = WorkspaceInk,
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
    surfaceVariant = Color(0xFFF0F0F0),
    onSurfaceVariant = Color(0xFF555555),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = WorkspaceCanvasLight,
    surfaceContainer = Color(0xFFF0F0F0),
    surfaceContainerHigh = Color(0xFFECECEE),
    surfaceContainerHighest = Color(0xFFE5E5E5),
    outline = Color(0xFF767676),
    outlineVariant = Color(0xFFDEDEDE),
    surfaceTint = WorkspaceInk,
    inverseSurface = Color(0xFF262626),
    inverseOnSurface = Color(0xFFF8F8F8),
    inversePrimary = Color(0xFFF2F2F2),
    error = Color(0xFFAC2E35),
    onError = Color.White,
    errorContainer = Color(0xFFF8E5E6),
    onErrorContainer = Color(0xFF771B24),
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFF2F2F2),
    onPrimary = WorkspaceInk,
    primaryContainer = Color(0xFF343434),
    onPrimaryContainer = Color(0xFFF2F2F2),
    secondary = Color(0xFF9AD0AC),
    onSecondary = Color(0xFF143621),
    secondaryContainer = Color(0xFF343434),
    onSecondaryContainer = Color(0xFFF2F2F2),
    tertiary = Color(0xFFDCBD8D),
    onTertiary = Color(0xFF493416),
    tertiaryContainer = Color(0xFF413429),
    onTertiaryContainer = Color(0xFFF4D9AE),
    background = WorkspaceCanvasDark,
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF202020),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = WorkspaceCardDark,
    onSurfaceVariant = Color(0xFFB5B5B5),
    surfaceContainerLowest = Color(0xFF121212),
    surfaceContainerLow = WorkspaceCanvasDark,
    surfaceContainer = Color(0xFF202020),
    surfaceContainerHigh = WorkspaceCardDark,
    surfaceContainerHighest = Color(0xFF363636),
    outline = Color(0xFF909090),
    outlineVariant = Color(0xFF3C3C3C),
    surfaceTint = Color(0xFFF2F2F2),
    inverseSurface = Color(0xFFEAEAEA),
    inverseOnSurface = WorkspaceInk,
    inversePrimary = WorkspaceInk,
    error = Color(0xFFF4ADB0),
    onError = Color(0xFF54171C),
    errorContainer = Color(0xFF4E292C),
    onErrorContainer = Color(0xFFFBD9DC),
)

@Composable
internal fun workspaceLinkColor(): Color =
    if (LocalAccentPalette.current == AccentPalette.Gray) {
        if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFF8BC1FF) else WorkspaceAccent
    } else MaterialTheme.colorScheme.primary

private val WorkspaceShapes = Shapes(
    extraSmall = Chrome.tile,
    small = Chrome.control,
    medium = Chrome.inset,
    large = Chrome.panel,
    extraLarge = RoundedCornerShape(22.dp),
)

internal val LocalAccentPreview = compositionLocalOf<(Color?) -> Unit> { {} }
internal val LocalAccentPalette = compositionLocalOf { AccentPalette.Default }

@Composable
internal fun SheetSystemBars() {
    val view = LocalView.current
    val window = (view as? DialogWindowProvider ?: view.parent as? DialogWindowProvider)?.window ?: return
    val light = MaterialTheme.colorScheme.background.luminance() > .5f
    SideEffect {
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
    }
}

@Composable
fun AndMX2Theme(
    settings: ProviderSettings = ProviderSettings(),
    content: @Composable () -> Unit,
) {
    val darkTheme = when (settings.themeMode) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val preview = remember { mutableStateOf<Color?>(null) }
    val previewAccent = remember { { color: Color? -> preview.value = color } }
    val wallpaper = if (settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context).primary else dynamicLightColorScheme(context).primary
    } else null
    val seed = preview.value ?: wallpaper
    val palette = remember(seed, settings.accent) {
        seed?.let(AccentPalette::from) ?: AccentPalette.fromHex(settings.accent)
    }
    val colorScheme = remember(palette, darkTheme, settings.backgroundTint) {
        palette.colorScheme(darkTheme, settings.backgroundTint)
    }
    val family = rememberFont(settings.uiFont)
    val reading = if (settings.readingFont == "inherit") family else rememberFont(settings.readingFont)
    val typography = remember(family) { AndMXTypography.withFont(family) }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val window = activity.window
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(
        LocalMotion provides rememberMotion(),
        LocalAccentPreview provides previewAccent,
        LocalAccentPalette provides palette,
        LocalReadingFont provides reading,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = WorkspaceShapes,
            content = content,
        )
    }
}
