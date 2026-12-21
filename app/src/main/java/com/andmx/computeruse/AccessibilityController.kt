package com.andmx.computeruse

import android.content.Context
import android.provider.Settings
import android.text.TextUtils

/**
 * Facade over the screen-operation stack. It validates that the
 * [AndmxAccessibilityService] is enabled and that coordinates are in-bounds,
 * then delegates to the live [AndmxAccessibilityService.instance].
 *
 * Safety: this is the gate that enforces the "do not automate the host app"
 * constraint (Codex Computer Use parity) — it refuses to act when the
 * foreground window is AndMX itself.
 */
internal fun hostNavigationBlock(key: String, foregroundPackage: String?, hostPackage: String): String? {
    val normalized = key.trim().lowercase()
    val back = normalized == "back" || normalized == "返回"
    val home = normalized == "home" || normalized == "主页"
    if (!back && !home) return null
    if (foregroundPackage != null && foregroundPackage != hostPackage) return null
    return if (back) {
        "当前前台是 AndMX 自己，按返回会关掉这个对话。先打开要操作的应用，再按返回。"
    } else {
        "当前前台是 AndMX 自己，按主页会离开这个对话。先切换到要操作的应用。"
    }
}

class AccessibilityController(private val context: Context) {

    /** True if the user has enabled our service in system Accessibility settings. */
    fun isServiceEnabled(): Boolean {
        val expected = context.packageName + "/" + AndmxAccessibilityService::class.java.name
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
        while (splitter.hasNext()) {
            if (splitter.next().equals(expected, ignoreCase = true)) return true
        }
        return false
    }

    /** True if the service is connected and ready to dispatch gestures. */
    val isReady: Boolean get() = AndmxAccessibilityService.isConnected

    suspend fun tap(x: Int, y: Int): Result<Unit> {
        val service = AndmxAccessibilityService.instance ?: return notConnected()
        service.windowStamp() ?: return Result.failure(IllegalStateException("页面受保护或已锁屏，请手动操作"))
        if (!inBounds(x, y)) return Result.failure(IllegalArgumentException("坐标越界: ($x,$y)"))
        val ok = service.tap(x.toFloat(), y.toFloat())
        return if (ok) Result.success(Unit) else Result.failure(RuntimeException("点击被取消"))
    }

    suspend fun longPress(x: Int, y: Int, durationMs: Long = 600L): Result<Unit> {
        val service = AndmxAccessibilityService.instance ?: return notConnected()
        service.windowStamp() ?: return Result.failure(IllegalStateException("页面受保护或已锁屏，请手动操作"))
        if (!inBounds(x, y)) return Result.failure(IllegalArgumentException("坐标越界: ($x,$y)"))
        val ok = service.tap(x.toFloat(), y.toFloat(), durationMs)
        return if (ok) Result.success(Unit) else Result.failure(RuntimeException("长按被取消"))
    }

    suspend fun doubleTap(x: Int, y: Int, gapMs: Long = 80L): Result<Unit> {
        val service = AndmxAccessibilityService.instance ?: return notConnected()
        val stamp = service.windowStamp() ?: return Result.failure(IllegalStateException("页面受保护或已锁屏，请手动操作"))
        if (!inBounds(x, y)) return Result.failure(IllegalArgumentException("坐标越界: ($x,$y)"))
        if (!service.tap(x.toFloat(), y.toFloat())) {
            return Result.failure(RuntimeException("双击第一次点击被取消"))
        }
        kotlinx.coroutines.delay(gapMs)
        if (service.windowStamp() != stamp) return Result.failure(IllegalStateException("页面已变化，请重新截图"))
        val ok = service.tap(x.toFloat(), y.toFloat())
        return if (ok) Result.success(Unit) else Result.failure(RuntimeException("双击第二次点击被取消"))
    }

    suspend fun clearNotifications(): Result<String> {
        val service = AndmxAccessibilityService.instance ?: return notConnectedResult()
        service.windowStamp() ?: return Result.failure(IllegalStateException("页面受保护或已锁屏，请手动操作"))
        val report = service.clearNotifications()
        return if (report.ok) Result.success(report.detail)
        else Result.failure(RuntimeException(report.detail))
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 250L): Result<Unit> {
        val service = AndmxAccessibilityService.instance ?: return notConnected()
        service.windowStamp() ?: return Result.failure(IllegalStateException("页面受保护或已锁屏，请手动操作"))
        val ok = service.swipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), durationMs)
        return if (ok) Result.success(Unit) else Result.failure(RuntimeException("滑动被取消"))
    }

    fun typeText(text: String): Result<Unit> {
        val service = AndmxAccessibilityService.instance ?: return notConnected()
        val ok = service.typeText(text)
        return if (ok) Result.success(Unit) else Result.failure(RuntimeException("找不到可输入的焦点"))
    }

    suspend fun sendKey(key: String): Result<Unit> {
        val service = AndmxAccessibilityService.instance ?: return notConnected()
        service.windowStamp() ?: return Result.failure(IllegalStateException("页面受保护或已锁屏，请手动操作"))
        hostNavigationBlock(key, service.foregroundPackage(), context.packageName)?.let {
            return Result.failure(IllegalStateException(it))
        }
        val normalized = key.trim().lowercase()
        if (normalized == "notifications_clear" || normalized == "清除通知") {
            return clearNotifications().map { }
        }
        val ok = service.sendKey(key)
        return if (ok) Result.success(Unit) else Result.failure(RuntimeException("按键失败: $key"))
    }

    private fun inBounds(x: Int, y: Int): Boolean {
        val (w, h) = MediaProjectionManagerHolder.realScreenSize(context)
        return x in 0 until w && y in 0 until h
    }

    private fun notConnected(): Result<Unit> =
        Result.failure(IllegalStateException("无障碍服务未连接,请到系统设置 → 无障碍中开启 AndMX 服务"))

    fun dumpUiTree(maxNodes: Int = 220): Result<String> {
        val service = AndmxAccessibilityService.instance ?: return notConnectedResult()
        return Result.success(service.dumpUiTree(maxNodes))
    }

    fun resolveUi(query: String): Result<String> {
        val service = AndmxAccessibilityService.instance ?: return notConnectedResult()
        val hits = service.resolveUi(query)
        if (hits.isEmpty()) return Result.success("(no match for $query)")
        val text = hits.joinToString("\n") { h ->
            "x=${h.cx} y=${h.cy} bounds=${h.bounds} clickable=${h.clickable} cls=${h.cls} text=\"${h.text}\" desc=\"${h.desc}\" id=${h.id}"
        }
        return Result.success(text)
    }

    private fun <T> notConnectedResult(): Result<T> =
        Result.failure(IllegalStateException("无障碍服务未连接,请到系统设置 → 无障碍中开启 AndMX 服务"))

}
