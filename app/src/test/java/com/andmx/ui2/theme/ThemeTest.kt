package com.andmx.ui2.theme

import androidx.compose.animation.core.SnapSpec
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.andmx.settings.ProviderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test fun systemIsDefaultAndManualModesOverrideBothSystemStates() {
        assertEquals("system", ProviderSettings().themeMode)
        for (system in listOf(false, true)) {
            assertEquals(system, resolveDarkTheme("system", system))
            assertEquals(system, resolveDarkTheme("unknown", system))
            assertEquals(false, resolveDarkTheme("light", system))
            assertEquals(true, resolveDarkTheme("dark", system))
        }
    }

    @Test fun primaryAndTextStayReadableInBothModes() {
        fun readable(ink: Color, layer: Color) {
            val a = ink.luminance()
            val b = layer.luminance()
            assertTrue("$ink on $layer", (maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f)
        }
        for (theme in listOf(LightColors, DarkColors)) {
            readable(theme.onPrimary, theme.primary)
            readable(theme.onPrimaryContainer, theme.primaryContainer)
            val layers = listOf(
                theme.background, theme.surface, theme.surfaceContainerHighest, theme.surfaceBright,
                theme.surfaceDim, theme.primaryContainer, theme.surfaceContainer, theme.surfaceContainerLow,
            )
            for (layer in layers) {
                for (ink in listOf(theme.primary, theme.onSurfaceVariant, theme.onSurface)) readable(ink, layer)
            }
        }
    }

    @Test fun systemBarTransitionKeepsBothIconColorsReadable() {
        val background = SystemBarTransitionColor.luminance()
        val darkIcon = Color.Black.copy(alpha = .6f).compositeOver(SystemBarTransitionColor).luminance()
        assertTrue((background + .05f) / (darkIcon + .05f) >= 3f)
        assertTrue(1.05f / (background + .05f) >= 3f)
    }

    @Test fun reducedMotionAlsoDisablesPressAndPageSprings() {
        with(Motion.Reduced) {
            assertTrue(listOf(fastSpatial, defaultSpatial, slowSpatial, release, pageTravel, itemTravel, defaultExpand)
                .all { it is SnapSpec<*> })
        }
    }
}
