package com.andmx

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.agent.ComputerUseTool
import com.andmx.computeruse.MediaProjectionManagerHolder
import com.andmx.computeruse.ScreenCaptureService
import com.andmx.computeruse.ScreenCaptor
import com.andmx.ui2.MainActivity2
import com.andmx.ui2.chat.Attachment
import com.andmx.ui2.chat.ChatViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidLifecycleTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun foregroundProjectionCanBeRequestedAgainAfterDenial() {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        val dialog = requireNotNull(manager.createScreenCaptureIntent().component).className
        val denied = Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
        val monitor = instrumentation.addMonitor(dialog, denied, true)
        try {
            ActivityScenario.launch<MainActivity2>(Intent(context, MainActivity2::class.java)).use { scenario ->
                for (attempt in 1..2) {
                    scenario.onActivity { activity ->
                        activity.startActivity(Intent(activity, MainActivity2::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            .putExtra(MainActivity2.EXTRA_REQUEST_PROJECTION, true))
                    }
                    awaitCondition("Consent request $attempt") { monitor.hits == attempt }
                    instrumentation.waitForIdleSync()
                    assertFalse(MediaProjectionManagerHolder.isAuthorized)
                }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun systemConsentCanStartStopAndStartCaptureAgain() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("androidProjectionConsent") == "true")
        ActivityScenario.launch<MainActivity2>(Intent(context, MainActivity2::class.java)).use { scenario ->
            val captor = ScreenCaptor.get(context)
            val tool = ComputerUseTool(context)
            val screenshot = buildJsonObject { put("action", "screenshot") }
            try {
                repeat(2) {
                    scenario.onActivity { activity ->
                        activity.startActivity(Intent(activity, MainActivity2::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            .putExtra(MainActivity2.EXTRA_REQUEST_PROJECTION, true))
                    }
                    awaitCondition("System screen capture consent", 60_000) { MediaProjectionManagerHolder.isAuthorized }
                    awaitCondition("Capture service startup") { captor.isActive }
                    val captured = runBlocking { tool.execute(screenshot) }
                    assertTrue(captured.output, captured.imageUrls?.singleOrNull()?.startsWith("data:image/png;base64,") == true)
                    scenario.onActivity { ScreenCaptureService.stop(it) }
                    assertFalse(captor.isActive)
                    assertFalse(MediaProjectionManagerHolder.isAuthorized)
                    assertTrue(runBlocking { tool.execute(screenshot) }.isError)
                }
            } finally {
                scenario.onActivity { ScreenCaptureService.stop(it) }
            }
        }
    }

    @Test fun incomingImagesSurviveActivityRecreationInOrder() {
        val prefs = context.getSharedPreferences("andmx_product", Context.MODE_PRIVATE)
        val intro = prefs.all["intro_complete"] as? Boolean
        prefs.edit().putBoolean("intro_complete", true).commit()
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "shares-").toFile()
        val slow = File(directory, "slow.png")
        val fast = File(directory, "fast.png").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val inbound = File(context.cacheDir, "inbound")
        val before = inbound.list().orEmpty().toSet()
        val copies = mutableListOf<File>()
        try {
            Os.mkfifo(slow.path, 384)
            val pipe = ParcelFileDescriptor.open(slow, ParcelFileDescriptor.MODE_READ_WRITE)
            ParcelFileDescriptor.AutoCloseOutputStream(pipe).use { writer ->
                val launch = Intent(context, MainActivity2::class.java).setType("image/png")
                ActivityScenario.launch<MainActivity2>(launch).use { scenario ->
                    fun send(file: File) = scenario.onActivity { activity ->
                        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                        activity.startActivity(Intent(activity, MainActivity2::class.java)
                            .setAction(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri))
                    }
                    send(slow)
                    awaitCondition("First import opened") { inbound.list().orEmpty().any { it !in before } }
                    scenario.recreate()
                    send(fast)
                    writer.write(byteArrayOf(1, 2, 3))
                    writer.close()
                    var received = emptyList<Attachment>()
                    awaitCondition("Both imports reached the composer") {
                        scenario.onActivity { activity ->
                            val chat = ViewModelProvider(activity)[ChatViewModel::class.java]
                            received = chat.attachmentDraft(chat.currentConversationId.value).value
                        }
                        received.size == 2
                    }
                    assertEquals(listOf(slow.name, fast.name), received.map { it.name })
                    copies += received.map { File(requireNotNull(Uri.parse(it.uri).path)) }
                    assertArrayEquals(byteArrayOf(1, 2, 3), copies[0].readBytes())
                    assertArrayEquals(fast.readBytes(), copies[1].readBytes())
                }
            }
        } finally {
            copies.forEach { it.delete() }
            directory.deleteRecursively()
            val restore = prefs.edit()
            if (intro == null) restore.remove("intro_complete") else restore.putBoolean("intro_complete", intro)
            restore.commit()
        }
    }

    private fun awaitCondition(message: String, timeout: Long = 10_000L, predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!predicate()) {
            assertTrue(message, SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(30)
        }
    }
}
