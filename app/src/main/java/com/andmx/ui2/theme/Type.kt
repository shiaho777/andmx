package com.andmx.ui2.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ui.feice.mochi.theme.MochiTextStyles

val AndMXTypography = Typography(
    headlineLarge = TextStyle(fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp),
    headlineMedium = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.4).sp),
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
)

internal fun Typography.mochiStyles() = MochiTextStyles(
    displayLarge, displayMedium, displaySmall,
    headlineLarge, headlineMedium, headlineSmall,
    titleLarge, titleMedium, titleSmall,
    bodyLarge, bodyMedium, bodySmall,
    labelLarge, labelMedium, labelSmall,
    largeTitle = headlineLarge,
    navTitle = titleMedium,
    body = bodyLarge.copy(fontWeight = FontWeight.Medium),
    subhead = bodyMedium,
    footnote = bodySmall,
)

object AndMXType {
    val chatBody = TextStyle(fontSize = 16.sp, lineHeight = 25.sp)
    val chatBodyMuted = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp)
    val cardTitle = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val cardMeta = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val micro = TextStyle(fontSize = 11.sp, lineHeight = 14.sp)
    val code = TextStyle(fontSize = 13.sp, lineHeight = 19.sp)
    val stat = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val statLarge = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val input = TextStyle(fontSize = 16.sp, lineHeight = 24.sp)
}