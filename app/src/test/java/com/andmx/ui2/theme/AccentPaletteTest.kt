package com.andmx.ui2.theme

import androidx.compose.ui.graphics.Color
import com.andmx.settings.BackgroundTint
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class AccentPaletteTest {
    @Test
    fun hexEntryAndPickerAgree() {
        for (value in listOf("000000", "FFFFFF", "12357F", "E3ECFF", "FF00FF", "00FF88", "000012")) {
            val color = requireNotNull(parseAccentHex(" #${value.lowercase()} "))
            assertEquals(value, AccentHsv.from(color).color.accentHex())
        }
        for (bad in listOf("abc", "00112233", "-12345", "1.0000", "##AABBCC", "123ZZZ")) assertNull(parseAccentHex(bad))
        assertEquals(240f, AccentHsv.from(Color.White, 240f).hue)
    }

    @Test
    fun emptyAndInvalidSettingsUseIvoryAndSavedBlueKeepsItsPalette() {
        for (hex in listOf("", "invalid", "#ecede7")) assertEquals(AccentPalette.Ivory, AccentPalette.fromHex(hex))
        assertEquals(AccentPalette.PaleBlue, AccentPalette.fromHex("E3ECFF"))
    }

    @Test
    fun tintChangesPageAndPanelsWithoutChangingTheSelection() {
        for (dark in listOf(false, true)) {
            val palette = AccentPalette.PaleBlue
            val layers = BackgroundTint.entries.map { palette.colorScheme(dark, it) }
            assertEquals(1, layers.map { it.primaryContainer }.distinct().size)
            assertEquals(3, layers.map { it.background }.distinct().size)
            assertEquals(3, layers.map { it.surface }.distinct().size)
            assertTrue(layers.all { it.background != it.surface && it.surface != it.surfaceContainer })
            assertTrue(layers.zipWithNext().all { (a, b) -> b.background.blue - b.background.red > a.background.blue - a.background.red })
            if (!dark) assertEquals(AccentPalette.PaleBlue.pale, layers.last().background)
        }
    }

    @Test
    fun primaryAndTextStayReadableAcrossThePicker() {
        for (h in 0..360 step 15) for (s in 0..4) for (v in 0..10) {
            val seed = Color.hsv(h.toFloat(), s / 4f, v / 10f)
            val palette = AccentPalette.from(seed)
            for (tint in BackgroundTint.entries) {
                val light = palette.colorScheme(false, tint)
                val dark = palette.colorScheme(true, tint)
                assertEquals(palette.pale, light.primaryContainer)
                assertEquals(palette.deep, dark.primaryContainer)
                for (theme in listOf(light, dark)) {
                    assertTrue(contrastRatio(theme.onPrimaryContainer, theme.primaryContainer) >= 4.5f)
                    val layers = listOf(
                        theme.background, theme.surface, theme.surfaceContainerHighest, theme.surfaceBright,
                        theme.surfaceDim, theme.primaryContainer, theme.surfaceContainer, theme.surfaceContainerLow,
                    )
                    for (layer in layers) {
                        for (ink in listOf(theme.primary, theme.onSurfaceVariant, theme.onSurface)) {
                            assertTrue("$seed, $tint, $ink on $layer", contrastRatio(ink, layer) >= 4.5f)
                        }
                    }
                }
            }
        }
    }
}
