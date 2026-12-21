package com.andmx.ui2.chat

import androidx.compose.runtime.*
import kotlinx.coroutines.delay

internal fun revealEnd(text: String, start: Int, remainingSteps: Int): Int {
    if (remainingSteps <= 1 || text.length - start <= 24) return text.length
    val count = ((text.length - start + remainingSteps - 1) / remainingSteps).coerceAtLeast(12)
    val end = (start + count).coerceAtMost(text.length)
    return if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end + 1 else end
}

@Composable
internal fun streamPresentation(id: String, text: String, animate: Boolean): String {
    if (!animate || text.length > 20000) return text
    var shown by remember(id) { mutableStateOf(text) }
    val latest by rememberUpdatedState(text)
    LaunchedEffect(id) {
        snapshotFlow { latest }.collect {
            var remaining = 6
            if (!latest.startsWith(shown)) shown = latest
            while (shown.length < latest.length) {
                val current = latest
                shown = current.substring(0, revealEnd(current, shown.length, remaining--))
                if (shown.length < current.length) delay(40)
            }
        }
    }
    return if (text.startsWith(shown)) shown else text
}
