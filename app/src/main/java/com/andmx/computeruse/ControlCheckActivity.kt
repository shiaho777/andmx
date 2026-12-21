package com.andmx.computeruse

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*

class ControlCheckActivity : ComponentActivity() {
    private val marker = "AndMX-" + java.util.UUID.randomUUID()
    private var clicked = false
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var start: Button
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        fun label(value: String) = TextView(this).apply { text = value; column.addView(this) }
        label("Android Use 权限自检").textSize = 22f
        label("仅在本页读取控件、点击、填写测试文字并尝试旋转。截图只在内存中检查，不保存或发送。请保持本页在前台。")
        column.addView(Button(this).apply {
            text = "测试按钮"
            contentDescription = marker
            setOnClickListener { clicked = true }
        })
        input = EditText(this).apply {
            hint = "中文输入测试"
            contentDescription = "field-$marker"
            showSoftInputOnFocus = false
            isSaveEnabled = false
        }
        column.addView(input)
        start = Button(this).apply {
            text = "开始自检"
            setOnClickListener {
                job = lifecycleScope.launch {
                    isEnabled = false
                    try {
                        runCheck()
                    } catch (e: CancellationException) {
                        output.append("已中止\n")
                        throw e
                    } catch (_: Exception) {
                        output.append("自检失败，请核对系统限制后重试\n")
                    } finally {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        isEnabled = true
                    }
                }
            }
        }
        column.addView(start)
        output = label("")
        column.addView(Button(this).apply { text = "返回设置"; setOnClickListener { finish() } })
        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onPause() {
        job?.cancel()
        super.onPause()
    }

    private fun node(id: String, action: (AccessibilityNodeInfo) -> Boolean): Boolean {
        if (!hasWindowFocus() || !screenUnlocked()) return false
        val root = AndmxAccessibilityService.instance?.rootInActiveWindow ?: return false
        return try {
            if (root.packageName != packageName) return false
            val nodes = root.findAccessibilityNodeInfosByText(id)
            try {
                val target = nodes.singleOrNull { it.contentDescription?.toString() == id &&
                    it.packageName == packageName && it.windowId == root.windowId && it.isVisibleToUser }
                target != null && !target.sensitive() && action(target)
            } finally {
                nodes.forEach { it.recycle() }
            }
        } finally {
            root.recycle()
        }
    }

    private suspend fun runCheck() {
        output.text = ""
        clicked = false
        input.text.clear()
        suspend fun checkStep(name: String, ready: () -> Boolean): Boolean {
            val ok = withTimeoutOrNull(2500) {
                while (!ready()) delay(100)
                true
            } == true
            output.append("$name · " + if (ok) "通过\n" else "超时\n")
            return ok
        }
        if (getSystemService(android.view.accessibility.AccessibilityManager::class.java) == null) {
            output.append("无障碍 · 系统不支持\n")
        } else if (!AndmxAccessibilityService.isConnected) {
            output.append("读取、点击、输入 · 无障碍未授权或服务尚未连接\n")
        } else if (checkStep("读取") { node(marker) { true } }) {
            if (node(marker) { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }) checkStep("点击") { clicked }
            else output.append("点击 · 失败\n")
            val text = "中文测试"
            val accepted = node("field-$marker") {
                it.isEditable && it.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                })
            }
            if (accepted) checkStep("中文输入") { input.text.toString() == text } else output.append("中文输入 · 失败\n")
        }
        if (!MediaProjectionManagerHolder.isAuthorized || ScreenControl.current.paused) {
            output.append("截图 · 未授权或已暂停\n")
            return
        }
        val captor = ScreenCaptor.get(this)
        suspend fun frame(): CaptureGeometry? {
            if (!hasWindowFocus()) return null
            return captor.captureWhenReady()?.takeIf { it.stamp?.owner == packageName && hasWindowFocus() }?.geometry
        }
        val original = frame()
        if (original == null) {
            output.append("截图 · 超时或未能确认前台\n")
            return
        }
        output.append("截图 · 通过\n")
        val orientation = resources.configuration.orientation
        requestedOrientation = if (orientation == Configuration.ORIENTATION_PORTRAIT)
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val rotated = withTimeoutOrNull(4500) {
            while (resources.configuration.orientation == orientation || !hasWindowFocus()) delay(100)
            delay(300)
            frame()
        }
        output.append(when {
            resources.configuration.orientation == orientation -> "旋转 · 系统限制或不支持\n"
            rotated == null -> "旋转后截图 · 超时\n"
            rotated.rotation == original.rotation -> "旋转后截图 · 方向未更新\n"
            else -> "旋转后截图 · 通过\n"
        })
    }
}
