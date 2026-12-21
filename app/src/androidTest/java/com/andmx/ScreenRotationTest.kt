package com.andmx

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.agent.ComputerUseTool
import com.andmx.computeruse.AndmxAccessibilityService
import com.andmx.computeruse.MediaProjectionManagerHolder
import com.andmx.computeruse.ScreenCaptureService
import com.andmx.ui2.MainActivity2
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScreenRotationTest {
    private val screenshot = buildJsonObject { put("action", "screenshot") }
    private val marker = Color.rgb(242, 35, 178)

    @Test fun rotationUpdatesScreenshotsAndTapsWithoutRenewingConsent() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("androidRotationCapture") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val actor = ComputerUseTool(context)
        val observer = ComputerUseTool(context)
        ActivityScenario.launch<MainActivity2>(Intent(context, MainActivity2::class.java)).use { scenario ->
            fun rotate(landscape: Boolean) {
                val orientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                scenario.onActivity { it.requestedOrientation = orientation }
                waitFor("Display rotation") {
                    var ready = false
                    scenario.onActivity {
                        val current = it.resources.configuration.orientation
                        ready = current == if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
                    }
                    ready
                }
            }
            try {
                rotate(false)
                scenario.onActivity {
                    it.startActivity(Intent(it, MainActivity2::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        .putExtra(MainActivity2.EXTRA_REQUEST_PROJECTION, true))
                }
                waitFor("System consent", 60_000) { MediaProjectionManagerHolder.isAuthorized }
                val grant = MediaProjectionManagerHolder.grant
                waitFor("Portrait screenshot") { inspect(actor) { image, _ -> image.height > image.width } }
                for (landscape in listOf(true, false)) {
                    rotate(landscape)
                    val hits = AtomicInteger()
                    lateinit var target: View
                    var touch = "none"
                    scenario.onActivity { activity ->
                        val root = object : FrameLayout(activity) {
                            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                                if (event.action == MotionEvent.ACTION_DOWN) touch = "${event.rawX},${event.rawY}"
                                return super.dispatchTouchEvent(event)
                            }
                        }.apply { setBackgroundColor(Color.BLACK) }
                        target = View(activity).apply {
                            setBackgroundColor(marker)
                            setOnClickListener { hits.incrementAndGet() }
                        }
                        root.addView(target, FrameLayout.LayoutParams(128, 96, Gravity.RIGHT or Gravity.CENTER_VERTICAL).apply {
                            rightMargin = 120
                        })
                        activity.setContentView(root)
                    }
                    waitFor("Fresh " + (if (landscape) "landscape" else "portrait") + " screenshot") {
                        inspect(observer) { image, _ -> (image.width > image.height) == landscape && targetPoint(image) != null }
                    }
                    val stale = runBlocking { actor.execute(click(20, 20)) }
                    assertTrue(stale.output, stale.isError && "重新截图" in stale.output)
                    assertEquals(0, hits.get())
                    var point: Pair<Int, Int>? = null
                    waitFor("Screenshot of touch target") {
                        inspect(actor) { image, label ->
                            assertTrue(label, (image.width.toString() + "x" + image.height) in label)
                            assertTrue(maxOf(image.width, image.height) <= 1024)
                            point = targetPoint(image)
                            point != null
                        }
                    }
                    waitFor("Accessibility service") { AndmxAccessibilityService.isConnected }
                    val (x, y) = requireNotNull(point)
                    val result = runBlocking { actor.execute(click(x, y)) }
                    assertTrue(result.output, !result.isError)
                    val location = IntArray(2)
                    scenario.onActivity { target.getLocationOnScreen(location) }
                    waitFor("Tap $x,$y produced ${result.output}; target at ${location.toList()} raw touch $touch") {
                        hits.get() == 1
                    }
                    assertSame(grant, MediaProjectionManagerHolder.grant)
                }
            } finally {
                scenario.onActivity {
                    ScreenCaptureService.stop(it)
                    it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
                }
            }
        }
    }

    private fun click(x: Int, y: Int) = buildJsonObject {
        put("action", "click")
        putJsonArray("coordinate") { add(x); add(y) }
    }

    private fun inspect(tool: ComputerUseTool, check: (Bitmap, String) -> Boolean): Boolean {
        val result = runBlocking { tool.execute(screenshot) }
        val url = result.imageUrls?.singleOrNull() ?: return false
        val bytes = Base64.decode(url.substringAfter(','), Base64.DEFAULT)
        val image = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        return try { check(image, result.output) } finally { image.recycle() }
    }

    private fun targetPoint(image: Bitmap): Pair<Int, Int>? {
        val row = IntArray(image.width)
        var sumX = 0L
        var sumY = 0L
        var count = 0
        for (y in 0 until image.height step 3) {
            image.getPixels(row, 0, image.width, 0, y, image.width, 1)
            for (x in row.indices step 3) {
                if (row[x] == marker) {
                    sumX += x
                    sumY += y
                    count++
                }
            }
        }
        return if (count > 10) (sumX / count).toInt() to (sumY / count).toInt() else null
    }

    private fun waitFor(message: String, timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!predicate()) {
            assertTrue(message, SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(80)
        }
    }
}
