package com.andmx.computeruse

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal class ScreenChanges {
    private val changes = MutableStateFlow(0L)
    val version: Long get() = changes.value

    fun changed() {
        changes.value++
    }

    suspend fun awaitSettled(before: Long) {
        withTimeoutOrNull(1_200L) {
            var observed = changes.first { it != before }
            while (true) {
                observed = withTimeoutOrNull(150L) { changes.first { it != observed } } ?: break
            }
        }
    }
}
