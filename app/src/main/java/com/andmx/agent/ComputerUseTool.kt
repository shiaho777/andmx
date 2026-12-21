package com.andmx.agent

import android.content.Context
import com.andmx.computeruse.ScreenControl
import com.andmx.computeruse.MatchStatus
import com.andmx.computeruse.awaitCondition
import com.andmx.computeruse.checkTarget
import com.andmx.computeruse.AndmxAccessibilityService
import com.andmx.computeruse.WindowStamp
import com.andmx.computeruse.windowStamp
import kotlinx.coroutines.sync.withLock
import com.andmx.computeruse.AccessibilityController
import com.andmx.computeruse.CaptureGeometry
import com.andmx.computeruse.ScreenCaptor
import com.andmx.computeruse.MediaProjectionManagerHolder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class ComputerUseTool(context: Context) : Tool {
    override val name = "computer"
    override val description =
        "Android Use：操作这台设备的屏幕。先 screenshot 看画面，再用截图像素做 click/long_press/double_tap/type/scroll/swipe/key。" +
            "截图会作为图像跟在工具结果后面，直接看图，不要用 shell 找 png。" +
            "guest shell 没有 adb、screencap、input。输入文字如果失败就改用点击，不要把成功回执当成字已经进了输入框。" +
            "需要屏幕录制和无障碍权限。wait 可在截图后等待同一应用中目标出现、消失或启用，完成后重新截图。"
    override val risk = ToolRisk.EXECUTE

    private val screenCaptor = ScreenCaptor.get(context)
    private val controller = AccessibilityController(context)
    private val actions = kotlinx.coroutines.sync.Mutex()
    private var lastSeen: CaptureGeometry? = null
    private var target: WindowStamp? = null

    override val parameters: JsonObject = computerUseParameters()

    override suspend fun execute(args: JsonObject): ToolResult {
        if (!AndroidUsePolicy.enabled) return ToolResult("Android Use 已禁用", isError = true)
        val epoch = ScreenControl.current.epoch
        return actions.withLock {
            if (!ScreenControl.valid(epoch)) return@withLock ToolResult("用户已接管，请暂停操作", isError = true)
            val result = perform(args)
            if (ScreenControl.valid(epoch)) result else {
                target = null
                ToolResult("屏幕控制已中断，请用户核对执行结果，恢复后重新截图", isError = true)
            }
        }
    }

    private suspend fun perform(args: JsonObject): ToolResult {
        val action = args["action"]?.jsonPrimitive?.content?.lowercase()
            ?: return ToolResult("缺少参数 action", isError = true)

        val route = routeComputerAction(action) ?: return ToolResult("未知 action: $action", isError = true)
        val service = AndmxAccessibilityService.instance
        if (route != ComputerAction.SCREENSHOT && route != ComputerAction.WAIT) {
            val expected = target
            target = null
            if (expected == null || service?.windowStamp() != expected || screenCaptor.coordinateSpace(lastSeen) == null) {
                return ToolResult("页面已变化、锁屏或目标受保护。请重新截图，敏感操作由用户完成。", isError = true)
            }
        }
        val changes = service?.screenChanges
        val before = changes?.version
        val result = when (route) {
            ComputerAction.CLICK, ComputerAction.LONG_PRESS, ComputerAction.DOUBLE_TAP,
            ComputerAction.SCROLL, ComputerAction.SWIPE -> gesture(route, args)
            ComputerAction.TYPE -> doType(args)
            ComputerAction.KEY -> doKey(args)
            ComputerAction.WAIT -> return doWait(args)
            ComputerAction.SCREENSHOT -> return doScreenshot()
        }
        if (result.isError || !screenCaptor.isActive) return result
        if (before != null) changes.awaitSettled(before)
        if (route == ComputerAction.TYPE) return result
        val screenshot = doScreenshot()
        return if (screenshot.isError) result.copy(output = result.output + "。请重新截图。")
        else result.copy(imageUrls = screenshot.imageUrls)
    }

    // ── Actions ──────────────────────────────────────────────────────────────

    private suspend fun doScreenshot(): ToolResult {
        if (!MediaProjectionManagerHolder.isAuthorized) {
            return unavailable("屏幕录制未授权")
        }
        target = null
        val frame = screenCaptor.captureWhenReady()
            ?: return ToolResult("无法安全截屏，请检查授权或页面变化。敏感操作请手动完成。", isError = true)
        target = frame.stamp
        frame.stamp?.let { ScreenControl.target(it.owner) }
        lastSeen = frame.geometry
        return ToolResult(
            output = "已截屏 (${frame.geometry.imageWidth}x${frame.geometry.imageHeight})。坐标基于此截图分辨率。",
            imageUrls = listOf(frame.dataUrl),
        )
    }

    private fun doType(args: JsonObject): ToolResult {
        val text = args["text"]?.jsonPrimitive?.content
            ?: return ToolResult("缺少 text 参数", isError = true)
        val r = controller.typeText(text)
        val base = if (r.isSuccess) "已输入 ${text.codePointCount(0, text.length)} 个字符，请重新截图" else "输入失败: ${r.exceptionOrNull()?.message}"
        return ToolResult(base, isError = r.isFailure)
    }

    private suspend fun gesture(action: ComputerAction, args: JsonObject): ToolResult {
        val size = screenCaptor.coordinateSpace(lastSeen)
            ?: return ToolResult("坐标需要当前整屏截图。请重新截图；局部窗口截图无法定位到整屏。", isError = true)
        val coords = args["coordinate"] as? JsonArray
        fun point(index: Int): Pair<Int, Int>? {
            val x = (coords?.getOrNull(index) as? JsonPrimitive)?.intOrNull ?: return null
            val y = (coords.getOrNull(index + 1) as? JsonPrimitive)?.intOrNull ?: return null
            return size.screenPoint(x, y)
        }
        val start = if (action == ComputerAction.SCROLL && "coordinate" !in args) {
            size.width / 2 to size.height / 2
        } else point(0) ?: return ToolResult("起点必须是截图内的整数坐标", isError = true)
        val (x, y) = start
        val r = when (action) {
            ComputerAction.CLICK -> controller.tap(x, y)
            ComputerAction.LONG_PRESS -> controller.longPress(x, y)
            ComputerAction.DOUBLE_TAP -> controller.doubleTap(x, y)
            ComputerAction.SWIPE -> {
                val (endX, endY) = point(2) ?: return ToolResult("终点必须是截图内的整数坐标", isError = true)
                controller.swipe(x, y, endX, endY)
            }
            ComputerAction.SCROLL -> {
                val dir = args["scroll_direction"]?.jsonPrimitive?.content?.lowercase() ?: "down"
                val (endX, endY) = scrollEndpoint(x, y, dir)
                controller.swipe(x, y, endX.coerceIn(0, size.width - 1), endY.coerceIn(0, size.height - 1), 300L)
            }
            else -> error("Unexpected gesture $action")
        }
        return actionResult(r, action.name.lowercase(), "[$x,$y]")
    }

    private suspend fun doKey(args: JsonObject): ToolResult {
        val key = args["key"]?.jsonPrimitive?.content
            ?: return ToolResult("缺少 key 参数", isError = true)
        val normalized = key.trim().lowercase()
        if (normalized == "notifications_clear" || normalized == "清除通知") {
            val r = controller.clearNotifications()
            val base = r.getOrNull() ?: "清除通知失败: ${r.exceptionOrNull()?.message}"
            return ToolResult(base, isError = r.isFailure)
        }
        val r = controller.sendKey(key)
        return actionResult(r, "key", key)
    }

    private suspend fun doWait(args: JsonObject): ToolResult {
        val condition = args["condition"]?.jsonPrimitive?.content
        val duration = (args["duration"]?.jsonPrimitive?.intOrNull ?: if (condition == null) 1000 else 5000)
            .coerceIn(100, 10000).toLong()
        if (condition == null) {
            kotlinx.coroutines.delay(duration)
            return ToolResult("已等待 ${duration}ms")
        }
        val query = args["query"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (condition !in setOf("visible", "gone", "enabled") || query.length !in 1..120) {
            return ToolResult("请指定有效条件和简短的目标名称", isError = true)
        }
        val stamp = target ?: return ToolResult("请先重新截图", isError = true)
        target = null
        val status = awaitCondition(duration) {
            if (!MediaProjectionManagerHolder.isAuthorized) MatchStatus.BLOCKED
            else AndmxAccessibilityService.instance?.checkTarget(stamp, condition, query) ?: MatchStatus.BLOCKED
        }
        return when (status) {
            MatchStatus.READY -> ToolResult("目标条件已满足，请重新截图")
            MatchStatus.AMBIGUOUS -> ToolResult("存在多个匹配目标，请指定唯一控件 ID", isError = true)
            MatchStatus.BLOCKED -> ToolResult("应用已切换、操作暂停或窗口受保护，请手动核对", isError = true)
            else -> ToolResult("等待目标条件超时，请重新截图", isError = true)
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun scrollEndpoint(x: Int, y: Int, dir: String): Pair<Int, Int> = when (dir) {
        "up" -> x to (y - 400)
        "down" -> x to (y + 400)
        "left" -> (x - 400) to y
        "right" -> (x + 400) to y
        else -> x to (y + 400)
    }

    private fun actionResult(result: Result<Unit>, action: String, detail: String): ToolResult {
        val base = if (result.isSuccess) "已执行 $action ($detail)" else "$action 失败: ${result.exceptionOrNull()?.message}"
        return ToolResult(base, isError = result.isFailure)
    }

    private fun unavailable(reason: String): ToolResult =
        ToolResult("$reason。请用户到设置中授予屏幕录制权限后再试。", isError = true)
}

internal enum class ComputerAction {
    SCREENSHOT, CLICK, LONG_PRESS, DOUBLE_TAP, TYPE, SCROLL, SWIPE, KEY, WAIT
}

internal fun routeComputerAction(action: String): ComputerAction? = when (action.trim().lowercase()) {
    "screenshot" -> ComputerAction.SCREENSHOT
    "click" -> ComputerAction.CLICK
    "long_press" -> ComputerAction.LONG_PRESS
    "double_tap" -> ComputerAction.DOUBLE_TAP
    "type" -> ComputerAction.TYPE
    "scroll" -> ComputerAction.SCROLL
    "swipe" -> ComputerAction.SWIPE
    "key" -> ComputerAction.KEY
    "wait" -> ComputerAction.WAIT
    else -> null
}

internal fun computerUseParameters(): JsonObject = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") {
        putJsonObject("action") {
            put("type", "string")
            put("description", "要执行的动作")
            putJsonArray("enum") {
                add("screenshot"); add("click"); add("long_press"); add("double_tap")
                add("type"); add("scroll"); add("key"); add("wait"); add("swipe")
            }
        }
        putJsonObject("coordinate") {
            put("type", "array")
            put("description", "基于上次截图的坐标：click/long_press/double_tap/scroll 为 [x,y]，swipe 为 [x1,y1,x2,y2]")
            putJsonObject("items") { put("type", "integer") }
            put("minItems", 2)
            put("maxItems", 4)
        }
        putJsonObject("text") {
            put("type", "string")
            put("description", "(type) 要输入的文本")
        }
        putJsonObject("key") {
            put("type", "string")
            put("description", "(key) 按键: back/home/recents/lock_screen/notifications_clear 等")
        }
        putJsonObject("scroll_direction") {
            put("type", "string")
            put("description", "(scroll) 方向")
            putJsonArray("enum") { add("up"); add("down"); add("left"); add("right") }
        }
        putJsonObject("condition") {
            put("type", "string")
            putJsonArray("enum") { add("visible"); add("gone"); add("enabled") }
            put("description", "(wait) 等待唯一目标出现、所有匹配消失或唯一目标可用")
        }
        putJsonObject("query") {
            put("type", "string")
            put("description", "(wait) 精确匹配控件文本、描述或资源 ID，不传敏感内容")
        }
        putJsonObject("duration") {
            put("type", "integer")
            put("description", "(wait) 等待毫秒数,默认 1000")
        }
    }
    putJsonArray("required") { add("action") }
}
