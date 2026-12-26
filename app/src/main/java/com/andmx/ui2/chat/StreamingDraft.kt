package com.andmx.ui2.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class StreamingDraft(private val scope: CoroutineScope) {
    private val value = MutableStateFlow("" to "")
    val frame = value.asStateFlow()
    private var next: Job? = null

    fun reset() {
        next?.cancel()
        next = null
        value.value = "" to ""
    }

    fun publish(id: String, text: StringBuilder) {
        if (value.value.first != id) {
            next?.cancel()
            value.value = id to text.toString()
        } else if (next?.isActive != true) {
            next = scope.launch {
                delay(when {
                    text.length > 48000 -> 120L
                    text.length > 12000 -> 64L
                    else -> 32L
                })
                if (value.value.first == id && text.isNotEmpty()) value.value = id to text.toString()
            }
        }
    }
}
