package com.andmx

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.computeruse.*
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlCheckTest {
    private fun View.labels(): List<TextView> = when (this) {
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).labels() }
        is TextView -> listOf(this)
        else -> emptyList()
    }

    @Test fun reportsOnlyFixtureResults() {
        ActivityScenario.launch(ControlCheckActivity::class.java).use { activity ->
            var report = ""
            val enabled = InstrumentationRegistry.getArguments().getString("testFixtureAccess") == "true"
            if (enabled) {
                val bound = android.os.SystemClock.elapsedRealtime() + 15000
                while (!com.andmx.computeruse.AndmxAccessibilityService.isConnected && android.os.SystemClock.elapsedRealtime() < bound) {
                    Thread.sleep(100)
                }
                assertTrue("Fixture accessibility service not connected", com.andmx.computeruse.AndmxAccessibilityService.isConnected)
            }
            activity.onActivity {
                it.window.decorView.labels().filterIsInstance<Button>().single { label -> label.text == "开始自检" }.performClick()
            }
            val deadline = android.os.SystemClock.elapsedRealtime() + 10000
            while (android.os.SystemClock.elapsedRealtime() < deadline && "截图 ·" !in report) {
                Thread.sleep(120)
                activity.onActivity { report = it.window.decorView.labels().joinToString("\n") { label -> label.text.toString() } }
            }
            assertTrue(report, "截图 · 未授权" in report)
            if (enabled) {
                listOf("读取", "点击", "中文输入").forEach { assertTrue(report, "$it · 通过" in report) }
                val service = requireNotNull(AndmxAccessibilityService.instance)
                val stamp = requireNotNull(service.windowStamp())
                try {
                    assertTrue(service.checkTarget(stamp, "enabled", "测试按钮") == MatchStatus.READY)
                    assertTrue(service.checkTarget(stamp, "gone", "不存在的控件") == MatchStatus.READY)
                    ScreenControl.pause(true)
                    assertTrue(service.windowStamp() == null)
                    ScreenControl.pause(false)
                    assertTrue(service.checkTarget(stamp, "visible", "测试按钮") == MatchStatus.BLOCKED)
                } finally {
                    ScreenControl.reset()
                }
            } else assertTrue(report, "无障碍未授权" in report)
        }
    }
}
