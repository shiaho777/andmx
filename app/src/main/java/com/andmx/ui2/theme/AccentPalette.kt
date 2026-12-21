package com.andmx.ui2.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import com.andmx.settings.BackgroundTint
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb

data class AccentPalette(val pale: Color, val deep: Color) {
    companion object {
        val PaleBlue = AccentPalette(Color(0xFFE3ECFF), Color(0xFF12357F))
        val Mint = AccentPalette(Color(0xFFDCF3E5), Color(0xFF19543E))
        val Blush = AccentPalette(Color(0xFFFFE3EC), Color(0xFF802F50))
        val Lavender = AccentPalette(Color(0xFFEBE5F6), Color(0xFF554071))
        val Ivory = AccentPalette(Color(0xFFECEDE7), Color(0xFF484639))
        val Default = Ivory
        val Gray = AccentPalette(Color(0xFFEAEAEA), Color(0xFF343434))

        private val presets = listOf(Ivory, PaleBlue, Mint, Blush, Lavender).associateBy { it.pale }

        fun fromHex(hex: String): AccentPalette =
            if (hex == "gray") Gray else parseAccentHex(hex)?.let(::from) ?: Default

        fun from(color: Color): AccentPalette {
            val seed = color.convert(ColorSpaces.Srgb)
            presets[seed]?.let { return it }
            val hsv = AccentHsv.from(seed)
            val light = seed.luminance()
            val pale = if (light in 0.73f..0.86f) seed else {
                hsv.tone(.74f + hsv.brightness * .10f, hsv.saturation.coerceAtMost(.32f))
            }
            val deep = if (light in 0.035f..0.075f) seed else {
                hsv.tone(.036f + hsv.brightness * .032f, (hsv.saturation * 3.6f).coerceAtMost(.9f))
            }
            return AccentPalette(pale, deep)
        }
    }
}

data class AccentHsv(val hue: Float, val saturation: Float, val brightness: Float) {
    val color: Color get() = Color.hsv(hue, saturation, brightness)

    internal fun tone(luminance: Float, saturation: Float): Color {
        fun sample(level: Float) = if (level < .5f) Color.hsv(hue, saturation, 2f * level)
            else Color.hsv(hue, saturation * (2f - 2f * level), 1f)
        var low = 0f
        var high = 1f
        repeat(11) {
            val level = (low + high) / 2f
            if (sample(level).luminance() < luminance) low = level else high = level
        }
        return sample(high)
    }

    companion object {
        fun from(color: Color, previousHue: Float = 0f): AccentHsv {
            val (r, g, b) = color.convert(ColorSpaces.Srgb)
            val max = maxOf(r, g, b)
            val span = max - minOf(r, g, b)
            if (span == 0f) return AccentHsv(previousHue, 0f, max)
            val sector = when (max) {
                r -> (g - b) / span
                g -> (b - r) / span + 2f
                else -> (r - g) / span + 4f
            }
            return AccentHsv((sector * 60f + 360f) % 360f, span / max, max)
        }
    }
}

