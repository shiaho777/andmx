package com.andmx.computeruse

import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

internal data class ControlState(val epoch: Long = 0, val paused: Boolean = false, val target: String = "")

internal object ScreenControl {
    private val state = MutableStateFlow(ControlState())
    val changes = state.asStateFlow()
    val current get() = state.value

    fun reset() = state.update { ControlState(it.epoch + 1) }
    fun pause(value: Boolean) = state.update {
        if (value == it.paused) it else ControlState(it.epoch + 1, value)
    }

    fun target(owner: String) = state.update { if (it.paused) it else it.copy(target = owner.take(100)) }
    fun valid(epoch: Long) = current.let { !it.paused && it.epoch == epoch }
}

internal enum class MatchStatus { READY, WAITING, AMBIGUOUS, BLOCKED, TIMEOUT }

internal fun matchStatus(condition: String, matches: List<Boolean>): MatchStatus = when {
    condition == "gone" -> if (matches.isEmpty()) MatchStatus.READY else MatchStatus.WAITING
    matches.size > 1 -> MatchStatus.AMBIGUOUS
    matches.isEmpty() -> MatchStatus.WAITING
    condition == "visible" || condition == "enabled" && matches.single() -> MatchStatus.READY
    else -> MatchStatus.WAITING
}

internal suspend fun awaitCondition(timeout: Long, check: () -> MatchStatus): MatchStatus =
    withTimeoutOrNull(timeout) {
        var result = check()
        while (result == MatchStatus.WAITING) {
            delay(180)
            result = check()
        }
        result
    } ?: MatchStatus.TIMEOUT

internal fun AndmxAccessibilityService.checkTarget(stamp: WindowStamp, condition: String, query: String): MatchStatus {
    val before = windowStamp() ?: return MatchStatus.BLOCKED
    if (before.owner != stamp.owner || before.epoch != stamp.epoch) return MatchStatus.BLOCKED
    val root = rootInActiveWindow ?: return MatchStatus.WAITING
    val matches = mutableListOf<Boolean>()
    var budget = 500
    fun visit(node: AccessibilityNodeInfo, depth: Int): Boolean {
        if (depth > 48 || --budget < 0 || node.sensitive() || node.windowId != before.window) return false
        if (node.isVisibleToUser && listOf(node.text, node.contentDescription, node.viewIdResourceName)
                .any { it?.toString()?.trim()?.equals(query, ignoreCase = true) == true }) {
            matches += node.isEnabled
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: return false
            try {
                if (!visit(child, depth + 1)) return false
            } finally {
                child.recycle()
            }
        }
        return true
    }
    return try {
        if (!visit(root, 0) || windowStamp() != before) MatchStatus.WAITING else matchStatus(condition, matches)
    } finally {
        root.recycle()
    }
}
