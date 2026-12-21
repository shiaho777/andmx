package com.andmx.computeruse

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Rect
import android.text.InputType
import android.os.PowerManager
import android.view.accessibility.AccessibilityNodeInfo

internal data class WindowStamp(val owner: String, val window: Int, val generation: Long, val layout: Int, val epoch: Long = 0)

private val protectedField = Regex(
    "密码|验证码|安全码|支付口令|password|passcode|one.time.code|verification.code|security.code|\\b(otp|cvv|pin)\\b",
    RegexOption.IGNORE_CASE,
)
private val protectedAction = Regex("确认支付|立即支付|确认转账|确认付款|pay now|confirm payment|confirm transfer", RegexOption.IGNORE_CASE)

internal fun sensitiveControl(password: Boolean, editable: Boolean, label: String): Boolean =
    password || protectedAction.containsMatchIn(label) || (editable && protectedField.containsMatchIn(label.replace('_', ' ')))

internal fun AccessibilityNodeInfo.sensitive(): Boolean {
    val variation = inputType and InputType.TYPE_MASK_VARIATION
    val secret = when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else -> false
    }
    return sensitiveControl(isPassword || secret, isEditable,
        listOfNotNull(hintText, contentDescription, viewIdResourceName, text?.take(100)).joinToString(" "))
}

internal fun Context.screenUnlocked(): Boolean =
    getSystemService(PowerManager::class.java)?.isInteractive == true &&
        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false

internal fun AndmxAccessibilityService.windowStamp(): WindowStamp? = runCatching {
    val control = ScreenControl.current
    if (control.paused || !screenUnlocked()) return null
    val generation = windowGeneration
    val root = rootInActiveWindow ?: return null
    try {
        val owner = root.packageName?.toString() ?: return null
        if (owner in setOf("com.android.permissioncontroller", "com.google.android.permissioncontroller")) return null
        var budget = 500
        var layout = 1
        val bounds = Rect()
        fun inspect(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (--budget < 0 || depth > 48 || node.sensitive()) return false
            node.getBoundsInScreen(bounds)
            layout = layout * 31 + bounds.hashCode()
            layout = layout * 31 + node.className?.toString().hashCode()
            layout = layout * 31 + node.viewIdResourceName.orEmpty().hashCode()
            layout = layout * 31 + node.isFocused.hashCode()
            layout = layout * 31 + node.isEnabled.hashCode()
            if (node.isClickable || node.isEditable || node.isScrollable) {
                layout = layout * 31 + node.text?.take(100)?.toString().hashCode()
                layout = layout * 31 + node.contentDescription?.take(100)?.toString().hashCode()
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    if (!inspect(child, depth + 1)) return false
                } finally {
                    child.recycle()
                }
            }
            return true
        }
        if (!inspect(root, 0) || generation != windowGeneration) return null
        if (!ScreenControl.valid(control.epoch)) return null
        WindowStamp(owner, root.windowId, generation, layout, control.epoch)
    } finally {
        root.recycle()
    }
}.getOrNull()