fun parseAccentHex(hex: String): Color? {
    val raw = hex.trim().removePrefix("#")
    if (raw.length != 6 || raw.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return Color(0xFF000000 or raw.toLong(16))
}

fun Color.accentHex(): String = (toArgb() and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

internal fun contrastRatio(first: Color, second: Color): Float {
    val a = first.luminance()
    val b = second.luminance()
    return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
}

internal fun readableAccent(accent: Color, background: Color, dark: Boolean): Color {
    if (contrastRatio(accent, background) >= 4.5f) return accent
    val fallback = if (dark) Color(0xFFF2F2F4) else Color(0xFF15161A)
    var low = 0f
    var high = 1f
    repeat(12) {
        val middle = (low + high) / 2f
        if (contrastRatio(lerp(accent, fallback, middle), background) >= 4.5f) {
            high = middle
        } else {
            low = middle
        }
    }
    val adjusted = lerp(accent, fallback, high)
    return if (contrastRatio(adjusted, background) >= 4.5f) adjusted else fallback
}

fun AccentPalette.colorScheme(dark: Boolean, tint: BackgroundTint = BackgroundTint.Standard): ColorScheme {
    val strength = when (tint) {
        BackgroundTint.Soft -> if (dark) .14f else .38f
        BackgroundTint.Standard -> if (dark) .32f else .76f
        BackgroundTint.Rich -> if (dark) .52f else 1f
    }
    val base = if (dark) DarkColors else LightColors
    if (this == AccentPalette.Gray) {
        val neutral = when (tint) {
            BackgroundTint.Standard -> return base
            BackgroundTint.Soft -> if (dark) Color.Black else Color.White
            BackgroundTint.Rich -> if (dark) Color(0xFF454545) else Color(0xFFBFBFBF)
        }
        fun shift(color: Color) = lerp(color, neutral, .26f)
        return base.copy(
            background = shift(base.background), surface = shift(base.surface),
            surfaceVariant = shift(base.surfaceVariant), surfaceContainer = shift(base.surfaceContainer),
            surfaceContainerLow = shift(base.surfaceContainerLow), surfaceContainerHigh = shift(base.surfaceContainerHigh),
            surfaceContainerLowest = shift(base.surfaceContainerLowest), surfaceContainerHighest = shift(base.surfaceContainerHighest),
        )
    }
    val tone = if (dark) deep else pale
    fun layer(neutral: Color, weight: Float = 1f) = tone.copy(alpha = strength * weight).compositeOver(neutral)
    return if (dark) {
        val bright = layer(Color(0xFF343434))
        val supporting = readableAccent(readableAccent(Color(0xFFA6A8B0), bright, dark = true), deep, dark = true)
        base.copy(
            primary = pale,
            onPrimary = deep,
            primaryContainer = deep,
            onPrimaryContainer = pale,
            secondaryContainer = layer(Color(0xFF414141)),
            onSecondaryContainer = pale,
            background = layer(Color(0xFF090909)),
            onBackground = Color(0xFFF2F2F4),
            surface = layer(Color(0xFF181818)),
            onSurface = Color(0xFFF2F2F4),
            surfaceVariant = layer(Color(0xFF272727)),
            onSurfaceVariant = supporting,
            surfaceBright = bright,
            surfaceDim = layer(Color(0xFF090909)),
            surfaceContainerLowest = layer(Color(0xFF0D0D0D)),
            surfaceContainerLow = layer(Color(0xFF121212)),
            surfaceContainer = layer(Color(0xFF202020)),
            surfaceContainerHigh = layer(Color(0xFF272727)),
            surfaceContainerHighest = layer(Color(0xFF313131)),
            outline = Color(0xFF85858C),
            outlineVariant = layer(Color(0xFF424242)),
            inversePrimary = deep,
            inverseSurface = Color(0xFFEAEAEE),
            inverseOnSurface = Color(0xFF15161A),
            surfaceTint = Color.Transparent,
            scrim = Color.Black,
        )
    } else {
        base.copy(
            primary = deep,
            onPrimary = pale,
            primaryContainer = pale,
            onPrimaryContainer = deep,
            secondaryContainer = layer(Color(0xFFE4E4E4), .44f),
            onSecondaryContainer = deep,
            background = layer(Color.White),
            onBackground = Color(0xFF15161A),
            surface = layer(Color.White, .4f),
            onSurface = Color(0xFF15161A),
            surfaceVariant = layer(Color(0xFFEAEAEA), .44f),
            onSurfaceVariant = Color(0xFF51535C),
            surfaceBright = layer(Color.White, .24f),
            surfaceDim = layer(Color(0xFFDEDEDE), .5f),
            surfaceContainerLowest = layer(Color.White, .16f),
            surfaceContainerLow = layer(Color(0xFFF1F1F1), .26f),
            surfaceContainer = layer(Color(0xFFE6E6E6), .36f),
            surfaceContainerHigh = layer(Color(0xFFE0E0E0), .36f),
            surfaceContainerHighest = layer(Color(0xFFD9D9D9), .36f),
            outline = Color(0xFF767880),
            outlineVariant = layer(Color(0xFFCDCDCD), .36f),
            inversePrimary = pale,
            inverseSurface = Color(0xFF1B1B1F),
            inverseOnSurface = Color(0xFFF2F2F4),
            surfaceTint = Color.Transparent,
            scrim = Color.Black,
        )
    }
}
